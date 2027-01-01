package dev.snrtease.snapper.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.Base64

class WarpDirectRegistrarTest {

    @Test
    fun fallsBackToCloudflareClientHostOnDirectIoFailure() {
        val calls = mutableListOf<Triple<String, String, String>>()
        val transport = WarpDirectRegistrar.HttpTransport { route, method, path, headers, _ ->
            calls.add(Triple(route.connectHost, method, path))
            if (route.connectHost == WarpDirectRegistrar.API_HOST) {
                throw IOException("TLS handshake timeout")
            }
            assertEquals(WarpDirectRegistrar.API_HOST, route.hostHeader)
            when (method) {
                "POST" -> WarpDirectRegistrar.RawHttpResponse(
                    statusCode = 200,
                    body = """{"id":"dev-123","token":"tok-abc"}""".toByteArray(Charsets.UTF_8),
                )

                "PATCH" -> {
                    assertEquals("Bearer tok-abc", headers["Authorization"])
                    WarpDirectRegistrar.RawHttpResponse(
                        statusCode = 200,
                        body = """
                            {
                              "id": "dev-123",
                              "config": {
                                "peers": [{
                                  "public_key": "-----BEGIN PUBLIC KEY-----\nTEST\n-----END PUBLIC KEY-----\n",
                                  "endpoint": {
                                    "v4": "162.159.198.1:0",
                                    "v6": "[2606:4700:103::]:0"
                                  }
                                }],
                                "interface": {
                                  "addresses": {
                                    "v4": "172.16.0.2",
                                    "v6": "2606:4700:110::2"
                                  }
                                }
                              }
                            }
                        """.trimIndent().toByteArray(Charsets.UTF_8),
                    )
                }

                else -> error("Unexpected method $method")
            }
        }

        val result = WarpDirectRegistrar.register(transport = transport)
        assertTrue(result is WarpDirectRegistrar.RegistrationResult.Success)
        val success = result as WarpDirectRegistrar.RegistrationResult.Success
        assertTrue(success.usedFallbackHost)
        assertEquals(
            listOf(
                Triple("api.cloudflareclient.com", "POST", "/v0a4471/reg"),
                Triple("cloudflareclient.com", "POST", "/v0a4471/reg"),
                Triple("cloudflareclient.com", "PATCH", "/v0a4471/reg/dev-123"),
            ),
            calls,
        )

        val jsonObj = Json.parseToJsonElement(success.configJsonBytes.toString(Charsets.UTF_8)).jsonObject
        assertEquals("dev-123", jsonObj["id"]!!.jsonPrimitive.content)
        assertEquals("tok-abc", jsonObj["access_token"]!!.jsonPrimitive.content)
        assertEquals("162.159.198.1", jsonObj["endpoint_v4"]!!.jsonPrimitive.content)
        assertEquals("2606:4700:103::", jsonObj["endpoint_v6"]!!.jsonPrimitive.content)
        assertEquals("162.159.198.2", jsonObj["endpoint_h2_v4"]!!.jsonPrimitive.content)
        assertEquals("172.16.0.2", jsonObj["ipv4"]!!.jsonPrimitive.content)
        assertEquals("2606:4700:110::2", jsonObj["ipv6"]!!.jsonPrimitive.content)

        val sec1 = Base64.getDecoder().decode(jsonObj["private_key"]!!.jsonPrimitive.content)
        // RFC 5915 SEC 1 ECPrivateKey SEQUENCE for P-256 has exact length 121 bytes (0x30 0x77 ...).
        assertEquals(0x30.toByte(), sec1[0])
        assertEquals(0x77.toByte(), sec1[1])
        assertEquals(121, sec1.size)
        // Version = 1
        assertEquals(0x02.toByte(), sec1[2])
        assertEquals(0x01.toByte(), sec1[3])
        assertEquals(0x01.toByte(), sec1[4])
    }

    @Test
    fun directRouteSucceedsWithoutFallbackWhenReachable() {
        val transport = WarpDirectRegistrar.HttpTransport { route, method, _, _, _ ->
            assertEquals(WarpDirectRegistrar.API_HOST, route.connectHost)
            val json = if (method == "POST") {
                """{"id":"dev-1","token":"tok-1"}"""
            } else {
                """{"id":"dev-1","config":{"peers":[{"public_key":"PUB","endpoint":{"v4":"162.159.198.1:0","v6":"[2606::1]:0"}}],"interface":{"addresses":{"v4":"172.16.0.2","v6":"2606::2"}}}}"""
            }
            WarpDirectRegistrar.RawHttpResponse(200, json.toByteArray(Charsets.UTF_8))
        }

        val result = WarpDirectRegistrar.register(transport = transport)
        assertTrue(result is WarpDirectRegistrar.RegistrationResult.Success)
        assertFalse((result as WarpDirectRegistrar.RegistrationResult.Success).usedFallbackHost)
    }

    @Test
    fun parsesChunkedHttpResponseCorrectly() {
        val raw = (
            "HTTP/1.1 200 OK\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "Content-Type: application/json\r\n\r\n" +
                "5\r\n{\"a\":\r\n" +
                "2\r\n1}\r\n" +
                "0\r\n\r\n"
            ).toByteArray(Charsets.ISO_8859_1)

        val parsed = WarpDirectRegistrar.parseHttpResponse(ByteArrayInputStream(raw))
        assertEquals(200, parsed.statusCode)
        assertEquals("""{"a":1}""", parsed.body.toString(Charsets.UTF_8))
    }

    @Test
    fun stripsEndpointsSafely() {
        assertEquals("162.159.198.1", WarpDirectRegistrar.stripEndpointV4("162.159.198.1:0"))
        assertEquals("162.159.198.1", WarpDirectRegistrar.stripEndpointV4("162.159.198.1"))
        assertEquals("2606:4700:103::", WarpDirectRegistrar.stripEndpointV6("[2606:4700:103::]:0"))
        assertEquals("2606:4700:103::", WarpDirectRegistrar.stripEndpointV6("2606:4700:103::"))
    }
}
