package dev.snrtease.snapper.config

import dev.snrtease.snapper.data.SmartDnsProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartDnsParserTest {

    @Test
    fun parsesValidDotEndpoints() {
        val bareHost = SmartDnsParser.parseDot("dns.example.org") as SmartDnsParser.ParseResult.Valid
        val bareDot = bareHost.endpoint as SmartDnsParser.ParsedEndpoint.Dot
        assertEquals("dns.example.org", bareDot.host)
        assertEquals(853, bareDot.port)
        assertEquals("dns.example.org", bareDot.canonicalServer)

        val customPort = SmartDnsParser.parseDot("dns.example.org:8853") as SmartDnsParser.ParseResult.Valid
        val customDot = customPort.endpoint as SmartDnsParser.ParsedEndpoint.Dot
        assertEquals("dns.example.org", customDot.host)
        assertEquals(8853, customDot.port)
        assertEquals("dns.example.org:8853", customDot.canonicalServer)

        val withScheme = SmartDnsParser.parseDot("TLS://WWW.Example.ORG:853") as SmartDnsParser.ParseResult.Valid
        val schemeDot = withScheme.endpoint as SmartDnsParser.ParsedEndpoint.Dot
        assertEquals("example.org", schemeDot.host)
        assertEquals(853, schemeDot.port)
        assertEquals("example.org", schemeDot.canonicalServer)

        val ipv4 = SmartDnsParser.parseDot("tls://192.0.2.53:853") as SmartDnsParser.ParseResult.Valid
        val ipv4Dot = ipv4.endpoint as SmartDnsParser.ParsedEndpoint.Dot
        assertEquals("192.0.2.53", ipv4Dot.host)
        assertEquals(853, ipv4Dot.port)
        assertEquals("192.0.2.53", ipv4Dot.canonicalServer)

        val ipv6 = SmartDnsParser.parseDot("tls://[2001:db8::53]:8853") as SmartDnsParser.ParseResult.Valid
        val ipv6Dot = ipv6.endpoint as SmartDnsParser.ParsedEndpoint.Dot
        assertEquals("2001:db8::53", ipv6Dot.host)
        assertEquals(8853, ipv6Dot.port)
        assertEquals("[2001:db8::53]:8853", ipv6Dot.canonicalServer)
    }

    @Test
    fun rejectsInvalidDotEndpoints() {
        val invalidInputs = listOf(
            "",
            "   ",
            "http://dns.example.org",
            "https://dns.example.org/dns-query",
            "udp://dns.example.org",
            "dns.example.org/path",
            "dns.example.org?a=1",
            "dns.example.org#frag",
            "user:pass@dns.example.org",
            "dns example.org",
            "localhost",
            "dns.example.org:0",
            "dns.example.org:99999",
            "dns.example.org:abc",
            "tls://dns.example.org:",
            "tls://[2001:db8::1]:abc",
        )
        for (input in invalidInputs) {
            val result = SmartDnsParser.parseDot(input)
            assertTrue("Expected DoT invalid for '$input', got $result", result is SmartDnsParser.ParseResult.Invalid)
        }
    }

    @Test
    fun parsesValidDohEndpoints() {
        val defaultPath = SmartDnsParser.parseDoh("https://doh.example.org") as SmartDnsParser.ParseResult.Valid
        val defaultDoh = defaultPath.endpoint as SmartDnsParser.ParsedEndpoint.Doh
        assertEquals("doh.example.org", defaultDoh.host)
        assertEquals(443, defaultDoh.port)
        assertEquals("/dns-query", defaultDoh.path)
        assertEquals("https://doh.example.org/dns-query", defaultDoh.canonicalServer)

        val customPathAndPort = SmartDnsParser.parseDoh("https://doh.example.org:8443/custom/dns")
            as SmartDnsParser.ParseResult.Valid
        val customDoh = customPathAndPort.endpoint as SmartDnsParser.ParsedEndpoint.Doh
        assertEquals("doh.example.org", customDoh.host)
        assertEquals(8443, customDoh.port)
        assertEquals("/custom/dns", customDoh.path)
        assertEquals("https://doh.example.org:8443/custom/dns", customDoh.canonicalServer)

        val ipv6 = SmartDnsParser.parseDoh("https://[2001:db8::53]/resolve") as SmartDnsParser.ParseResult.Valid
        val ipv6Doh = ipv6.endpoint as SmartDnsParser.ParsedEndpoint.Doh
        assertEquals("2001:db8::53", ipv6Doh.host)
        assertEquals(443, ipv6Doh.port)
        assertEquals("/resolve", ipv6Doh.path)
        assertEquals("https://[2001:db8::53]/resolve", ipv6Doh.canonicalServer)

        val dispatched = SmartDnsParser.parse(SmartDnsProtocol.DOH, "https://198.51.100.10/")
        assertTrue(dispatched is SmartDnsParser.ParseResult.Valid)
    }

    @Test
    fun rejectsInvalidDohEndpoints() {
        val invalidInputs = listOf(
            "",
            "   ",
            "http://doh.example.org/dns-query",
            "tls://doh.example.org",
            "doh.example.org/dns-query",
            "https://doh example.org/dns-query",
            "https://user:pass@doh.example.org/dns-query",
            "https://doh.example.org/dns-query#frag",
            "https://localhost/dns-query",
            "https://doh.example.org:0/dns-query",
            "https://doh.example.org:70000/dns-query",
            "https://doh.example.org:bad/dns-query",
        )
        for (input in invalidInputs) {
            val result = SmartDnsParser.parseDoh(input)
            assertTrue("Expected DoH invalid for '$input', got $result", result is SmartDnsParser.ParseResult.Invalid)
        }
    }

    @Test
    fun detectsIpLiteralsCorrectly() {
        assertTrue(SmartDnsParser.isIpLiteral("192.0.2.1"))
        assertTrue(SmartDnsParser.isIpLiteral("2001:db8::1"))
        assertTrue(SmartDnsParser.isIpLiteral("[2001:db8::1]"))
        assertFalse(SmartDnsParser.isIpLiteral("dns.example.org"))
        assertFalse(SmartDnsParser.isIpLiteral(""))
    }
}
