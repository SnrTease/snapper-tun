package dev.snrtease.snapper.data

import org.junit.Assert.assertEquals
import org.junit.Test

class WarpSettingsDecodeTest {

    @Test
    fun ignoresLegacyRemovedFieldsAndPreservesUsqueTransport() {
        val legacyVlessJson = """
            {
              "mode": "VLESS",
              "usqueTransport": "HTTP2",
              "vless": {
                "server": "proxy.example.com",
                "serverPort": 443,
                "uuid": "00000000-0000-0000-0000-000000000000",
                "security": "REALITY"
              },
              "socks5": null
            }
        """.trimIndent()

        val decoded = WarpSettingsRepository.decodeSettings(legacyVlessJson)
        assertEquals(WarpSettings(usqueTransport = UsqueTransport.HTTP2), decoded)
    }

    @Test
    fun fallsBackToHttp3OnMissingOrCorruptedJson() {
        val legacySocksJson = """{"mode":"SOCKS5","socks5":{"server":"198.51.100.1","serverPort":1080}}"""
        assertEquals(
            WarpSettings(usqueTransport = UsqueTransport.HTTP3),
            WarpSettingsRepository.decodeSettings(legacySocksJson),
        )
        assertEquals(WarpSettings(), WarpSettingsRepository.decodeSettings(null))
        assertEquals(WarpSettings(), WarpSettingsRepository.decodeSettings(""))
        assertEquals(WarpSettings(), WarpSettingsRepository.decodeSettings("{broken"))
    }
}
