package dev.snrtease.snapper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceCheckerTest {

    @Test
    fun parsesValidWarpOnResponse() {
        val body = """
            fl=123f45
            h=www.cloudflare.com
            ip=104.28.1.2
            ts=1735689600.000
            visit_scheme=https
            colo=FRA
            loc=DE
            warp=on
        """.trimIndent()

        val result = TraceChecker.parseTrace(body)
        assertEquals(
            TraceCheckResult.Success(
                TraceResult(
                    warp = "on",
                    loc = "DE",
                    colo = "FRA",
                    ip = "104.28.1.2",
                ),
            ),
            result,
        )
    }

    @Test
    fun parsesValidWarpOffResponse() {
        val body = "ip=198.51.100.42\r\ncolo=AMS\r\nloc=NL\r\nwarp=off\r\n"

        val result = TraceChecker.parseTrace(body)
        assertEquals(
            TraceCheckResult.Success(
                TraceResult(
                    warp = "off",
                    loc = "NL",
                    colo = "AMS",
                    ip = "198.51.100.42",
                ),
            ),
            result,
        )
    }

    @Test
    fun rejectsIncompleteResponseMissingRequiredFields() {
        val body = """
            warp=on
            loc=DE
            ip=
        """.trimIndent()

        val result = TraceChecker.parseTrace(body)
        assertTrue(result is TraceCheckResult.Failure)
        val message = (result as TraceCheckResult.Failure).message
        assertTrue(message.contains("colo"))
        assertTrue(message.contains("ip"))
    }

    @Test
    fun rejectsBlankAndEmptyString() {
        assertTrue(TraceChecker.parseTrace("") is TraceCheckResult.Failure)
        assertTrue(TraceChecker.parseTrace("   \n\t  ") is TraceCheckResult.Failure)
    }

    @Test
    fun skipsLinesWithoutEqualsAndRejectsWhenOnlyMalformedLinesExist() {
        val malformedOnly = """
            not-a-key-value-line
            another line without separator
            =value-without-key
        """.trimIndent()
        assertTrue(TraceChecker.parseTrace(malformedOnly) is TraceCheckResult.Failure)

        val mixed = """
            comment without equals
            warp=on
            loc=US
            =ignored
            colo=ORD
            ip=203.0.113.10
        """.trimIndent()
        assertEquals(
            TraceCheckResult.Success(
                TraceResult(
                    warp = "on",
                    loc = "US",
                    colo = "ORD",
                    ip = "203.0.113.10",
                ),
            ),
            TraceChecker.parseTrace(mixed),
        )
    }

    @Test
    fun evaluatesThroughputPassingAbove100KbAndFailingOn24KbCutoff() {
        val okResult = TraceChecker.evaluateThroughput(
            bytesDownloaded = 131_072,
            targetBytes = 131_072,
            minRequiredBytes = 102_400,
            elapsedMs = 500L,
        )
        assertTrue(okResult.ok)
        assertEquals(256, okResult.speedKBps)

        val truncated = TraceChecker.evaluateThroughput(
            bytesDownloaded = 23_786,
            targetBytes = 131_072,
            minRequiredBytes = 102_400,
            elapsedMs = 6_000L,
        )
        assertEquals(false, truncated.ok)
        assertTrue(truncated.errorMessage?.contains("23 КБ") == true)

        val errored = TraceChecker.evaluateThroughput(
            bytesDownloaded = 131_072,
            targetBytes = 131_072,
            minRequiredBytes = 102_400,
            elapsedMs = 1_000L,
            errorMessage = "timeout",
        )
        assertEquals(false, errored.ok)
        assertEquals("timeout", errored.errorMessage)
    }
}
