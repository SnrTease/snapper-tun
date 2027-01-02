package dev.snrtease.snapper.core

import android.content.Context
import android.os.Build
import dev.snrtease.snapper.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.Locale

data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null,
) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        val a = preRelease
        val b = other.preRelease
        return when {
            a == null && b == null -> 0
            a == null -> 1 // stable > pre-release
            b == null -> -1
            else -> comparePreRelease(a, b)
        }
    }

    private fun comparePreRelease(a: String, b: String): Int {
        val partsA = a.split('.')
        val partsB = b.split('.')
        val max = minOf(partsA.size, partsB.size)
        for (i in 0 until max) {
            val left = partsA[i]
            val right = partsB[i]
            if (left == right) continue
            val leftNum = left.toIntOrNull()
            val rightNum = right.toIntOrNull()
            return when {
                leftNum != null && rightNum != null -> leftNum.compareTo(rightNum)
                leftNum != null -> -1
                rightNum != null -> 1
                else -> left.compareTo(right)
            }
        }
        return partsA.size.compareTo(partsB.size)
    }

    override fun toString(): String = buildString {
        append("$major.$minor.$patch")
        if (!preRelease.isNullOrEmpty()) {
            append("-$preRelease")
        }
    }
}

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256Digest: String?,
)

data class AppReleaseInfo(
    val tagName: String,
    val version: SemVer,
    val publishedAt: String,
    val body: String,
    val htmlUrl: String,
    val apkAsset: ReleaseAsset?,
    val checksumAssetUrl: String?,
    val expectedSha256: String?,
)

sealed interface ReleaseCheckResult {
    data class UpToDate(val currentVersion: String) : ReleaseCheckResult
    data class UpdateAvailable(val release: AppReleaseInfo) : ReleaseCheckResult
    data class NoReleases(val message: String) : ReleaseCheckResult
    data class RateLimited(val message: String) : ReleaseCheckResult
    data class Error(val message: String) : ReleaseCheckResult
}

sealed interface ApkDownloadResult {
    data class Success(
        val file: File,
        val sha256Verified: Boolean,
        val actualSha256: String,
    ) : ApkDownloadResult

    data class Failure(val message: String) : ApkDownloadResult
}

/**
 * Pure-JVM GitHub Releases parser, SemVer comparator, SHA-256 extractor, and strict-HTTPS
 * atomic APK downloader for `Snapper`.
 */
