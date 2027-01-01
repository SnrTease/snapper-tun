package dev.snrtease.snapper.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartDnsRepositoryDecodeTest {

    @Test
    fun decodesProfilesIgnoringUnknownLegacyFields() {
        val raw = """
            [
              {
                "id": "p1",
                "name": "Geo DNS",
                "protocol": "DOT",
                "server": "dns.example.org",
                "note": "test note",
                "domains": ["game.example.org"],
                "enabled": true,
                "legacyPackages": ["com.example.game"],
                "legacyExtraField": 42
              }
            ]
        """.trimIndent()

        val decoded = SmartDnsRepository.decodeProfiles(raw)
        assertEquals(1, decoded.size)
        val profile = decoded.first()
        assertEquals("p1", profile.id)
        assertEquals("Geo DNS", profile.name)
        assertEquals(SmartDnsProtocol.DOT, profile.protocol)
        assertEquals("dns.example.org", profile.server)
        assertEquals("test note", profile.note)
        assertEquals(setOf("game.example.org"), profile.domains)
        assertTrue(profile.enabled)
    }

    @Test
    fun returnsEmptyListForNullBlankOrCorruptJson() {
        assertTrue(SmartDnsRepository.decodeProfiles(null).isEmpty())
        assertTrue(SmartDnsRepository.decodeProfiles("   ").isEmpty())
        assertTrue(SmartDnsRepository.decodeProfiles("{broken").isEmpty())
        assertTrue(SmartDnsRepository.decodeProfiles("""[{"id":"x","protocol":"FTP"}]""").isEmpty())
    }
}
