package com.adshield.blocker.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

enum class DnsMode { SYSTEM, CLOUDFLARE, GOOGLE, QUAD9, CUSTOM }

data class ListStatus(val count: Int = 0, val updatedAt: Long = 0, val error: String? = null)

data class Prefs(
    val startOnBoot: Boolean = false,
    val autoUpdate: Boolean = true,
    val nxdomain: Boolean = false,
    val dnsMode: DnsMode = DnsMode.SYSTEM,
    val customDns: String = "",
    val allowedDomains: Set<String> = emptySet(),
    val excludedApps: Set<String> = emptySet(),
    val enabledLists: Set<String> = BlockSource.DEFAULT_ENABLED,
    val customLists: List<BlockSource> = emptyList(),
    val listStatus: Map<String, ListStatus> = emptyMap(),
    val wasRunning: Boolean = false,
) {
    val sources: List<BlockSource> get() = BlockSource.PRESETS + customLists
}

class SettingsStore(private val context: Context) {
    private object Keys {
        val startOnBoot = booleanPreferencesKey("start_on_boot")
        val autoUpdate = booleanPreferencesKey("auto_update")
        val nxdomain = booleanPreferencesKey("nxdomain")
        val dnsMode = stringPreferencesKey("dns_mode")
        val customDns = stringPreferencesKey("custom_dns")
        val allowed = stringSetPreferencesKey("allowed_domains")
        val excluded = stringSetPreferencesKey("excluded_apps")
        val enabled = stringSetPreferencesKey("enabled_lists")
        val custom = stringSetPreferencesKey("custom_lists")
        val wasRunning = booleanPreferencesKey("was_running")
        val statsDay = longPreferencesKey("stats_day")
        val statsBlocked = longPreferencesKey("stats_blocked")
        val statsQueries = longPreferencesKey("stats_queries")
        fun status(id: String) = stringPreferencesKey("status_$id")
    }

    private val data = context.dataStore.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    val prefs: Flow<Prefs> = data.map { p ->
        val custom = p[Keys.custom].orEmpty().mapNotNull { line ->
            val parts = line.split('\t', limit = 3)
            if (parts.size == 3) BlockSource(parts[0], parts[2], parts[1], custom = true) else null
        }.sortedBy { it.id }
        val status = (BlockSource.PRESETS + custom).mapNotNull { source ->
            val parts = p[Keys.status(source.id)]?.split('|', limit = 3) ?: return@mapNotNull null
            source.id to ListStatus(
                count = parts.getOrNull(0)?.toIntOrNull() ?: 0,
                updatedAt = parts.getOrNull(1)?.toLongOrNull() ?: 0,
                error = parts.getOrNull(2)?.ifEmpty { null },
            )
        }.toMap()
        Prefs(
            startOnBoot = p[Keys.startOnBoot] ?: false,
            autoUpdate = p[Keys.autoUpdate] ?: true,
            nxdomain = p[Keys.nxdomain] ?: false,
            dnsMode = DnsMode.entries.find { it.name == p[Keys.dnsMode] } ?: DnsMode.SYSTEM,
            customDns = p[Keys.customDns] ?: "",
            allowedDomains = p[Keys.allowed].orEmpty(),
            excludedApps = p[Keys.excluded].orEmpty(),
            enabledLists = p[Keys.enabled] ?: BlockSource.DEFAULT_ENABLED,
            customLists = custom,
            listStatus = status,
            wasRunning = p[Keys.wasRunning] ?: false,
        )
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        try {
            context.dataStore.edit { block(it) }
        } catch (e: IOException) {
            android.util.Log.e("SettingsStore", "Не удалось сохранить настройки", e)
        }
    }

    suspend fun setStartOnBoot(v: Boolean) = edit { it[Keys.startOnBoot] = v }
    suspend fun setAutoUpdate(v: Boolean) = edit { it[Keys.autoUpdate] = v }
    suspend fun setNxdomain(v: Boolean) = edit { it[Keys.nxdomain] = v }
    suspend fun setDnsMode(v: DnsMode) = edit { it[Keys.dnsMode] = v.name }
    suspend fun setCustomDns(v: String) = edit { it[Keys.customDns] = v }
    suspend fun setWasRunning(v: Boolean) = edit { it[Keys.wasRunning] = v }

    suspend fun setDomainAllowed(domain: String, allowed: Boolean) = edit {
        val set = it[Keys.allowed].orEmpty()
        it[Keys.allowed] = if (allowed) set + domain else set - domain
    }

    suspend fun setAppExcluded(pkg: String, excluded: Boolean) = edit {
        val set = it[Keys.excluded].orEmpty()
        it[Keys.excluded] = if (excluded) set + pkg else set - pkg
    }

    suspend fun setListEnabled(id: String, enabled: Boolean) = edit {
        val set = it[Keys.enabled] ?: BlockSource.DEFAULT_ENABLED
        it[Keys.enabled] = if (enabled) set + id else set - id
    }

    suspend fun addCustomList(source: BlockSource) = edit {
        val name = source.name.replace('\t', ' ')
        it[Keys.custom] = it[Keys.custom].orEmpty() + "${source.id}\t${source.url}\t$name"
        it[Keys.enabled] = (it[Keys.enabled] ?: BlockSource.DEFAULT_ENABLED) + source.id
    }

    suspend fun removeCustomList(id: String) = edit {
        it[Keys.custom] = it[Keys.custom].orEmpty().filterNot { line -> line.startsWith("$id\t") }.toSet()
        it[Keys.enabled] = (it[Keys.enabled] ?: BlockSource.DEFAULT_ENABLED) - id
        it.remove(Keys.status(id))
    }

    suspend fun setListStatus(id: String, status: ListStatus) = edit {
        val error = status.error?.replace('\n', ' ').orEmpty()
        it[Keys.status(id)] = "${status.count}|${status.updatedAt}|$error"
    }

    suspend fun loadStats(): Triple<Long, Long, Long> {
        val p = data.first()
        return Triple(p[Keys.statsDay] ?: 0, p[Keys.statsBlocked] ?: 0, p[Keys.statsQueries] ?: 0)
    }

    suspend fun saveStats(day: Long, blocked: Long, queries: Long) = edit {
        it[Keys.statsDay] = day
        it[Keys.statsBlocked] = blocked
        it[Keys.statsQueries] = queries
    }
}
