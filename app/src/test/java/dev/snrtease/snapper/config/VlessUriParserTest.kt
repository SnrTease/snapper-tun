package dev.snrtease.snapper.config

import dev.snrtease.snapper.config.VlessUriParser.ParseResult
import dev.snrtease.snapper.data.VlessSecurity
import dev.snrtease.snapper.data.VlessTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VlessUriParserTest {

    @Test
    fun parsesVlessRealityTcpUriWithFlowAndRemark() {
        val uri = "vless://00000000-0000-0000-0000-000000000001@proxy.example.com:443" +
            "?encryption=none&flow=xtls-rprx-vision&security=reality&sni=www.microsoft.com" +
            "&fp=firefox&pbk=FAKE_PUBLIC_KEY_BASE64URL&sid=01ab23cd&type=tcp#My+Test%20Node"

        val result = VlessUriParser.parse(uri)
        assertTrue(result is ParseResult.Valid)
        val profile = (result as ParseResult.Valid).profile

        assertEquals("proxy.example.com", profile.server)
        assertEquals(443, profile.serverPort)
        assertEquals("00000000-0000-0000-0000-000000000001", profile.uuid)
        assertEquals(VlessSecurity.REALITY, profile.security)
        assertEquals(VlessTransport.TCP, profile.transport)
        assertEquals("xtls-rprx-vision", profile.flow)
        assertEquals("www.microsoft.com", profile.sni)
        assertEquals("firefox", profile.fingerprint)
        assertEquals("FAKE_PUBLIC_KEY_BASE64URL", profile.realityPublicKey)
        assertEquals("01ab23cd", profile.realityShortId)
        assertEquals("My Test Node", profile.remark)

        // Ensure toString() never leaks secrets.
        val text = profile.toString()
        assertFalse(text.contains("00000000-0000-0000-0000-000000000001"))
        assertFalse(text.contains("FAKE_PUBLIC_KEY_BASE64URL"))
        assertFalse(text.contains("01ab23cd"))
    }

    @Test
    fun defaultsRealityFingerprintToChromeWhenMissing() {
        val uri = "vless://11111111-1111-1111-1111-111111111111@198.51.100.5:8443" +
            "?security=reality&sni=example.org&pbk=FAKE_PBK_ONLY"

        val profile = (VlessUriParser.parse(uri) as ParseResult.Valid).profile
        assertEquals("chrome", profile.fingerprint)
        assertNull(profile.realityShortId)
        assertEquals(VlessTransport.TCP, profile.transport)
    }

    @Test
    fun parsesVlessTlsWebSocketAndIpv6Host() {
        val uri = "vless://22222222-2222-2222-2222-222222222222@[2001:db8::1]:443" +
            "?security=tls&type=ws&sni=ws.example.com&host=cdn.example.com&path=%2Fvless%2Bws" +
            "&packetEncoding=xudp"

        val profile = (VlessUriParser.parse(uri) as ParseResult.Valid).profile
        assertEquals("2001:db8::1", profile.server)
        assertEquals(443, profile.serverPort)
        assertEquals(VlessSecurity.TLS, profile.security)
        assertEquals(VlessTransport.WS, profile.transport)
        assertEquals("/vless+ws", profile.wsPath)
        assertEquals("cdn.example.com", profile.wsHost)
        assertEquals("xudp", profile.packetEncoding)
    }

    @Test
    fun rejectsMalformedUrisWithoutLeakingSecrets() {
        assertTrue(VlessUriParser.parse("") is ParseResult.Invalid)
        assertTrue(VlessUriParser.parse("socks5://1.2.3.4:1080") is ParseResult.Invalid)
        assertTrue(
            VlessUriParser.parse("vless://not-a-uuid@proxy.example.com:443") is ParseResult.Invalid,
        )

        val missingPbk = "vless://33333333-3333-3333-3333-333333333333@proxy.example.com:443?security=reality"
        val pbkErr = (VlessUriParser.parse(missingPbk) as ParseResult.Invalid).message
        assertFalse(pbkErr.contains("33333333-3333-3333-3333-333333333333"))

        val unsupportedType =
            "vless://44444444-4444-4444-4444-444444444444@proxy.example.com:443?type=grpc"
        val typeErr = (VlessUriParser.parse(unsupportedType) as ParseResult.Invalid).message
        assertFalse(typeErr.contains("44444444-4444-4444-4444-444444444444"))

        val badPort =
            "vless://55555555-5555-5555-5555-555555555555@proxy.example.com:99999?security=none"
        assertTrue(VlessUriParser.parse(badPort) is ParseResult.Invalid)

        val withWhitespace =
            "vless://66666666-6666-6666-6666-666666666666@proxy.example.com:443\n?security=none"
        assertTrue(VlessUriParser.parse(withWhitespace) is ParseResult.Invalid)
    }
}
