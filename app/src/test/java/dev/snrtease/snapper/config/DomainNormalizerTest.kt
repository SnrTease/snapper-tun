package dev.snrtease.snapper.config

import dev.snrtease.snapper.config.DomainNormalizer.NormalizationResult
import dev.snrtease.snapper.config.DomainNormalizer.RejectionReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainNormalizerTest {

    @Test
    fun normalizesFullUrlWithQueryFragmentAndUserInfo() {
        val result = DomainNormalizer.normalize(
            "https://user:pass@www.YouTube.com:8443/watch?v=dQw4w9WgXcQ&t=42#comments",
        )
        assertEquals("youtube.com", result)
    }

    @Test
    fun preservesSubdomain() {
        assertEquals("music.youtube.com", DomainNormalizer.normalize("https://music.youtube.com/home"))
        assertEquals("m.youtube.com", DomainNormalizer.normalize("m.youtube.com"))
    }

    @Test
    fun stripsWildcardPrefix() {
        assertEquals("example.com", DomainNormalizer.normalize("*.example.com"))
        assertEquals("example.com", DomainNormalizer.normalize("https://*.example.com/path"))
        assertEquals("example.com", DomainNormalizer.normalize("*.www.example.com."))
    }

    @Test
    fun stripsWwwAndTrailingDot() {
        assertEquals("example.com", DomainNormalizer.normalize("www.example.com."))
        assertEquals("example.com", DomainNormalizer.normalize("https://www.example.com./a/b"))
    }

    @Test
    fun stripsPort8443() {
        assertEquals("example.com", DomainNormalizer.normalize("example.com:8443"))
        assertEquals("example.com", DomainNormalizer.normalize("https://example.com:8443/api"))
    }

    @Test
    fun convertsCyrillicIdnToPunycode() {
        assertEquals("xn--e1afmkfd.xn--p1ai", DomainNormalizer.normalize("пример.рф"))
        assertEquals(
            "xn--e1afmkfd.xn--p1ai",
            DomainNormalizer.normalize("https://www.ПРИМЕР.РФ:8443/путь?x=1#top"),
        )
    }

    @Test
    fun lowercasesAndTrimsInput() {
        assertEquals("googlevideo.com", DomainNormalizer.normalize("   HTTPS://GOOGLEVIDEO.COM/   "))
    }

    @Test
    fun rejectsBlankAndWhitespaceInputs() {
        assertEquals(
            NormalizationResult.Invalid(RejectionReason.BLANK),
            DomainNormalizer.normalizeDetailed(""),
        )
        assertEquals(
            NormalizationResult.Invalid(RejectionReason.BLANK),
            DomainNormalizer.normalizeDetailed("   \t\n  "),
        )
        assertEquals(
            NormalizationResult.Invalid(RejectionReason.CONTAINS_WHITESPACE),
            DomainNormalizer.normalizeDetailed("example .com"),
        )
        assertEquals(
            NormalizationResult.Invalid(RejectionReason.CONTAINS_WHITESPACE),
            DomainNormalizer.normalizeDetailed("not a url"),
        )
    }

    @Test
    fun rejectsSingleWordWithoutDot() {
        assertEquals(
            NormalizationResult.Invalid(RejectionReason.MISSING_DOT),
            DomainNormalizer.normalizeDetailed("localhost"),
        )
        assertEquals(
            NormalizationResult.Invalid(RejectionReason.MISSING_DOT),
            DomainNormalizer.normalizeDetailed("https://youtube/watch"),
        )
        assertNull(DomainNormalizer.normalize("www.com"))
    }

    @Test
    fun rejectsGarbageAndInvalidLabels() {
        val invalidInputs = listOf(
            "???",
            "-example.com",
            "example-.com",
            "exa_mple.com",
            "a..b.com",
            "example.com..",
            "*.*.example.com",
            "sub.*.example.com",
            "https://example.com:abc",
            "https://example.com:99999",
            "https://example.com:",
            "https:///only-path",
            "javascript:alert(1)",
            "example.123",
        )
        for (input in invalidInputs) {
            val result = DomainNormalizer.normalizeDetailed(input)
            assertTrue("Expected invalid for '$input', got $result", result is NormalizationResult.Invalid)
        }
    }

    @Test
    fun rejectsBareIpAddressesByDefaultAndAllowsWhenRequested() {
        assertEquals(
            NormalizationResult.Invalid(RejectionReason.IP_ADDRESS),
            DomainNormalizer.normalizeDetailed("1.1.1.1"),
        )
        assertEquals(
            NormalizationResult.Invalid(RejectionReason.IP_ADDRESS),
            DomainNormalizer.normalizeDetailed("http://192.168.1.1:8080/status"),
        )
        assertEquals(
            NormalizationResult.Invalid(RejectionReason.IP_ADDRESS),
            DomainNormalizer.normalizeDetailed("2001:db8::1"),
        )
        assertEquals(
            NormalizationResult.Invalid(RejectionReason.IP_ADDRESS),
            DomainNormalizer.normalizeDetailed("https://[::1]:8443/"),
        )

        assertEquals("1.1.1.1", DomainNormalizer.normalize("1.1.1.1", allowIp = true))
        assertEquals("2001:db8::1", DomainNormalizer.normalize("2001:db8::1", allowIp = true))
        assertEquals("::1", DomainNormalizer.normalize("https://[::1]:8443/", allowIp = true))
    }
}
