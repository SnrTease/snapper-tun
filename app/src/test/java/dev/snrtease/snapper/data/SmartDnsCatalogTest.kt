package dev.snrtease.snapper.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartDnsCatalogTest {

    @Test
    fun validatesCatalogSkippingInvalidHttpAndDuplicateEntriesAndIgnoresUnknownFields() {
        val raw = """
            {
              "schemaVersion": 1,
              "updatedAt": "2027-01-01T12:00:00Z",
              "extraCatalogField": "ignored",
              "entries": [
                {
                  "id": "entry-dot",
                  "name": "Example DoT",
                  "protocol": "DOT",
                  "server": "tls://dot.example.org:853",
                  "apps": ["com.example.game", " com.example.game "],
                  "domains": ["https://www.game.example.org/login", "auth.example.org", "not a domain"],
                  "note": "Sample note",
                  "verifiedAt": "2027-01-01",
                  "unknownEntryField": 123
                },
                {
                  "id": "entry-dot",
                  "name": "Duplicate ID",
                  "protocol": "DOH",
                  "server": "https://doh.example.org/dns-query",
                  "domains": ["dup.example.org"]
                },
                {
                  "id": "entry-http",
                  "name": "Insecure HTTP",
                  "protocol": "DOH",
                  "server": "http://doh.example.org/dns-query",
                  "domains": ["bad.example.org"]
                },
                {
                  "id": "entry-empty-domains",
                  "name": "Empty Domains",
                  "protocol": "DOT",
                  "server": "dot2.example.org",
                  "domains": []
                },
                {
                  "id": "entry-doh",
                  "name": "Example DoH",
                  "protocol": "DOH",
                  "server": "https://doh.example.org/dns-query",
                  "domains": ["api.example.org"]
                }
              ]
            }
        """.trimIndent()

        val result = SmartDnsCatalogValidator.parseAndValidate(raw) as CatalogParseResult.Valid
        assertEquals("2027-01-01T12:00:00Z", result.catalog.updatedAt)
        assertEquals(2, result.catalog.entries.size)
        assertEquals(3, result.skippedCount)

        val first = result.catalog.entries[0]
        assertEquals("entry-dot", first.id)
        assertEquals("dot.example.org", first.server)
        assertEquals(setOf("com.example.game"), first.apps)
        assertEquals(setOf("auth.example.org", "game.example.org"), first.domains)
        assertEquals("2027-01-01", first.verifiedAt)

        // Imported profiles must always start disabled.
        val profile = first.toDisabledProfile()
        assertFalse(profile.enabled)
        assertEquals(first.domains, profile.domains)

        assertEquals("entry-doh", result.catalog.entries[1].id)
    }

    @Test
    fun acceptsEmptyCatalogAndRejectsUnsupportedSchemaVersion() {
        val empty = SmartDnsCatalogValidator.parseAndValidate(
            """{"schemaVersion":1,"updatedAt":"","entries":[]}""",
        ) as CatalogParseResult.Valid
        assertTrue(empty.catalog.entries.isEmpty())
        assertEquals(0, empty.skippedCount)

        val badSchema = SmartDnsCatalogValidator.parseAndValidate(
            """{"schemaVersion":2,"entries":[]}""",
        )
        assertTrue(badSchema is CatalogParseResult.Invalid)
        assertTrue(SmartDnsCatalogValidator.parseAndValidate("{broken") is CatalogParseResult.Invalid)
    }

    @Test
    fun capsCatalogEntriesAtMaxLimit() {
        val entriesJson = (1..105).joinToString(",") { idx ->
            """{"id":"id-$idx","name":"Entry $idx","protocol":"DOT","server":"dns$idx.example.org","domains":["d$idx.example.org"]}"""
        }
        val result = SmartDnsCatalogValidator.parseAndValidate(
            """{"schemaVersion":1,"entries":[$entriesJson]}""",
        ) as CatalogParseResult.Valid
        assertEquals(SmartDnsCatalogValidator.MAX_ENTRIES, result.catalog.entries.size)
        assertEquals(5, result.skippedCount)
    }

    @Test
    fun validatesHttpsCatalogUrlsOnly() {
        assertNotNull(SmartDnsCatalogValidator.validateCatalogUrl(SmartDnsCatalogValidator.DEFAULT_CATALOG_URL))
        assertNull(SmartDnsCatalogValidator.validateCatalogUrl("http://example.com/smart-dns.json"))
        assertNull(SmartDnsCatalogValidator.validateCatalogUrl("https://user:pass@example.com/smart-dns.json"))
        assertNull(SmartDnsCatalogValidator.validateCatalogUrl("https://example.com/smart dns.json"))
        assertNull(SmartDnsCatalogValidator.validateCatalogUrl(""))
    }

    @Test
    fun decodeCacheFallsBackSafelyOnCorruptOrInsecureUrl() {
        val fallback = SmartDnsCatalogRepository.decodeCache("{broken")
        assertEquals(SmartDnsCatalogValidator.DEFAULT_CATALOG_URL, fallback.catalogUrl)

        val insecure = SmartDnsCatalogRepository.decodeCache(
            """{"catalogUrl":"http://evil.example/c.json","lastFetchedAtEpochMs":10}""",
        )
        assertEquals(SmartDnsCatalogValidator.DEFAULT_CATALOG_URL, insecure.catalogUrl)
        assertEquals(10L, insecure.lastFetchedAtEpochMs)
    }
}
