package com.adshield.blocker.filter

/**
 * Поиск по хеш-таблицам с учётом поддоменов: для «a.ads.example.com» проверяются
 * «a.ads.example.com», «ads.example.com» и «example.com».
 *
 * Приоритет: пользовательские исключения → исключения из списков → блокировка.
 */
class DomainMatcher(
    private val blocked: Set<String> = emptySet(),
    private val listAllowed: Set<String> = emptySet(),
) {
    val size: Int get() = blocked.size

    fun isBlocked(host: String, userAllowed: Set<String>): Boolean {
        val name = host.trimEnd('.').lowercase()
        if (matches(userAllowed, name) || matches(listAllowed, name)) return false
        return matches(blocked, name)
    }

    private fun matches(set: Set<String>, host: String): Boolean {
        if (set.isEmpty()) return false
        var candidate = host
        while (true) {
            if (candidate in set) return true
            val dot = candidate.indexOf('.')
            if (dot < 0) return false
            candidate = candidate.substring(dot + 1)
            if ('.' !in candidate) return false // не проверяем голый TLD
        }
    }
}
