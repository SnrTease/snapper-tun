package dev.snrtease.snapper.config

import dev.snrtease.snapper.data.RoutingRules
import dev.snrtease.snapper.data.UpstreamMode
import dev.snrtease.snapper.data.UpstreamSettings
import dev.snrtease.snapper.data.VlessSecurity
import dev.snrtease.snapper.data.VlessTransport
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Generates `sing-box 1.14.13` JSON configuration from [RoutingRules] and [UpstreamSettings].
 *
 * Strictly follows `ARCHITECTURE.md`:
 * - Uses rule action `"sniff"` instead of deprecated `inbound.sniff`.
 * - Uses rule action `"hijack-dns"` instead of deprecated `dns` outbound.
 * - Keeps `package_name` strictly inside `route.rules` (never in `dns.rules`).
 * - Omits domain/package rules when their input lists are empty (never emits empty `[]`).
 * - Uses `domain_resolver: "dns-local"` on remote upstreams (`vless` / `socks`) to prevent DNS loops.
 */
object ConfigBuilder {

    const val TAG_DNS_LOCAL = "dns-local"
    const val TAG_DNS_REMOTE = "dns-remote"
    const val TAG_TUN_IN = "tun-in"
    const val TAG_PROBE_IN = "probe-in"
    const val TAG_OUTBOUND_DIRECT = "direct"
    const val TAG_OUTBOUND_WARP = "warp"

    const val DNS_REMOTE_SERVER = "1.1.1.1"
    const val TUN_ADDRESS = "172.19.0.1/30"
    const val TUN_MTU = 1408
    const val WARP_HOST = "127.0.0.1"
    const val WARP_PORT = 1080
    const val PROBE_HOST = "127.0.0.1"
    const val PROBE_PORT = 10808

    private val prettyJson = Json {
        prettyPrint = true
    }

    fun build(rules: RoutingRules): String = build(rules, UpstreamSettings())

    fun build(rules: RoutingRules, upstream: UpstreamSettings): String {
        val configObject = buildJsonObject(rules, upstream)
        return prettyJson.encodeToString(JsonObject.serializer(), configObject)
    }

    internal fun buildJsonObject(
        rules: RoutingRules,
        upstream: UpstreamSettings = UpstreamSettings(),
    ): JsonObject {
        val packages = rules.selectedPackages
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSortedSet()

        val domains = rules.customDomains
            .mapNotNull { DomainNormalizer.normalize(it) }
            .toSortedSet()

        val usesNativeUpstream = upstream.mode != UpstreamMode.USQUE

        // Validate selected upstream profile before emitting config JSON.
        when (upstream.mode) {
            UpstreamMode.USQUE -> Unit
            UpstreamMode.VLESS -> {
                requireNotNull(upstream.vless) { "VLESS-профиль не настроен" }
            }

            UpstreamMode.SOCKS5 -> {
                requireNotNull(upstream.socks5) { "SOCKS5-профиль не настроен" }
            }
        }

        // TODO(sing-box-1.14.13): Handle `rules.blockIpv6` only after verifying the exact
        // non-deprecated syntax against a real `sing-box 1.14.13` binary via `sing-box check`.
        // Do NOT emit legacy `strategy` / `dns` fields here without validation.
        if (rules.blockIpv6) {
            // Intentionally a no-op until verified by `sing-box check`.
        }

        return buildJsonObject {
            putJsonObject("dns") {
                putJsonArray("servers") {
                    addJsonObject {
                        put("type", "local")
                        put("tag", TAG_DNS_LOCAL)
                    }
                    addJsonObject {
                        put("type", "https")
                        put("tag", TAG_DNS_REMOTE)
                        put("server", DNS_REMOTE_SERVER)
                        put("detour", TAG_OUTBOUND_WARP)
                    }
                }
                if (domains.isNotEmpty()) {
                    putJsonArray("rules") {
                        addJsonObject {
                            put("domain_suffix", buildStringArray(domains))
                            put("server", TAG_DNS_REMOTE)
                        }
                    }
                }
                put("final", TAG_DNS_LOCAL)
                put("reverse_mapping", true)
            }

            putJsonArray("inbounds") {
                addJsonObject {
                    put("type", "tun")
                    put("tag", TAG_TUN_IN)
                    putJsonArray("address") {
                        add(TUN_ADDRESS)
                    }
                    put("auto_route", true)
                    put("mtu", TUN_MTU)
                    put("stack", "gvisor")
                }
                if (usesNativeUpstream) {
                    // Loopback-only SOCKS5 probe inbound so TraceChecker can test the active
                    // native sing-box outbound (`vless` / `socks`) without exposing a LAN port.
                    addJsonObject {
                        put("type", "socks")
                        put("tag", TAG_PROBE_IN)
                        put("listen", PROBE_HOST)
                        put("listen_port", PROBE_PORT)
                    }
                }
            }

            putJsonArray("outbounds") {
                addJsonObject {
                    put("type", "direct")
                    put("tag", TAG_OUTBOUND_DIRECT)
                }
                addJsonObject {
                    putUpstreamOutbound(this, upstream)
                }
            }

            putJsonObject("route") {
                putJsonArray("rules") {
                    if (usesNativeUpstream) {
                        addJsonObject {
                            putJsonArray("inbound") {
                                add(TAG_PROBE_IN)
                            }
                            put("action", "route")
                            put("outbound", TAG_OUTBOUND_WARP)
                        }
                    }
                    addJsonObject {
                        put("action", "sniff")
                    }
                    addJsonObject {
                        put("protocol", "dns")
                        put("action", "hijack-dns")
                    }
                    if (packages.isNotEmpty()) {
                        addJsonObject {
                            put("package_name", buildStringArray(packages))
                            put("action", "route")
                            put("outbound", TAG_OUTBOUND_WARP)
                        }
                    }
                    if (domains.isNotEmpty()) {
                        addJsonObject {
                            put("domain_suffix", buildStringArray(domains))
                            put("action", "route")
                            put("outbound", TAG_OUTBOUND_WARP)
                        }
                    }
                }
                put("final", TAG_OUTBOUND_DIRECT)
                put("default_domain_resolver", TAG_DNS_LOCAL)
            }
        }
    }

