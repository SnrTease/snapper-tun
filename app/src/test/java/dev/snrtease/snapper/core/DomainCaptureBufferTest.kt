package dev.snrtease.snapper.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DomainCaptureBufferTest {

    private class FakeLogStreamSource : LogStreamSource {
        val stream = MutableSharedFlow<String>(extraBufferCapacity = 64)
        override val lines: Flow<String> = stream
    }

    @Test
    fun extractsAndNormalizesDomainsFromLogLinesAndFiltersNoise() {
        assertEquals(
            "rr3---sn-4g5e6nsz.googlevideo.com",
            DomainCaptureBuffer.extractDomain(
                "INFO[0012] [12345 12ms] router: outbound connection to rr3---sn-4g5e6nsz.googlevideo.com:443",
            ),
        )
        assertEquals(
            "youtube.com",
            DomainCaptureBuffer.extractDomain(
                "INFO[0005] dns: exchanged AAAA www.YouTube.com. 120 IN AAAA 2001:db8::1",
            ),
        )
        assertEquals(
            "i.ytimg.com",
            DomainCaptureBuffer.extractDomain(
                "DEBUG https://i.ytimg.com:443/vi/abc/hqdefault.jpg?sqp=1",
            ),
        )
        assertEquals(
            "xn--e1afmkfd.xn--p1ai",
            DomainCaptureBuffer.extractDomain("dns: lookup пример.рф."),
        )
        assertEquals(
            "rr1.googlevideo.com",
            DomainCaptureBuffer.extractDomain("DEBUG[0003] sniffed protocol: tls, domain: rr1.googlevideo.com"),
        )

        val ignoredLines = listOf(
            "",
            "   \t  ",
            "outbound connection to 142.250.185.14:443",
            "outbound connection to [2001:db8::1]:443",
            "outbound connection to 127.0.0.1:1080",
            "outbound connection to localhost:1080",
            "outbound connection to app.localhost:8080",
            "outbound connection to printer.local:5353",
            "INFO[0001] sing-box started in 12.34ms (v1.14.13)",
            "match package_name=[com.google.android.youtube]",
            "INFO[0004] router: found package name: com.android.shell",
            "INFO[0004] router: found package name: com.tgwsproxy.android, com.example.app",
            "INFO[0004] router: found process path: /system/bin/curl, user id: 2000",
            "inbound/tun[tun-in]: tun interface initialized mtu=1408",
        )
        for (line in ignoredLines) {
            assertNull("Expected null for '$line'", DomainCaptureBuffer.extractDomain(line))
        }
    }

    @Test
    fun deduplicatesDomainsCountsHitsAndMarksAlreadyAdded() = runTest {
        val source = FakeLogStreamSource()
        val buffer = DomainCaptureBuffer(
            scope = backgroundScope,
            logSource = source,
            maxEntries = 10,
            defaultDurationSeconds = 20,
        )
        buffer.updateCustomDomains(setOf("https://www.youtube.com/"))

        buffer.start()
        runCurrent()

        source.stream.emit("outbound connection to www.youtube.com:443")
        source.stream.emit("outbound connection to googlevideo.com:443")
        source.stream.emit("outbound connection to youtube.com:443")
        source.stream.emit("outbound connection to 127.0.0.1:1080")
        runCurrent()

        val items = buffer.capturedDomains.value
        assertEquals(2, items.size)

        // Most recently seen comes first.
        assertEquals(CapturedDomain("youtube.com", hitCount = 2, isAlreadyAdded = true), items[0])
        assertEquals(CapturedDomain("googlevideo.com", hitCount = 1, isAlreadyAdded = false), items[1])

        buffer.updateCustomDomains(setOf("youtube.com", "googlevideo.com"))
        assertTrue(buffer.capturedDomains.value.all { it.isAlreadyAdded })

        buffer.stop()
    }

    @Test
    fun evictsOldestEntriesWhenBufferCapacityIsReached() = runTest {
        val source = FakeLogStreamSource()
        val buffer = DomainCaptureBuffer(
            scope = backgroundScope,
            logSource = source,
            maxEntries = 3,
            defaultDurationSeconds = 20,
        )

        buffer.start()
        runCurrent()

        source.stream.emit("outbound connection to one.example.com:443")
        source.stream.emit("outbound connection to two.example.com:443")
        source.stream.emit("outbound connection to three.example.com:443")
        // Refresh "one.example.com" so "two.example.com" becomes the oldest entry.
        source.stream.emit("outbound connection to one.example.com:443")
        source.stream.emit("outbound connection to four.example.com:443")
        runCurrent()

        val domains = buffer.capturedDomains.value.map { it.domain }
        assertEquals(listOf("four.example.com", "one.example.com", "three.example.com"), domains)
        assertFalse("two.example.com" in domains)

        buffer.stop()
    }

    @Test
    fun autoStopsAfterConfiguredDurationWithCountdown() = runTest {
        val source = FakeLogStreamSource()
        val buffer = DomainCaptureBuffer(
            scope = backgroundScope,
            logSource = source,
            maxEntries = 10,
            defaultDurationSeconds = 3,
        )

        buffer.start()
        runCurrent()
        assertTrue(buffer.isRecording.value)
        assertEquals(3, buffer.remainingSeconds.value)

        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(buffer.isRecording.value)
        assertEquals(2, buffer.remainingSeconds.value)

        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(buffer.isRecording.value)
        assertEquals(1, buffer.remainingSeconds.value)

        advanceTimeBy(1_000L)
        runCurrent()
        assertFalse(buffer.isRecording.value)
        assertEquals(0, buffer.remainingSeconds.value)

        // After auto-stop, newly emitted log lines must not be recorded.
        source.stream.emit("outbound connection to late.example.com:443")
        runCurrent()
        assertTrue(buffer.capturedDomains.value.isEmpty())
    }
}
