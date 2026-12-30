package com.adshield.blocker.net

import com.adshield.blocker.net.DnsMessage.put16
import com.adshield.blocker.net.DnsMessage.u16

const val PROTO_TCP = 6
const val PROTO_UDP = 17

const val TCP_FIN = 0x01
const val TCP_SYN = 0x02
const val TCP_RST = 0x04
const val TCP_PSH = 0x08
const val TCP_ACK = 0x10

/** Разобранный IPv4/IPv6 пакет с UDP или TCP внутри. */
class IpPacket(
    val version: Int,
    val protocol: Int,
    val source: ByteArray,
    val destination: ByteArray,
    val sourcePort: Int,
    val destinationPort: Int,
    val payload: ByteArray,
    val seq: Long = 0,
    val ack: Long = 0,
    val flags: Int = 0,
) {
    companion object {
        /** Возвращает null для повреждённых, фрагментированных и прочих пакетов. */
        fun parse(b: ByteArray, length: Int): IpPacket? {
            if (length < 20) return null
            val version = (b[0].toInt() and 0xF0) ushr 4
            val headerLen: Int
            val total: Int
            val proto: Int
            val src: ByteArray
            val dst: ByteArray
            when (version) {
                4 -> {
                    headerLen = (b[0].toInt() and 0x0F) * 4
                    total = u16(b, 2)
                    if (headerLen < 20 || u16(b, 6) and 0x3FFF != 0) return null
                    proto = b[9].toInt() and 0xFF
                    src = b.copyOfRange(12, 16)
                    dst = b.copyOfRange(16, 20)
                }
                6 -> {
                    if (length < 40) return null
                    headerLen = 40
                    total = 40 + u16(b, 4)
                    proto = b[6].toInt() and 0xFF
                    src = b.copyOfRange(8, 24)
                    dst = b.copyOfRange(24, 40)
                }
                else -> return null
            }
            if (total > length || total < headerLen + 8) return null
            val o = headerLen
            return when (proto) {
                PROTO_UDP -> {
                    val udpLen = u16(b, o + 4)
                    if (udpLen < 8 || o + udpLen > total) return null
                    IpPacket(version, proto, src, dst, u16(b, o), u16(b, o + 2), b.copyOfRange(o + 8, o + udpLen))
                }
                PROTO_TCP -> {
                    if (total < o + 20) return null
                    val dataOffset = ((b[o + 12].toInt() and 0xF0) ushr 4) * 4
                    if (dataOffset < 20 || o + dataOffset > total) return null
                    IpPacket(
                        version, proto, src, dst, u16(b, o), u16(b, o + 2),
                        b.copyOfRange(o + dataOffset, total),
                        seq = u32(b, o + 4), ack = u32(b, o + 8),
                        flags = b[o + 13].toInt() and 0x3F,
                    )
                }
                else -> null
            }
        }

        /** UDP-ответ: адреса и порты меняются местами. */
        fun udpReply(req: IpPacket, data: ByteArray): ByteArray {
            val segment = ByteArray(8 + data.size)
            put16(segment, 0, req.destinationPort)
            put16(segment, 2, req.sourcePort)
            put16(segment, 4, segment.size)
            data.copyInto(segment, 8)
            var sum = transportChecksum(req.destination, req.source, PROTO_UDP, segment)
            if (sum == 0) sum = 0xFFFF
            put16(segment, 6, sum)
            return wrap(req.version, req.destination, req.source, PROTO_UDP, segment)
        }

        fun tcpReply(
            req: IpPacket,
            flags: Int,
            seq: Long,
            ack: Long,
            data: ByteArray = ByteArray(0),
        ): ByteArray {
            val segment = ByteArray(20 + data.size)
            put16(segment, 0, req.destinationPort)
            put16(segment, 2, req.sourcePort)
            put32(segment, 4, seq)
            put32(segment, 8, ack)
            segment[12] = 0x50
            segment[13] = flags.toByte()
            put16(segment, 14, 65535)
            data.copyInto(segment, 20)
            put16(segment, 16, transportChecksum(req.destination, req.source, PROTO_TCP, segment))
            return wrap(req.version, req.destination, req.source, PROTO_TCP, segment)
        }

        private fun wrap(version: Int, src: ByteArray, dst: ByteArray, proto: Int, segment: ByteArray): ByteArray {
            if (version == 4) {
                val p = ByteArray(20 + segment.size)
                p[0] = 0x45
                put16(p, 2, p.size)
                put16(p, 6, 0x4000) // Don't Fragment
                p[8] = 64
                p[9] = proto.toByte()
                src.copyInto(p, 12)
                dst.copyInto(p, 16)
                put16(p, 10, checksum(p, 20))
                segment.copyInto(p, 20)
                return p
            }
            val p = ByteArray(40 + segment.size)
            p[0] = 0x60
            put16(p, 4, segment.size)
            p[6] = proto.toByte()
            p[7] = 64
            src.copyInto(p, 8)
            dst.copyInto(p, 24)
            segment.copyInto(p, 40)
            return p
        }

        /** Интернет-контрольная сумма (RFC 1071). */
        fun checksum(data: ByteArray, length: Int = data.size, initial: Long = 0): Int {
            var sum = initial
            var i = 0
            while (i + 1 < length) {
                sum += u16(data, i)
                i += 2
            }
            if (i < length) sum += (data[i].toInt() and 0xFF) shl 8
            while (sum ushr 16 != 0L) sum = (sum and 0xFFFF) + (sum ushr 16)
            return (sum.inv() and 0xFFFF).toInt()
        }

        fun transportChecksum(src: ByteArray, dst: ByteArray, proto: Int, segment: ByteArray): Int {
            var pseudo = (proto + segment.size).toLong()
            for (address in arrayOf(src, dst)) {
                for (i in address.indices step 2) pseudo += u16(address, i)
            }
            return checksum(segment, segment.size, pseudo)
        }

        private fun u32(b: ByteArray, o: Int): Long = (u16(b, o).toLong() shl 16) or u16(b, o + 2).toLong()

        private fun put32(b: ByteArray, o: Int, v: Long) {
            put16(b, o, ((v ushr 16) and 0xFFFF).toInt())
            put16(b, o + 2, (v and 0xFFFF).toInt())
        }
    }
}
