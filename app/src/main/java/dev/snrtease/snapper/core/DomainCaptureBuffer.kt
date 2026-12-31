package dev.snrtease.snapper.core

import dev.snrtease.snapper.config.DomainNormalizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CapturedDomain(
    val domain: String,
    val hitCount: Int,
    val isAlreadyAdded: Boolean,
)

/**
 * Bounded, deduplicating ring buffer that captures normalized domains from [LogStreamSource]
 * for a configurable recording window (default: 20 seconds).
 */
class DomainCaptureBuffer(
    private val scope: CoroutineScope,
    private val logSource: LogStreamSource = StubLogStreamSource(),
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val defaultDurationSeconds: Int = DEFAULT_DURATION_SECONDS,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(defaultDurationSeconds > 0) { "defaultDurationSeconds must be positive" }
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Int>()
    private var knownDomains: Set<String> = emptySet()

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _remainingSeconds = MutableStateFlow(0)
    val remainingSeconds: StateFlow<Int> = _remainingSeconds.asStateFlow()

    private val _capturedDomains = MutableStateFlow<List<CapturedDomain>>(emptyList())
    val capturedDomains: StateFlow<List<CapturedDomain>> = _capturedDomains.asStateFlow()

    private var collectJob: Job? = null
    private var timerJob: Job? = null

    fun start(durationSeconds: Int = defaultDurationSeconds) {
        require(durationSeconds > 0) { "durationSeconds must be positive" }
        cancelJobs()
        synchronized(lock) {
            entries.clear()
            publishSnapshotLocked()
        }

        _isRecording.value = true
        _remainingSeconds.value = durationSeconds

        collectJob = scope.launch {
            logSource.lines.collect { line ->
                val domain = extractDomain(line) ?: return@collect
                recordDomain(domain)
            }
        }

        timerJob = scope.launch {
            for (remaining in durationSeconds downTo 1) {
                _remainingSeconds.value = remaining
                delay(TICK_INTERVAL_MS)
            }
            _remainingSeconds.value = 0
            stopInternal()
        }
    }

    fun stop() {
        stopInternal()
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            publishSnapshotLocked()
        }
    }

    fun updateCustomDomains(domains: Set<String>) {
        val normalized = domains.mapNotNull { DomainNormalizer.normalize(it) }.toSet()
        synchronized(lock) {
            knownDomains = normalized
            publishSnapshotLocked()
        }
    }

    private fun stopInternal() {
        cancelJobs()
        _isRecording.value = false
        _remainingSeconds.value = 0
    }

    private fun cancelJobs() {
        timerJob?.cancel()
        timerJob = null
        collectJob?.cancel()
        collectJob = null
    }

    private fun recordDomain(domain: String) {
        synchronized(lock) {
            val previousCount = entries.remove(domain) ?: 0
            if (previousCount == 0 && entries.size >= maxEntries) {
                val oldestKey = entries.entries.firstOrNull()?.key
                if (oldestKey != null) {
                    entries.remove(oldestKey)
                }
            }
            entries[domain] = previousCount + 1
            publishSnapshotLocked()
        }
    }

    private fun publishSnapshotLocked() {
        val snapshot = entries.entries
            .map { (domain, count) ->
                CapturedDomain(
                    domain = domain,
                    hitCount = count,
                    isAlreadyAdded = domain in knownDomains,
                )
            }
            .asReversed()
        _capturedDomains.value = snapshot
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 200
        const val DEFAULT_DURATION_SECONDS = 20
        private const val TICK_INTERVAL_MS = 1_000L

        private val ANSI_ESCAPE_REGEX = Regex("\u001B\\[[0-9;]*[A-Za-z]")
        private val NUMERIC_OR_UNIT_TOKEN_REGEX = Regex("^\\d+(?:\\.\\d+)+(?:[a-z]{1,2})?$", RegexOption.IGNORE_CASE)
        private val URL_REGEX = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
        private val STRUCTURED_TARGET_REGEXES = listOf(
            Regex("(?:packet\\s+)?connection\\s+to\\s+(\\S+)", RegexOption.IGNORE_CASE),
            Regex("\\bdns:?\\s+exchanged\\s+[A-Z]+\\s+(\\S+)", RegexOption.IGNORE_CASE),
            Regex("\\blookup\\s+(\\S+)", RegexOption.IGNORE_CASE),
            Regex("\\bsniffed\\s+domain:?\\s+(\\S+)", RegexOption.IGNORE_CASE),
            Regex("\\b(?:domain|host|sni)\\s*[:=]\\s*([^\\s,;\\])\"]+)", RegexOption.IGNORE_CASE),
        )
        private val IGNORED_LINE_MARKERS = listOf(
            "found package name:",
            "found process path:",
        )
        private val IGNORED_KEY_PREFIXES = listOf(
            "package_name=",
            "package=",
            "pkg=",
            "version=",
            "ver=",
            "file=",
            "source=",
            "src=",
            "caller=",
            "mtu=",
        )
        private val TRIM_CHARS = charArrayOf('"', '\'', '(', ')', '[', ']', '{', '}', '<', '>', ',', ';')

        /**
         * Pure parser that extracts a single normalized domain from a raw log line.
         *
         * Rejects blank lines, IPv4/IPv6 literals, `localhost` / local-only names,
         * service noise (versions, durations, package_name fields), and invalid hostnames.
         */
        fun extractDomain(rawLine: String): String? {
            if (rawLine.isBlank()) return null
            val cleaned = ANSI_ESCAPE_REGEX.replace(rawLine, "").trim()
            if (cleaned.isEmpty()) return null
            val lowerCleaned = cleaned.lowercase()
            if (IGNORED_LINE_MARKERS.any { lowerCleaned.contains(it) }) return null

            // 1. Prefer explicit connection/DNS/host fields to minimize false positives from log noise.
            for (pattern in STRUCTURED_TARGET_REGEXES) {
                val match = pattern.find(cleaned) ?: continue
                val candidate = match.groupValues.getOrNull(1) ?: continue
                val normalized = normalizeCandidate(candidate)
                if (normalized != null) return normalized
            }

            // 2. Check explicit HTTP/HTTPS URLs.
            URL_REGEX.find(cleaned)?.value?.let { urlCandidate ->
                normalizeCandidate(urlCandidate)?.let { return it }
            }

            // 3. Fallback: scan whitespace-separated tokens while skipping known noise prefixes.
            for (rawToken in cleaned.split(Regex("\\s+"))) {
                val lowerToken = rawToken.lowercase()
                if (IGNORED_KEY_PREFIXES.any { lowerToken.startsWith(it) }) {
                    continue
                }
                if (rawToken.contains('/') && !rawToken.contains("://")) {
                    continue
                }
                val candidate = if (rawToken.contains('=')) {
                    rawToken.substringAfter('=')
                } else {
                    rawToken
                }
                val normalized = normalizeCandidate(candidate)
                if (normalized != null) return normalized
            }

            return null
        }

        private fun normalizeCandidate(rawCandidate: String): String? {
            var token = rawCandidate.trim(*TRIM_CHARS)
            if (token.isEmpty()) return null

            // Reject bracketed IPv6 tokens immediately (e.g. [::1]:443).
            if (token.startsWith('[')) return null

            // Strip trailing :port for non-URL tokens while avoiding breaking scheme://host:port.
            if (!token.contains("://")) {
                val colonCount = token.count { it == ':' }
                if (colonCount > 1) return null
                if (colonCount == 1) {
                    val afterColon = token.substringAfter(':')
                    if (afterColon.isEmpty() || afterColon.any { !it.isDigit() }) {
                        return null
                    }
                    token = token.substringBefore(':')
                }
            }

            token = token.trim(*TRIM_CHARS)
            if (token.isEmpty()) return null
            if (NUMERIC_OR_UNIT_TOKEN_REGEX.matches(token)) return null

            val normalized = DomainNormalizer.normalize(token, allowIp = false) ?: return null
            if (
                normalized == "localhost" ||
                normalized.endsWith(".localhost") ||
                normalized.endsWith(".local") ||
                normalized.endsWith(".internal") ||
                normalized.endsWith(".arpa")
            ) {
                return null
            }
            return normalized
        }
    }
}
