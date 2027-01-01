package dev.snrtease.snapper.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartDnsCheckerTest {

    @Test
    fun buildsValidRfc1035QueryPacket() {
        val packet = SmartDnsChecker.buildDnsQuery(domain = "example.com.", transactionId = 0xBEEF)

        // Header: 12 bytes
        assertEquals(0xBE, packet[0].toInt() and 0xFF)
        assertEquals(0xEF, packet[1].toInt() and 0xFF)
        // Flags: RD=1 (0x0100)
        assertEquals(0x01, packet[2].toInt() and 0xFF)
        assertEquals(0x00, packet[3].toInt() and 0xFF)
        // QDCOUNT = 1
        assertEquals(0x00, packet[4].toInt() and 0xFF)
        assertEquals(0x01, packet[5].toInt() and 0xFF)
        // ANCOUNT = NSCOUNT = ARCOUNT = 0
        for (i in 6..11) {
            assertEquals(0, packet[i].toInt() and 0xFF)
        }

        // QNAME: \x07example\x03com\x00
        assertEquals(7, packet[12].toInt() and 0xFF)
        assertEquals("example", String(packet, 13, 7, Charsets.US_ASCII))
        assertEquals(3, packet[20].toInt() and 0xFF)
        assertEquals("com", String(packet, 21, 3, Charsets.US_ASCII))
        assertEquals(0, packet[24].toInt() and 0xFF)

        // QTYPE = A (1), QCLASS = IN (1)
        assertEquals(0x00, packet[25].toInt() and 0xFF)
        assertEquals(0x01, packet[26].toInt() and 0xFF)
        assertEquals(0x00, packet[27].toInt() and 0xFF)
        assertEquals(0x01, packet[28].toInt() and 0xFF)
        assertEquals(29, packet.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankProbeDomain() {
        SmartDnsChecker.buildDnsQuery(domain = "   ", transactionId = 1)
    }

    @Test
    fun parsesValidNoErrorAndNxDomainResponses() {
        val noError = byteArrayOf(
            0x12, 0x34,             // txId
            0x81.toByte(), 0x80.toByte(), // QR=1, RD=1, RA=1, RCODE=0 (NOERROR)
            0x00, 0x01,             // QDCOUNT=1
            0x00, 0x02,             // ANCOUNT=2
            0x00, 0x00,
            0x00, 0x00,
        )
        val parsedOk = SmartDnsChecker.parseDnsResponse(noError, expectedTransactionId = 0x1234)
            as DnsWireParseResult.Valid
        assertEquals(0, parsedOk.rcode)
        assertEquals(2, parsedOk.answerCount)
        assertEquals("NOERROR", SmartDnsChecker.rcodeLabel(parsedOk.rcode))

        val nxDomain = noError.copyOf().apply {
            this[3] = 0x83.toByte() // RCODE=3 (NXDOMAIN)
            this[7] = 0x00
        }
        val parsedNx = SmartDnsChecker.parseDnsResponse(nxDomain, expectedTransactionId = 0x1234)
            as DnsWireParseResult.Valid
        assertEquals(3, parsedNx.rcode)
        assertEquals(0, parsedNx.answerCount)
        assertEquals("NXDOMAIN", SmartDnsChecker.rcodeLabel(parsedNx.rcode))
    }

    @Test
    fun rejectsShortMismatchedAndNonResponsePackets() {
        assertTrue(
            SmartDnsChecker.parseDnsResponse(byteArrayOf(0x12, 0x34), 0x1234)
                is DnsWireParseResult.Invalid,
        )

        val wrongTx = byteArrayOf(
            0xAA.toByte(), 0xBB.toByte(),
            0x81.toByte(), 0x80.toByte(),
            0x00, 0x01, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00,
        )
        assertTrue(
            SmartDnsChecker.parseDnsResponse(wrongTx, 0x1234)
                is DnsWireParseResult.Invalid,
        )

        val queryInsteadOfResponse = byteArrayOf(
            0x12, 0x34,
            0x01, 0x00, // QR=0
            0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00,
        )
        assertTrue(
            SmartDnsChecker.parseDnsResponse(queryInsteadOfResponse, 0x1234)
                is DnsWireParseResult.Invalid,
        )
    }
}