class AppUpdater(
    private val context: Context? = null,
    private val latestReleaseApiUrl: String = DEFAULT_LATEST_RELEASE_URL,
) {
    fun updatesDir(): File {
        val base = requireNotNull(context) { "Android Context is required for APK downloads" }
        return File(base.cacheDir, UPDATES_SUBDIR)
    }

    fun cleanOldUpdates() {
        val base = context ?: return
        val dir = File(base.cacheDir, UPDATES_SUBDIR)
        if (!dir.exists()) return
        dir.listFiles()?.forEach { file ->
            if (file.isFile && (file.name.endsWith(".apk") || file.name.endsWith(".part"))) {
                runCatching { file.delete() }
            }
        }
    }

    suspend fun checkLatestRelease(
        currentVersionName: String = BuildConfig.VERSION_NAME,
    ): ReleaseCheckResult = withContext(Dispatchers.IO) {
        cleanOldUpdates()
        val currentSemVer = parseSemVer(currentVersionName)
            ?: return@withContext ReleaseCheckResult.Error("Некорректная текущая версия: $currentVersionName")

        val response = try {
            HttpsRedirectClient.openGet(
                initialUrl = latestReleaseApiUrl,
                maxRedirects = MAX_API_REDIRECTS,
                connectTimeoutMs = API_TIMEOUT_MS,
                readTimeoutMs = API_TIMEOUT_MS,
                headers = mapOf(
                    "Accept" to "application/vnd.github+json",
                    "User-Agent" to "Snapper/$currentVersionName",
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            return@withContext ReleaseCheckResult.Error("Таймаут проверки обновлений")
        } catch (error: IOException) {
            return@withContext ReleaseCheckResult.Error(error.message ?: "Ошибка сети при проверке релизов")
        }

        val body = try {
            when (response.code) {
                404 -> return@withContext ReleaseCheckResult.NoReleases("Релизов на GitHub пока нет")
                403 -> return@withContext ReleaseCheckResult.RateLimited(
                    "Лимит запросов GitHub API, попробуйте позже",
                )
                !in 200..299 -> return@withContext ReleaseCheckResult.Error("GitHub API HTTP ${response.code}")
                else -> readBoundedUtf8(response, MAX_API_BYTES)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            return@withContext ReleaseCheckResult.Error("Таймаут чтения ответа GitHub")
        } catch (error: IOException) {
            return@withContext ReleaseCheckResult.Error(error.message ?: "Ошибка чтения ответа GitHub")
        } finally {
            response.connection.disconnect()
        }

        val release = parseReleaseJson(body)
            ?: return@withContext ReleaseCheckResult.UpToDate(currentVersionName)

        if (release.version <= currentSemVer) {
            return@withContext ReleaseCheckResult.UpToDate(currentVersionName)
        }

        // Resolve checksum from checksum asset if API digest field is absent.
        val resolvedSha = release.expectedSha256 ?: run {
            val checksumUrl = release.checksumAssetUrl
            val apkName = release.apkAsset?.name
            if (checksumUrl != null && apkName != null) {
                fetchChecksumForAsset(checksumUrl, apkName, currentVersionName)
            } else {
                null
            }
        }

        ReleaseCheckResult.UpdateAvailable(release.copy(expectedSha256 = resolvedSha))
    }

    private suspend fun fetchChecksumForAsset(
        checksumUrl: String,
        apkName: String,
        userAgentVersion: String,
    ): String? {
        val response = try {
            HttpsRedirectClient.openGet(
                initialUrl = checksumUrl,
                maxRedirects = MAX_DOWNLOAD_REDIRECTS,
                connectTimeoutMs = API_TIMEOUT_MS,
                readTimeoutMs = API_TIMEOUT_MS,
                headers = mapOf("User-Agent" to "Snapper/$userAgentVersion"),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return null
        }

        return try {
            if (response.code !in 200..299) {
                null
            } else {
                val text = readBoundedUtf8(response, MAX_CHECKSUM_BYTES)
                parseSha256FromChecksums(text, apkName)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            null
        } finally {
            response.connection.disconnect()
        }
    }

    suspend fun downloadApk(
        release: AppReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): ApkDownloadResult = withContext(Dispatchers.IO) {
        val asset = release.apkAsset
            ?: return@withContext ApkDownloadResult.Failure("Подходящий arm64-v8a APK не найден в релизе")

        val safeFileName = sanitizeApkFileName(asset.name)
        val dir = updatesDir().apply { mkdirs() }
        // Clean stale APKs before downloading a fresh one (never before launching installer).
        cleanOldUpdates()

        val partFile = File(dir, "$safeFileName.part")
        val finalFile = File(dir, safeFileName)
        var shouldDeletePart = true

        try {
            val response = HttpsRedirectClient.openGet(
                initialUrl = asset.downloadUrl,
                maxRedirects = MAX_DOWNLOAD_REDIRECTS,
                connectTimeoutMs = DOWNLOAD_CONNECT_TIMEOUT_MS,
                readTimeoutMs = DOWNLOAD_READ_TIMEOUT_MS,
                headers = mapOf("User-Agent" to "Snapper/${BuildConfig.VERSION_NAME}"),
            )
            try {
                if (response.code !in 200..299) {
                    return@withContext ApkDownloadResult.Failure("Ошибка скачивания APK: HTTP ${response.code}")
                }
                val contentLength = response.connection.contentLengthLong
                if (contentLength > MAX_APK_BYTES) {
                    return@withContext ApkDownloadResult.Failure("Файл APK превышает лимит 250 МБ")
                }
                val expectedTotal = when {
                    contentLength > 0L -> contentLength
                    asset.sizeBytes > 0L -> asset.sizeBytes
                    else -> -1L
                }

                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                val buffer = ByteArray(16 * 1024)

                response.connection.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            downloaded += read
                            if (downloaded > MAX_APK_BYTES) {
                                return@withContext ApkDownloadResult.Failure("Файл APK превышает лимит 250 МБ")
                            }
                            digest.update(buffer, 0, read)
                            output.write(buffer, 0, read)
                            onProgress(downloaded, expectedTotal)
                        }
                        output.flush()
                    }
                }

                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                val expectedSha = release.expectedSha256?.lowercase(Locale.ROOT)
                if (expectedSha != null && actualSha256 != expectedSha) {
                    return@withContext ApkDownloadResult.Failure(
                        "Контрольная сумма SHA-256 не совпала — файл удалён",
                    )
                }

                if (finalFile.exists()) {
                    finalFile.delete()
                }
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                shouldDeletePart = false
                ApkDownloadResult.Success(
                    file = finalFile,
                    sha256Verified = expectedSha != null,
                    actualSha256 = actualSha256,
                )
            } finally {
                response.connection.disconnect()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            ApkDownloadResult.Failure("Таймаут скачивания APK")
        } catch (error: IOException) {
            ApkDownloadResult.Failure(error.message ?: "Ошибка записи или сети при скачивании APK")
        } finally {
            if (shouldDeletePart && partFile.exists()) {
                runCatching { partFile.delete() }
            }
        }
    }

    private suspend fun readBoundedUtf8(response: HttpsResponse, maxBytes: Int): String {
        return response.connection.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) {
                    throw IOException("Ответ превышает допустимый размер")
                }
                out.write(buf, 0, read)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }

    companion object {
        const val DEFAULT_OWNER = "SnrTease"
        const val DEFAULT_REPO = "snapper-tun"
        const val DEFAULT_LATEST_RELEASE_URL =
            "https://api.github.com/repos/$DEFAULT_OWNER/$DEFAULT_REPO/releases/latest"
        const val UPDATES_SUBDIR = "updates"
        const val MAX_API_REDIRECTS = 3
        const val MAX_DOWNLOAD_REDIRECTS = 5
        const val MAX_API_BYTES = 256 * 1024
        const val MAX_CHECKSUM_BYTES = 64 * 1024
        const val MAX_APK_BYTES = 250L * 1024 * 1024
        const val API_TIMEOUT_MS = 6_000
        const val DOWNLOAD_CONNECT_TIMEOUT_MS = 10_000
        const val DOWNLOAD_READ_TIMEOUT_MS = 20_000

        private val json = Json { ignoreUnknownKeys = true }
        private val SEMVER_REGEX = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)(?:-([0-9A-Za-z.-]+))?$")
        private val HEX_64_REGEX = Regex("^[0-9a-fA-F]{64}$")
        private val CHECKSUM_LINE_REGEX = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$")
        private val UNSAFE_FILE_CHARS = Regex("[^A-Za-z0-9._-]")

        fun parseSemVer(raw: String): SemVer? {
            val match = SEMVER_REGEX.matchEntire(raw.trim()) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues[2].toIntOrNull() ?: return null
            val patch = match.groupValues[3].toIntOrNull() ?: return null
            val pre = match.groupValues[4].takeIf { it.isNotEmpty() }
            return SemVer(major = major, minor = minor, patch = patch, preRelease = pre)
        }

        /**
         * Parses a GitHub Releases `/latest` JSON payload.
         * Returns `null` for drafts, prereleases, invalid tags, or malformed JSON.
         */
        fun parseReleaseJson(rawJson: String): AppReleaseInfo? {
            val root = try {
                json.parseToJsonElement(rawJson) as? JsonObject ?: return null
            } catch (_: SerializationException) {
                return null
            } catch (_: IllegalArgumentException) {
                return null
            }

            if (root["draft"]?.jsonPrimitive?.booleanOrNull == true) return null
            if (root["prerelease"]?.jsonPrimitive?.booleanOrNull == true) return null

            val tagName = root.stringOrNull("tag_name")?.trim().orEmpty()
            val version = parseSemVer(tagName) ?: return null
            val publishedAt = root.stringOrNull("published_at")?.trim().orEmpty()
            val body = root.stringOrNull("body")?.trim().orEmpty()
            val htmlUrl = root.stringOrNull("html_url")?.trim()
                ?.takeIf { runCatching { HttpsRedirectClient.validateHttpsUrl(it) }.isSuccess }
                .orEmpty()

            val assets = (root["assets"] as? JsonArray).orEmpty().mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val name = obj.stringOrNull("name")?.trim().orEmpty()
                val downloadUrl = obj.stringOrNull("browser_download_url")?.trim()
                    ?.takeIf { runCatching { HttpsRedirectClient.validateHttpsUrl(it) }.isSuccess }
                    ?: return@mapNotNull null
                if (name.isEmpty()) return@mapNotNull null
                val size = obj["size"]?.jsonPrimitive?.longOrNull ?: 0L
                val digest = parseSha256FromDigest(obj.stringOrNull("digest"))
                ReleaseAsset(
                    name = name,
                    downloadUrl = downloadUrl,
                    sizeBytes = size,
                    sha256Digest = digest,
                )
            }

            val apkAsset = selectApkAsset(assets)
            val checksumAssetUrl = apkAsset?.let { apk ->
                findChecksumAssetUrl(assets, apk.name)
            }

            return AppReleaseInfo(
                tagName = tagName,
                version = version,
                publishedAt = publishedAt,
                body = body,
                htmlUrl = htmlUrl,
                apkAsset = apkAsset,
                checksumAssetUrl = checksumAssetUrl,
                expectedSha256 = apkAsset?.sha256Digest,
            )
        }

        fun selectApkAsset(
            assets: List<ReleaseAsset>,
            supportedAbis: List<String> = Build.SUPPORTED_ABIS?.toList().orEmpty().ifEmpty { listOf("arm64-v8a") },
        ): ReleaseAsset? {
            val apkAssets = assets.filter { it.name.lowercase(Locale.ROOT).endsWith(".apk") }
            if (apkAssets.isEmpty()) return null
            val releaseApks = apkAssets.filter { !it.name.lowercase(Locale.ROOT).contains("debug") }
                .ifEmpty { apkAssets }

            // Match device ABIs in priority order (e.g. arm64-v8a phone prefers smaller arm64 APK).
            for (abi in supportedAbis) {
                val abiLower = abi.lowercase(Locale.ROOT)
                val matches = releaseApks.filter { asset ->
                    val name = asset.name.lowercase(Locale.ROOT)
                    when (abiLower) {
                        "arm64-v8a" -> name.contains("arm64-v8a") || name.contains("arm64")
                        "armeabi-v7a" -> name.contains("armeabi-v7a") || name.contains("armv7")
                        "x86_64" -> name.contains("x86_64")
                        "x86" -> name.contains("x86") && !name.contains("x86_64")
                        else -> name.contains(abiLower)
                    }
                }
                if (matches.isNotEmpty()) return matches.first()
            }

            // Fallback to universal APK (e.g. 32-bit Google TV box downloading arm64+armv7 universal APK).
            val universal = releaseApks.firstOrNull {
                it.name.lowercase(Locale.ROOT).contains("universal")
            }
            if (universal != null) return universal

            return if (releaseApks.size == 1) releaseApks.first() else null
        }

        fun findChecksumAssetUrl(assets: List<ReleaseAsset>, apkName: String): String? {
            val lowerApk = apkName.lowercase(Locale.ROOT)
            val exactSidecar = assets.firstOrNull {
                val lower = it.name.lowercase(Locale.ROOT)
                lower == "$lowerApk.sha256" || lower == "$lowerApk.sha256sum"
            }
            if (exactSidecar != null) return exactSidecar.downloadUrl

            return assets.firstOrNull {
                val lower = it.name.lowercase(Locale.ROOT)
                lower == "checksums.txt" || lower == "sha256sums" || lower == "sha256sums.txt"
            }?.downloadUrl
        }

        fun parseSha256FromDigest(rawDigest: String?): String? {
            val trimmed = rawDigest?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val hex = if (trimmed.lowercase(Locale.ROOT).startsWith("sha256:")) {
                trimmed.substringAfter(':')
            } else {
                return null
            }
            return hex.lowercase(Locale.ROOT).takeIf { HEX_64_REGEX.matches(it) }
        }

        /**
         * Parses `<64-hex>  <filename>`, `<64-hex> *<filename>`, or a standalone `<64-hex>` line.
         */
        fun parseSha256FromChecksums(rawText: String, targetFileName: String): String? {
            val lines = rawText.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .toList()
            if (lines.isEmpty()) return null

            val targetLower = targetFileName.trim().lowercase(Locale.ROOT)
            for (line in lines) {
                val match = CHECKSUM_LINE_REGEX.matchEntire(line) ?: continue
                val hash = match.groupValues[1].lowercase(Locale.ROOT)
                val file = match.groupValues[2].trim().substringAfterLast('/').lowercase(Locale.ROOT)
                if (file == targetLower) return hash
            }

            if (lines.size == 1 && HEX_64_REGEX.matches(lines[0])) {
                return lines[0].lowercase(Locale.ROOT)
            }
            return null
        }

        private fun sanitizeApkFileName(name: String): String {
            val cleaned = name.substringAfterLast('/').replace(UNSAFE_FILE_CHARS, "_")
            return if (cleaned.lowercase(Locale.ROOT).endsWith(".apk")) cleaned else "$cleaned.apk"
        }

        private fun JsonObject.stringOrNull(key: String): String? {
            val element = this[key] ?: return null
            return runCatching {
                val primitive = element.jsonPrimitive
                if (primitive.isString) primitive.content else null
            }.getOrNull()
        }
    }
}
