package com.adshield.blocker

import android.app.Application
import com.adshield.blocker.data.BlocklistRepository
import com.adshield.blocker.data.SettingsStore
import com.adshield.blocker.data.Stats
import com.adshield.blocker.vpn.NetworkMonitor
import com.adshield.blocker.work.UpdateWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var settings: SettingsStore
        private set
    lateinit var blocklists: BlocklistRepository
        private set
    lateinit var network: NetworkMonitor
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        blocklists = BlocklistRepository(this, settings)
        network = NetworkMonitor(this)

        scope.launch {
            val (day, blocked, queries) = settings.loadStats()
            Stats.restore(day, blocked, queries)
            // Сохраняем не чаще раза в 3 секунды.
            Stats.counters.collect { // StateFlow сам отбрасывает промежуточные значения
                settings.saveStats(it.day, it.blocked, it.queries)
                delay(3000)
            }
        }
        // Фильтр перестраивается при изменении набора списков.
        scope.launch {
            settings.prefs.map { it.enabledLists to it.customLists }.distinctUntilChanged()
                .collect { blocklists.reload() }
        }
        scope.launch {
            settings.prefs.map { it.autoUpdate }.distinctUntilChanged()
                .collect { UpdateWorker.schedule(this@App, it) }
        }
        // Первый запуск: списки ещё не скачаны.
        scope.launch {
            if (settings.prefs.first().listStatus.isEmpty()) UpdateWorker.runNow(this@App)
        }
    }
}
