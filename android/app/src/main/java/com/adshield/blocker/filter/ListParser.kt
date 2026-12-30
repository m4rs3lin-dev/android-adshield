package com.adshield.blocker.filter

/**
 * Понимает три формата: hosts («0.0.0.0 domain»), простой список доменов
 * и доменные правила AdBlock/AdGuard («||domain^», «@@||domain^»).
 * Правила, которые нельзя выразить на уровне DNS, пропускаются.
 */
object ListParser {
    data class Rule(val domain: String, val allow: Boolean)

    private val whitespace = Regex("\\s+")
    private val sinkAddresses = setOf("0.0.0.0", "127.0.0.1", "::", "::1")
    private val localNames = setOf(
        "localhost", "localhost.localdomain", "broadcasthost", "ip6-localhost", "ip6-loopback", "0.0.0.0",
    )

    fun parseLine(raw: String): List<Rule> {
        var line = raw.trim()
        if (line.isEmpty() || line[0] == '!' || line[0] == '#' || line[0] == '[') return emptyList()

        // Комментарий в конце строки отделён пробелом. «#» без пробела — косметический фильтр
        // («site.com##.banner»): такую строку нельзя превращать в блокировку сайта.
        val hash = line.indexOf('#')
        if (hash >= 0) {
            if (!line[hash - 1].isWhitespace()) return emptyList()
            line = line.substring(0, hash).trim()
        }

        val allow = line.startsWith("@@")
        if (allow) line = line.substring(2)
        if (line.startsWith("||")) {
            val caret = line.indexOf('^')
            if (caret < 0) return emptyList()
            val tail = line.substring(caret + 1)
            if (tail != "" && tail != "|" && tail != "\$important") return emptyList()
            return listOfNotNull(normalize(line.substring(2, caret))?.let { Rule(it, allow) })
        }
        if (allow) return emptyList()

        val parts = line.split(whitespace)
        return when {
            parts.size == 1 -> listOfNotNull(normalize(parts[0].removePrefix("*."))?.let { Rule(it, false) })
            parts[0] in sinkAddresses -> parts.drop(1).mapNotNull { h -> normalize(h)?.let { Rule(it, false) } }
            else -> emptyList() // обычное сопоставление имя → IP, это не блокировка
        }
    }

    /** Приводит домен к каноническому виду или возвращает null, если это не домен. */
    fun normalize(input: String): String? {
        val d = input.trim().trimEnd('.').lowercase()
        if (d.length !in 3..253 || '.' !in d || d.startsWith('.') || ".." in d || d in localNames) return null
        if (!d.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' || it == '_' }) return null
        if (d.substringAfterLast('.').all { it.isDigit() }) return null // IP-адрес
        return d
    }
}
