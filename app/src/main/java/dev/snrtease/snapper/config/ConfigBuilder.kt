package dev.snrtease.snapper.config

import dev.snrtease.snapper.data.RoutingRules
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
 * Generates `sing-box 1.14.13` JSON configuration from [RoutingRules].
 *
 * Strictly follows `ARCHITECTURE.md`:
 * - Uses rule action `"sniff"` instead of deprecated `inbound.sniff`.
 * - Uses rule action `"hijack-dns"` instead of deprecated `dns` outbound.
 * - Keeps `package_name` strictly inside `route.rules` (never in `dns.rules`).
 * - Omits domain/package rules when their input lists are empty (never emits empty `[]`).
 * - Routes selected traffic strictly to local `usque` SOCKS5 bridge (`127.0.0.1:1080`).
 */
object ConfigBuilder {

    const val TAG_DNS_LOCAL = "dns-local"
    const val TAG_DNS_REMOTE = "dns-remote"
    const val TAG_TUN_IN = "tun-in"
    const val TAG_OUTBOUND_DIRECT = "direct"
    const val TAG_OUTBOUND_WARP = "warp"

    const val DNS_REMOTE_SERVER = "1.1.1.1"
    const val TUN_ADDRESS = "172.19.0.1/30"
    const val TUN_MTU = 1408
    const val WARP_HOST = "127.0.0.1"
    const val WARP_PORT = 1080

    private val prettyJson = Json {
        prettyPrint = true
    }

    fun build(rules: RoutingRules): String {
        val configObject = buildJsonObject(rules)
        return prettyJson.encodeToString(JsonObject.serializer(), configObject)
    }

    internal fun buildJsonObject(rules: RoutingRules): JsonObject {
        val packages = rules.selectedPackages
            .map(String::trim)
            .filter(String::isNotEmpty)
            .toSortedSet()

        val domains = rules.customDomains
            .mapNotNull { DomainNormalizer.normalize(it) }
            .toSortedSet()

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
            }

            putJsonArray("outbounds") {
                addJsonObject {
                    put("type", "direct")
                    put("tag", TAG_OUTBOUND_DIRECT)
                }
                addJsonObject {
                    put("type", "socks")
                    put("tag", TAG_OUTBOUND_WARP)
                    put("server", WARP_HOST)
                    put("server_port", WARP_PORT)
                }
            }

            putJsonObject("route") {
                putJsonArray("rules") {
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

    private fun buildStringArray(values: Collection<String>) = buildJsonArray {
        for (value in values) {
            add(value)
        }
    }
}