    private fun putUpstreamOutbound(
        builder: kotlinx.serialization.json.JsonObjectBuilder,
        upstream: UpstreamSettings,
    ) {
        when (upstream.mode) {
            UpstreamMode.USQUE -> {
                builder.put("type", "socks")
                builder.put("tag", TAG_OUTBOUND_WARP)
                builder.put("server", WARP_HOST)
                builder.put("server_port", WARP_PORT)
            }

            UpstreamMode.VLESS -> {
                val profile = requireNotNull(upstream.vless) { "VLESS-профиль не настроен" }
                builder.put("type", "vless")
                builder.put("tag", TAG_OUTBOUND_WARP)
                builder.put("server", profile.server)
                builder.put("server_port", profile.serverPort)
                builder.put("uuid", profile.uuid)
                profile.flow?.trim()?.takeIf(String::isNotEmpty)?.let { flow ->
                    builder.put("flow", flow)
                }
                profile.packetEncoding?.trim()?.takeIf(String::isNotEmpty)?.let { encoding ->
                    builder.put("packet_encoding", encoding)
                }
                builder.put("domain_resolver", TAG_DNS_LOCAL)

                if (profile.security == VlessSecurity.TLS || profile.security == VlessSecurity.REALITY) {
                    builder.putJsonObject("tls") {
                        put("enabled", true)
                        profile.sni?.trim()?.takeIf(String::isNotEmpty)?.let { sni ->
                            put("server_name", sni)
                        }
                        val fingerprint = profile.fingerprint?.trim()?.takeIf(String::isNotEmpty)
                            ?: if (profile.security == VlessSecurity.REALITY) {
                                VlessUriParser.DEFAULT_REALITY_FINGERPRINT
                            } else {
                                null
                            }
                        if (fingerprint != null) {
                            putJsonObject("utls") {
                                put("enabled", true)
                                put("fingerprint", fingerprint)
                            }
                        }
                        if (profile.security == VlessSecurity.REALITY) {
                            val pubKey = requireNotNull(
                                profile.realityPublicKey?.trim()?.takeIf(String::isNotEmpty),
                            ) { "В VLESS Reality-профиле отсутствует public key" }
                            putJsonObject("reality") {
                                put("enabled", true)
                                put("public_key", pubKey)
                                profile.realityShortId?.trim()?.takeIf(String::isNotEmpty)?.let { sid ->
                                    put("short_id", sid)
                                }
                            }
                        }
                    }
                }

                if (profile.transport == VlessTransport.WS) {
                    builder.putJsonObject("transport") {
                        put("type", "ws")
                        put(
                            "path",
                            profile.wsPath?.trim()?.takeIf(String::isNotEmpty)
                                ?: VlessUriParser.DEFAULT_WS_PATH,
                        )
                        val hostHeader = profile.wsHost?.trim()?.takeIf(String::isNotEmpty)
                        if (hostHeader != null) {
                            putJsonObject("headers") {
                                put("Host", hostHeader)
                            }
                        }
                    }
                }
            }

            UpstreamMode.SOCKS5 -> {
                val profile = requireNotNull(upstream.socks5) { "SOCKS5-профиль не настроен" }
                builder.put("type", "socks")
                builder.put("tag", TAG_OUTBOUND_WARP)
                builder.put("server", profile.server)
                builder.put("server_port", profile.serverPort)
                builder.put("version", "5")
                profile.username?.trim()?.takeIf(String::isNotEmpty)?.let { user ->
                    builder.put("username", user)
                }
                profile.password?.takeIf(String::isNotEmpty)?.let { pass ->
                    builder.put("password", pass)
                }
                builder.put("domain_resolver", TAG_DNS_LOCAL)
            }
        }
    }

    private fun buildStringArray(values: Collection<String>) = buildJsonArray {
        for (value in values) {
            add(value)
        }
    }
}
