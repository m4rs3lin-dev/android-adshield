package com.adshield.blocker

import com.adshield.blocker.filter.DomainMatcher
import com.adshield.blocker.filter.ListParser
import com.adshield.blocker.net.DnsMessage
import com.adshield.blocker.net.IpPacket
import com.adshield.blocker.net.PROTO_TCP
import com.adshield.blocker.net.PROTO_UDP
import com.adshield.blocker.net.TCP_ACK
import com.adshield.blocker.net.TCP_PSH
import com.adshield.blocker.net.TCP_RST
import com.adshield.blocker.net.TCP_SYN
import com.adshield.blocker.net.TcpDns
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private fun query(name: String, type: Int = 1): ByteArray {
        val qname = name.split('.').fold(ByteArray(0)) { acc, label ->
            acc + byteArrayOf(label.length.toByte()) + label.toByteArray()
        }
        return byteArrayOf(0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0) + qname +
            byteArrayOf(0, 0, type.toByte(), 0, 1)
    }

    private fun domains(line: String) = ListParser.parseLine(line).map { it.domain }

    @Test
    fun parsesSupportedFormats() {
        assertEquals(listOf("ads.example.com"), domains("0.0.0.0 ads.example.com"))
        assertEquals(listOf("a.com", "b.com"), domains("127.0.0.1\ta.com b.com # comment"))
        assertEquals(listOf("ads.net"), domains("||ads.net^"))
        assertEquals(listOf("plain.org"), domains("plain.org"))
        assertTrue(ListParser.parseLine("@@||good.com^|").single().allow)
    }

    @Test
    fun ignoresRulesThatWouldOverblock() {
        for (line in listOf(
            "# comment", "! comment", "[Adblock Plus 2.0]", "example.com##.banner", "0.0.0.0 0.0.0.0",
            "127.0.0.1 localhost", "||site.com^\$third-party", "||ads.*^", "/regex/", "192.168.1.1 router.local",
            "||1.2.3.4^",
        )) {
            assertEquals(line, emptyList<String>(), domains(line))
        }
    }

    @Test
    fun matchesSubdomainsAndExceptions() {
        val matcher = DomainMatcher(setOf("ads.com", "tracker.co.uk"), setOf("ok.ads.com"))
        assertTrue(matcher.isBlocked("ads.com", emptySet()))
        assertTrue(matcher.isBlocked("X.Y.Ads.com.", emptySet()))
        assertFalse(matcher.isBlocked("badads.com", emptySet()))
        assertFalse(matcher.isBlocked("co.uk", emptySet()))
        assertFalse(matcher.isBlocked("a.ok.ads.com", emptySet()))
        assertFalse(matcher.isBlocked("x.ads.com", setOf("ads.com")))
    }

    @Test
    fun buildsBlockedAnswers() {
        val q = query("ads.com")
        val question = DnsMessage.parseQuestion(q)!!
        assertEquals("ads.com", question.name)
        val a = DnsMessage.blockedResponse(q, question, nxdomain = false)
        assertEquals(q.size + 16, a.size)
        assertEquals(1, DnsMessage.u16(a, 6))
        assertArrayEquals(ByteArray(4), a.copyOfRange(a.size - 4, a.size))
        assertEquals(0x81, a[2].toInt() and 0xFF)

        val q6 = query("ads.com", 28)
        assertEquals(q6.size + 28, DnsMessage.blockedResponse(q6, DnsMessage.parseQuestion(q6)!!, false).size)
        val nx = DnsMessage.blockedResponse(q, question, nxdomain = true)
        assertEquals(3, nx[3].toInt() and 0x0F)
        assertNull(DnsMessage.parseQuestion(a)) // ответ не разбирается как запрос
        assertNull(DnsMessage.parseQuestion(q.copyOf(15)))
    }

    /** Строит пакет «клиент → сервер», разворачивая его через udpReply/tcpReply. */
    private fun template(version: Int, sourcePort: Int, destPort: Int, seq: Long = 0, ack: Long = 0): IpPacket {
        val size = if (version == 4) 4 else 16
        val client = ByteArray(size) { 1 }
        val server = ByteArray(size) { 2 }
        // поля перевёрнуты: функция ответа поменяет их местами
        return IpPacket(version, PROTO_UDP, server, client, destPort, sourcePort, ByteArray(0), seq, ack)
    }

    private fun assertValidChecksums(raw: ByteArray) {
        val p = IpPacket.parse(raw, raw.size)!!
        val header = if (p.version == 4) 20 else 40
        if (p.version == 4) assertEquals(0, IpPacket.checksum(raw, 20))
        val segment = raw.copyOfRange(header, raw.size)
        assertEquals(0, IpPacket.transportChecksum(p.source, p.destination, p.protocol, segment))
    }

    @Test
    fun udpPacketsRoundTrip() {
        for (version in listOf(4, 6)) {
            val data = query("example.com")
            val raw = IpPacket.udpReply(template(version, 40000, 53), data)
            assertValidChecksums(raw)
            val p = IpPacket.parse(raw, raw.size)!!
            assertEquals(40000, p.sourcePort)
            assertEquals(53, p.destinationPort)
            assertArrayEquals(data, p.payload)
            assertNull(IpPacket.parse(raw, raw.size - 1))
        }
    }

    @Test
    fun tcpDnsHandshakeQueryAndReset() {
        val sent = mutableListOf<IpPacket>()
        val dns = TcpDns(
            send = { assertValidChecksums(it); sent += IpPacket.parse(it, it.size)!! },
            resolve = { q, callback -> callback(q + ByteArray(2000)) },
        )
        fun client(port: Int, flags: Int, seq: Long, ack: Long, data: ByteArray = ByteArray(0)): IpPacket {
            val raw = IpPacket.tcpReply(template(4, 50000, port), flags, seq, ack, data)
            return IpPacket.parse(raw, raw.size)!!.also { assertEquals(PROTO_TCP, it.protocol) }
        }

        dns.handle(client(53, TCP_SYN, 0xFFFFFFFFL, 0))
        assertEquals(TCP_SYN or TCP_ACK, sent.last().flags)
        assertEquals(0L, sent.last().ack) // переполнение 32-битного номера

        val q = query("example.com")
        val framed = byteArrayOf(0, q.size.toByte()) + q
        sent.clear()
        dns.handle(client(53, TCP_PSH or TCP_ACK, 0, 1001, framed))
        assertEquals(TCP_ACK, sent[0].flags)
        val response = sent.drop(1).fold(ByteArray(0)) { acc, p -> acc + p.payload }
        assertEquals(q.size + 2000, DnsMessage.u16(response, 0))
        assertEquals(q.size + 2002, response.size)
        assertEquals(1001L + sent[1].payload.size, sent[2].seq)

        sent.clear()
        dns.handle(client(853, TCP_SYN, 5, 0))
        assertEquals(TCP_RST or TCP_ACK, sent.single().flags)
        assertEquals(6L, sent.single().ack)
    }
}
