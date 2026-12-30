package com.adshield.blocker.net

/** Минимальный разбор и формирование DNS-сообщений (RFC 1035). */
object DnsMessage {
    const val TYPE_A = 1
    const val TYPE_AAAA = 28
    const val RCODE_OK = 0
    const val RCODE_SERVFAIL = 2
    const val RCODE_NXDOMAIN = 3

    /** [end] — смещение сразу после первого вопроса. */
    data class Question(val name: String, val type: Int, val end: Int)

    fun parseQuestion(msg: ByteArray): Question? {
        if (msg.size < 17) return null
        if (msg[2].toInt() and 0x80 != 0) return null // это ответ, а не запрос
        if (u16(msg, 4) != 1) return null
        var pos = 12
        val name = StringBuilder()
        while (true) {
            if (pos >= msg.size) return null
            val len = msg[pos].toInt() and 0xFF
            if (len == 0) break
            if (len > 63 || pos + 1 + len > msg.size) return null // сжатие в вопросе не используется
            if (name.isNotEmpty()) name.append('.')
            for (i in 1..len) name.append((msg[pos + i].toInt() and 0xFF).toChar().lowercaseChar())
            pos += len + 1
            if (name.length > 253) return null
        }
        pos++
        if (pos + 4 > msg.size) return null
        return Question(name.toString(), u16(msg, pos), pos + 4)
    }

    /**
     * Ответ «заблокировано». NXDOMAIN — имя не существует; иначе A → 0.0.0.0, AAAA → ::,
     * остальные типы (например HTTPS/SVCB) получают пустой успешный ответ.
     */
    fun blockedResponse(query: ByteArray, q: Question, nxdomain: Boolean): ByteArray {
        if (nxdomain) return emptyResponse(query, q, RCODE_NXDOMAIN)
        val rdLength = when (q.type) {
            TYPE_A -> 4
            TYPE_AAAA -> 16
            else -> return emptyResponse(query, q, RCODE_OK)
        }
        val base = emptyResponse(query, q, RCODE_OK)
        val out = base.copyOf(base.size + 12 + rdLength) // RDATA уже заполнена нулями
        put16(out, 6, 1) // ANCOUNT
        var p = base.size
        put16(out, p, 0xC00C); p += 2 // указатель на имя в вопросе
        put16(out, p, q.type); p += 2
        put16(out, p, 1); p += 2 // IN
        put16(out, p, 0); p += 2
        put16(out, p, 10); p += 2 // маленький TTL: «Разрешить» действует почти сразу
        put16(out, p, rdLength)
        return out
    }

    /** Заголовок + вопрос без записей ответа. */
    fun emptyResponse(query: ByteArray, q: Question, rcode: Int): ByteArray {
        val out = query.copyOf(q.end)
        out[2] = (0x80 or (query[2].toInt() and 0x79)).toByte() // QR=1, сохраняем opcode и RD
        out[3] = (0x80 or rcode).toByte() // RA=1
        put16(out, 6, 0); put16(out, 8, 0); put16(out, 10, 0)
        return out
    }

    fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    fun put16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v ushr 8).toByte()
        b[off + 1] = v.toByte()
    }
}
