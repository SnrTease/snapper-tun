package dev.snrtease.snapper.data

import org.junit.Assert.assertEquals
import org.junit.Test

class WarpSettingsDecodeTest {

    @Test
    fun ignoresLegacyRemovedFieldsAndDefaultsSniToYandexRu() {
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
        assertEquals(
            WarpSettings(
                usqueTransport = UsqueTransport.HTTP2,
                sniAddress = "yandex.ru",
            ),
            decoded,
        )
    }

    @Test
    fun normalizesValidSniAndFallsBackOnBlankOrInvalidSni() {
        val valid = """{"usqueTransport":"HTTP3","sniAddress":"https://WWW.Cloudflare.com./"}"""
        assertEquals(
            WarpSettings(usqueTransport = UsqueTransport.HTTP3, sniAddress = "cloudflare.com"),
            WarpSettingsRepository.decodeSettings(valid),
        )

        val invalid = """{"usqueTransport":"HTTP2","sniAddress":"not a domain"}"""
        assertEquals(
            WarpSettings(usqueTransport = UsqueTransport.HTTP2, sniAddress = "yandex.ru"),
            WarpSettingsRepository.decodeSettings(invalid),
        )

        val blank = """{"usqueTransport":"HTTP3","sniAddress":"   "}"""
        assertEquals(
            WarpSettings(usqueTransport = UsqueTransport.HTTP3, sniAddress = "yandex.ru"),
            WarpSettingsRepository.decodeSettings(blank),
        )
    }

    @Test
    fun fallsBackToDefaultsOnMissingOrCorruptedJson() {
        val legacySocksJson = """{"mode":"SOCKS5","socks5":{"server":"198.51.100.1","serverPort":1080}}"""
        assertEquals(
            WarpSettings(usqueTransport = UsqueTransport.HTTP3, sniAddress = "yandex.ru"),
            WarpSettingsRepository.decodeSettings(legacySocksJson),
        )
        assertEquals(WarpSettings(), WarpSettingsRepository.decodeSettings(null))
        assertEquals(WarpSettings(), WarpSettingsRepository.decodeSettings(""))
        assertEquals(WarpSettings(), WarpSettingsRepository.decodeSettings("{broken"))
    }
}
