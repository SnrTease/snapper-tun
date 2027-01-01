package dev.snrtease.snapper.config

import dev.snrtease.snapper.data.RoutingRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigBuilderTest {

    @Test
    fun buildsFullConfigWithBothPackagesAndDomainsSortedAndDeduplicated() {
        val rules = RoutingRules(
            selectedPackages = setOf(
                "com.supercell.brawlstars",
                "com.google.android.youtube",
                " com.google.android.youtube ",
            ),
            customDomains = setOf(
                "ytimg.com",
                "https://www.youtube.com/watch?v=1",
                "youtube.com",
                "ggpht.com",
                "googlevideo.com",
                "not a domain",
            ),
            blockIpv6 = false,
        )

        val jsonText = ConfigBuilder.build(rules)
        val root = Json.parseToJsonElement(jsonText).jsonObject

        assertCommonSectionsAndConstraints(root)

        val expectedDomains = listOf("ggpht.com", "googlevideo.com", "youtube.com", "ytimg.com")
        val expectedPackages = listOf("com.google.android.youtube", "com.supercell.brawlstars")

        val dnsRules = root.getValue("dns").jsonObject.getValue("rules").jsonArray
        assertEquals(1, dnsRules.size)
        val dnsDomainRule = dnsRules[0].jsonObject
        assertEquals(expectedDomains, dnsDomainRule.getValue("domain_suffix").stringList())
        assertEquals("dns-remote", dnsDomainRule.getValue("server").jsonPrimitive.content)

        val routeRules = root.getValue("route").jsonObject.getValue("rules").jsonArray
        assertEquals(4, routeRules.size)
        assertEquals("sniff", routeRules[0].jsonObject.getValue("action").jsonPrimitive.content)
        assertEquals("dns", routeRules[1].jsonObject.getValue("protocol").jsonPrimitive.content)
        assertEquals("hijack-dns", routeRules[1].jsonObject.getValue("action").jsonPrimitive.content)

        val packageRule = routeRules[2].jsonObject
        assertEquals(expectedPackages, packageRule.getValue("package_name").stringList())
        assertEquals("route", packageRule.getValue("action").jsonPrimitive.content)
        assertEquals("warp", packageRule.getValue("outbound").jsonPrimitive.content)

        val domainRule = routeRules[3].jsonObject
        assertEquals(expectedDomains, domainRule.getValue("domain_suffix").stringList())
        assertEquals("route", domainRule.getValue("action").jsonPrimitive.content)
        assertEquals("warp", domainRule.getValue("outbound").jsonPrimitive.content)

        // Stability check: identical output on repeated build.
        assertEquals(jsonText, ConfigBuilder.build(rules))
    }

    @Test
    fun buildsConfigWithOnlyPackagesOmittingDnsRulesAndDomainRouteRule() {
        val rules = RoutingRules(
            selectedPackages = setOf("com.supercell.brawlstars", "com.google.android.youtube"),
            customDomains = emptySet(),
        )

        val root = Json.parseToJsonElement(ConfigBuilder.build(rules)).jsonObject
        assertCommonSectionsAndConstraints(root)

        assertNull(root.getValue("dns").jsonObject["rules"])

        val routeRules = root.getValue("route").jsonObject.getValue("rules").jsonArray
        assertEquals(3, routeRules.size)
        assertEquals("sniff", routeRules[0].jsonObject.getValue("action").jsonPrimitive.content)
        assertEquals("hijack-dns", routeRules[1].jsonObject.getValue("action").jsonPrimitive.content)
        assertEquals(
            listOf("com.google.android.youtube", "com.supercell.brawlstars"),
            routeRules[2].jsonObject.getValue("package_name").stringList(),
        )
    }

    @Test
    fun buildsConfigWithOnlyDomainsOmittingPackageRouteRule() {
        val rules = RoutingRules(
            selectedPackages = emptySet(),
            customDomains = setOf("youtube.com", "googlevideo.com"),
        )

        val root = Json.parseToJsonElement(ConfigBuilder.build(rules)).jsonObject
        assertCommonSectionsAndConstraints(root)

        val dnsRules = root.getValue("dns").jsonObject.getValue("rules").jsonArray
        assertEquals(1, dnsRules.size)
        assertEquals(
            listOf("googlevideo.com", "youtube.com"),
            dnsRules[0].jsonObject.getValue("domain_suffix").stringList(),
        )

        val routeRules = root.getValue("route").jsonObject.getValue("rules").jsonArray
        assertEquals(3, routeRules.size)
        assertEquals("sniff", routeRules[0].jsonObject.getValue("action").jsonPrimitive.content)
        assertEquals("hijack-dns", routeRules[1].jsonObject.getValue("action").jsonPrimitive.content)
        assertEquals(
            listOf("googlevideo.com", "youtube.com"),
            routeRules[2].jsonObject.getValue("domain_suffix").stringList(),
        )
        assertTrue(routeRules.none { "package_name" in it.jsonObject })
    }

    @Test
    fun buildsConfigWithEmptyListsWithoutEmptyArraysOrLegacyBlockIpv6Fields() {
        val rules = RoutingRules(
            selectedPackages = emptySet(),
            customDomains = emptySet(),
            blockIpv6 = true,
        )

        val root = Json.parseToJsonElement(ConfigBuilder.build(rules)).jsonObject
        assertCommonSectionsAndConstraints(root)

        val dns = root.getValue("dns").jsonObject
        assertNull(dns["rules"])
        assertFalse("strategy" in dns)

        val routeRules = root.getValue("route").jsonObject.getValue("rules").jsonArray
        assertEquals(2, routeRules.size)
        assertEquals("sniff", routeRules[0].jsonObject.getValue("action").jsonPrimitive.content)
        assertEquals("dns", routeRules[1].jsonObject.getValue("protocol").jsonPrimitive.content)
        assertEquals("hijack-dns", routeRules[1].jsonObject.getValue("action").jsonPrimitive.content)
    }

    private fun assertCommonSectionsAndConstraints(root: JsonObject) {
        // DNS
        val dns = root.getValue("dns").jsonObject
        assertEquals("dns-local", dns.getValue("final").jsonPrimitive.content)
        assertTrue(dns.getValue("reverse_mapping").jsonPrimitive.boolean)

        val dnsServers = dns.getValue("servers").jsonArray
        assertEquals(2, dnsServers.size)
        assertEquals("local", dnsServers[0].jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals("dns-local", dnsServers[0].jsonObject.getValue("tag").jsonPrimitive.content)
        assertEquals("https", dnsServers[1].jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals("dns-remote", dnsServers[1].jsonObject.getValue("tag").jsonPrimitive.content)
        assertEquals("1.1.1.1", dnsServers[1].jsonObject.getValue("server").jsonPrimitive.content)
        assertEquals("warp", dnsServers[1].jsonObject.getValue("detour").jsonPrimitive.content)

        // Forbidden: package_name inside dns.rules
        dns["rules"]?.jsonArray?.forEach { rule ->
            assertFalse("package_name must not appear in dns.rules", "package_name" in rule.jsonObject)
        }

        // Inbounds + forbidden inbound.sniff
        val inbounds = root.getValue("inbounds").jsonArray
        assertEquals(1, inbounds.size)
        val tun = inbounds[0].jsonObject
        assertEquals("tun", tun.getValue("type").jsonPrimitive.content)
        assertEquals("tun-in", tun.getValue("tag").jsonPrimitive.content)
        assertEquals(listOf("172.19.0.1/30"), tun.getValue("address").stringList())
        assertTrue(tun.getValue("auto_route").jsonPrimitive.boolean)
        assertEquals(1408, tun.getValue("mtu").jsonPrimitive.int)
        assertEquals("gvisor", tun.getValue("stack").jsonPrimitive.content)
        assertFalse("inbound.sniff is deprecated and forbidden", "sniff" in tun)

        // Outbounds + forbidden dns outbound
        val outbounds = root.getValue("outbounds").jsonArray
        assertEquals(2, outbounds.size)
        assertTrue(
            "outbound with type 'dns' is deprecated and forbidden",
            outbounds.none { it.jsonObject.getValue("type").jsonPrimitive.content == "dns" },
        )
        assertEquals("direct", outbounds[0].jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals("direct", outbounds[0].jsonObject.getValue("tag").jsonPrimitive.content)
        assertEquals("socks", outbounds[1].jsonObject.getValue("type").jsonPrimitive.content)
        assertEquals("warp", outbounds[1].jsonObject.getValue("tag").jsonPrimitive.content)
        assertEquals("127.0.0.1", outbounds[1].jsonObject.getValue("server").jsonPrimitive.content)
        assertEquals(1080, outbounds[1].jsonObject.getValue("server_port").jsonPrimitive.int)

        // Route
        val route = root.getValue("route").jsonObject
        assertEquals("direct", route.getValue("final").jsonPrimitive.content)
        assertEquals("dns-local", route.getValue("default_domain_resolver").jsonPrimitive.content)
        assertNotNull(route["rules"])

        // No empty arrays anywhere in the generated JSON.
        assertNoEmptyArrays(root, path = "$")
    }

    private fun assertNoEmptyArrays(element: JsonElement, path: String) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                assertNoEmptyArrays(value, "$path.$key")
            }

            is JsonArray -> {
                assertTrue("Empty JSON array at $path", element.isNotEmpty())
                element.forEachIndexed { index, item ->
                    assertNoEmptyArrays(item, "$path[$index]")
                }
            }

            else -> Unit
        }
    }

    private fun JsonElement.stringList(): List<String> =
        jsonArray.map { it.jsonPrimitive.content }
}
