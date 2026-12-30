package com.adshield.blocker.data

import android.content.Context
import android.util.Log
import com.adshield.blocker.filter.DomainMatcher
import com.adshield.blocker.filter.ListParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class BlockSource(val id: String, val name: String, val url: String, val custom: Boolean = false) {
    companion object {
        const val BUILTIN = "builtin"

        val PRESETS = listOf(
            BlockSource(BUILTIN, "Базовый встроенный", ""),
            BlockSource("stevenblack", "StevenBlack hosts", "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"),
            BlockSource("adguard", "AdGuard DNS filter", "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt"),
            BlockSource("adaway", "AdAway", "https://adaway.org/hosts.txt"),
            BlockSource("hagezi", "HaGeZi Light", "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/adblock/light.txt"),
        )

        val DEFAULT_ENABLED = setOf(BUILTIN, "stevenblack", "adguard")
    }
}

data class UpdateResult(val succeeded: Int, val failed: Int)

class BlocklistRepository(private val context: Context, private val settings: SettingsStore) {
    private val dir = File(context.filesDir, "lists").apply { mkdirs() }
    private val updateMutex = Mutex()
    private val reloadMutex = Mutex()

    private val _matcher = MutableStateFlow(DomainMatcher())
    val matcher = _matcher.asStateFlow()

    private val _ready = MutableStateFlow(false)
    val ready = _ready.asStateFlow()

    private val _updating = MutableStateFlow(false)
    val updating = _updating.asStateFlow()

    private fun file(id: String) = File(dir, "$id.txt")

    /** Перечитывает включённые списки с диска и атомарно подменяет фильтр. */
    suspend fun reload() = reloadMutex.withLock {
        val prefs = settings.prefs.first()
        withContext(Dispatchers.IO) {
            val blocked = HashSet<String>(1 shl 19)
            val allowed = HashSet<String>()
            for (source in prefs.sources) {
                if (source.id !in prefs.enabledLists) continue
                try {
                    if (source.id == BlockSource.BUILTIN) {
                        context.assets.open("builtin.txt").bufferedReader().useLines { lines ->
                            lines.forEach { line -> ListParser.parseLine(line).forEach { blocked.add(it.domain) } }
                        }
                    } else if (file(source.id).exists()) {
                        file(source.id).bufferedReader().useLines { lines ->
                            lines.forEach { if (it.startsWith('@')) allowed.add(it.substring(1)) else blocked.add(it) }
                        }
                    }
                } catch (e: IOException) {
                    Log.e(TAG, "Не удалось прочитать список ${source.id}", e)
                }
            }
            _matcher.value = DomainMatcher(blocked, allowed)
        }
        _ready.value = true
    }

    /** Скачивает все включённые списки. Старая копия сохраняется, если загрузка не удалась. */
    suspend fun update(): UpdateResult = updateMutex.withLock {
        _updating.value = true
        var ok = 0
        var failed = 0
        try {
            val prefs = settings.prefs.first()
            for (source in prefs.sources) {
                if (source.url.isEmpty() || source.id !in prefs.enabledLists) continue
                try {
                    val count = download(source)
                    settings.setListStatus(source.id, ListStatus(count, System.currentTimeMillis()))
                    ok++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Ошибка загрузки ${source.url}", e)
                    val old = prefs.listStatus[source.id] ?: ListStatus()
                    settings.setListStatus(source.id, old.copy(error = describe(e)))
                    failed++
                }
            }
            reload()
        } finally {
            _updating.value = false
        }
        UpdateResult(ok, failed)
    }

    fun delete(id: String) {
        file(id).delete()
    }

    private suspend fun download(source: BlockSource): Int = withContext(Dispatchers.IO) {
        val tmp = File(dir, "${source.id}.tmp")
        val connection = URL(source.url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "AdShield/1.0")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw IOException("HTTP $code")
            var count = 0
            var chars = 0L
            connection.inputStream.bufferedReader().use { reader ->
                tmp.bufferedWriter().use { out ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        ensureActive()
                        chars += line.length
                        if (chars > MAX_CHARS) throw IOException("Список слишком большой")
                        for (rule in ListParser.parseLine(line)) {
                            if (rule.allow) out.write("@")
                            out.write(rule.domain)
                            out.write("\n")
                            count++
                        }
                    }
                }
            }
            if (count == 0) throw IOException("В файле не найдено ни одного домена")
            if (!tmp.renameTo(file(source.id))) throw IOException("Не удалось сохранить файл")
            count
        } finally {
            connection.disconnect()
            tmp.delete()
        }
    }

    private fun describe(e: Exception): String = when (e) {
        is java.net.UnknownHostException -> "нет сети или сервер не найден"
        is java.net.SocketTimeoutException -> "превышено время ожидания"
        else -> e.message ?: e.javaClass.simpleName
    }

    private companion object {
        const val TAG = "Blocklists"
        const val MAX_CHARS = 30_000_000L
    }
}
