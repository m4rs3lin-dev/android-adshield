package com.adshield.blocker.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate

data class Counters(val day: Long = today(), val blocked: Long = 0, val queries: Long = 0)

fun today(): Long = LocalDate.now().toEpochDay()

/** Счётчики за текущий день и последние заблокированные домены (только в памяти). */
object Stats {
    private val _counters = MutableStateFlow(Counters())
    val counters = _counters.asStateFlow()

    private val _recent = MutableStateFlow<List<String>>(emptyList())
    val recentBlocked = _recent.asStateFlow()

    fun record(domain: String, blocked: Boolean) {
        _counters.update {
            val c = if (it.day == today()) it else Counters()
            c.copy(queries = c.queries + 1, blocked = c.blocked + if (blocked) 1 else 0)
        }
        if (blocked) _recent.update { list -> (listOf(domain) + list.filter { it != domain }).take(30) }
    }

    fun restore(day: Long, blocked: Long, queries: Long) {
        _counters.update {
            if (day != today()) it
            else Counters(day, it.blocked + blocked, it.queries + queries)
        }
    }

    /** Обнуляет значения при смене даты, даже если запросов ещё не было. */
    fun rollOver() = _counters.update { if (it.day == today()) it else Counters() }

    fun reset() {
        _counters.value = Counters()
        _recent.value = emptyList()
    }
}
