package com.adshield.blocker.net

import java.util.concurrent.ConcurrentHashMap

/**
 * Крошечный сервер DNS-over-TCP внутри TUN. Нужен только для повторных запросов по TCP,
 * когда UDP-ответ был усечён (флаг TC). Обращения на другие порты (например DoT 853)
 * сразу получают RST, чтобы Android быстро перешёл на обычный DNS.
 *
 * Канал TUN локальный и практически без потерь, поэтому повторная передача не реализована.
 */
class TcpDns(
    private val send: (ByteArray) -> Unit,
    /** Асинхронно разрешает запрос и вызывает callback с ответом. */
    private val resolve: (query: ByteArray, callback: (ByteArray) -> Unit) -> Unit,
) {
    private val buffers = ConcurrentHashMap<String, ByteArray>()

    fun handle(p: IpPacket) {
        val key = "${p.source.contentHashCode()}:${p.sourcePort}"
        val length = p.payload.size

        if (p.flags and TCP_RST != 0) {
            buffers.remove(key)
            return
        }
        if (p.destinationPort != 53) {
            send(IpPacket.tcpReply(p, TCP_RST or TCP_ACK, p.ack, p.seq + length + if (p.flags and TCP_SYN != 0) 1 else 0))
            return
        }
        if (p.flags and TCP_SYN != 0) {
            buffers.remove(key)
            send(IpPacket.tcpReply(p, TCP_SYN or TCP_ACK, ISN, p.seq + 1))
            return
        }
        if (length > 0) {
            val nextAck = p.seq + length
            send(IpPacket.tcpReply(p, TCP_ACK, p.ack, nextAck))
            val data = (buffers.remove(key) ?: ByteArray(0)) + p.payload
            if (data.size >= 2 && data.size >= 2 + DnsMessage.u16(data, 0)) {
                val query = data.copyOfRange(2, 2 + DnsMessage.u16(data, 0))
                resolve(query) { response -> sendResponse(p, nextAck, response) }
            } else if (data.size <= MAX_QUERY && buffers.size < 64) {
                buffers[key] = data
            }
        }
        if (p.flags and TCP_FIN != 0) {
            buffers.remove(key)
            send(IpPacket.tcpReply(p, TCP_FIN or TCP_ACK, p.ack, p.seq + length + 1))
        }
    }

    private fun sendResponse(request: IpPacket, ack: Long, response: ByteArray) {
        val framed = ByteArray(2 + response.size)
        DnsMessage.put16(framed, 0, response.size)
        response.copyInto(framed, 2)
        var offset = 0
        while (offset < framed.size) {
            val end = minOf(offset + SEGMENT, framed.size)
            send(IpPacket.tcpReply(request, TCP_PSH or TCP_ACK, request.ack + offset, ack, framed.copyOfRange(offset, end)))
            offset = end
        }
    }

    private companion object {
        const val ISN = 1000L
        const val SEGMENT = 1200
        const val MAX_QUERY = 4096
    }
}
