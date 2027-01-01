package dev.snrtease.snapper.data

import kotlinx.serialization.Serializable

@Serializable
enum class UpstreamMode {
    USQUE,
    VLESS,
    SOCKS5,
}

@Serializable
enum class UsqueTransport {
    HTTP3,
    HTTP2,
}

@Serializable
enum class VlessSecurity {
    NONE,
    TLS,
    REALITY,
}

@Serializable
enum class VlessTransport {
    TCP,
    WS,
}

/**
 * Parsed native `sing-box` VLESS outbound profile.
 * Secrets (`uuid`, `realityPublicKey`, `realityShortId`) are intentionally omitted from [toString].
 */
@Serializable
data class VlessProfile(
    val server: String,
    val serverPort: Int,
    val uuid: String,
    val remark: String = "",
    val security: VlessSecurity = VlessSecurity.NONE,
    val flow: String? = null,
    val sni: String? = null,
    val fingerprint: String? = null,
    val realityPublicKey: String? = null,
    val realityShortId: String? = null,
    val transport: VlessTransport = VlessTransport.TCP,
    val wsPath: String? = null,
    val wsHost: String? = null,
    val packetEncoding: String? = null,
) {
    override fun toString(): String =
        "VlessProfile(server=$server, serverPort=$serverPort, security=$security, transport=$transport, remark=$remark)"
}

/**
 * Remote native `sing-box` SOCKS5 outbound profile.
 * Credentials are intentionally omitted from [toString].
 */
@Serializable
data class Socks5Profile(
    val server: String,
    val serverPort: Int,
    val username: String? = null,
    val password: String? = null,
) {
    override fun toString(): String =
        "Socks5Profile(server=$server, serverPort=$serverPort, hasAuth=${!username.isNullOrEmpty()})"
}

/**
 * User-selected upstream profile persisted strictly inside private app DataStore.
 */
@Serializable
data class UpstreamSettings(
    val mode: UpstreamMode = UpstreamMode.USQUE,
    val usqueTransport: UsqueTransport = UsqueTransport.HTTP3,
    val vless: VlessProfile? = null,
    val socks5: Socks5Profile? = null,
) {
    override fun toString(): String =
        "UpstreamSettings(mode=$mode, usqueTransport=$usqueTransport, hasVless=${vless != null}, hasSocks5=${socks5 != null})"
}
