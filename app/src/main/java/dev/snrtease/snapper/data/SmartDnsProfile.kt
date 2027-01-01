package dev.snrtease.snapper.data

import kotlinx.serialization.Serializable

@Serializable
enum class SmartDnsProtocol {
    DOT,
    DOH,
}

/**
 * Targeted Smart DNS profile routed strictly by `domain_suffix` inside `sing-box`
 * (`package_name` in `dns.rules` is forbidden by `ARCHITECTURE.md`).
 */
@Serializable
data class SmartDnsProfile(
    val id: String,
    val name: String,
    val protocol: SmartDnsProtocol,
    val server: String,
    val note: String = "",
    val domains: Set<String> = emptySet(),
    val enabled: Boolean = true,
) {
    /**
     * Valid `sing-box` DNS server tag derived deterministically from [id].
     */
    fun serverTag(): String {
        val sanitized = id.lowercase()
            .replace(INVALID_TAG_CHARS, "-")
            .trim('-')
            .ifEmpty { "default" }
        return "smart-dns-$sanitized"
    }

    companion object {
        private val INVALID_TAG_CHARS = Regex("[^a-z0-9-]+")
    }
}
