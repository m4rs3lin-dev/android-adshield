package com.adshield.blocker

import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.adshield.blocker.data.BlockSource
import com.adshield.blocker.data.Prefs
import com.adshield.blocker.data.SettingsStore
import com.adshield.blocker.data.Stats
import com.adshield.blocker.vpn.VpnState
import com.adshield.blocker.work.UpdateWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AppEntry(val packageName: String, val label: String, val system: Boolean)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as App

    val prefs = app.settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, Prefs())
    val status = VpnState.status.asStateFlow()
    val counters = Stats.counters
    val recent = Stats.recentBlocked
    val network = app.network.info
    val matcher = app.blocklists.matcher
    val updating = app.blocklists.updating

    private val _apps = MutableStateFlow<List<AppEntry>?>(null)
    val apps = _apps.asStateFlow()

    fun loadApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val pm = app.packageManager
            val launchable = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0,
            ).map { it.activityInfo.packageName }.toSet()
            _apps.value = pm.getInstalledApplications(0)
                .filter { it.packageName != app.packageName }
                .map {
                    val system = it.flags and ApplicationInfo.FLAG_SYSTEM != 0 && it.packageName !in launchable
                    AppEntry(it.packageName, pm.getApplicationLabel(it).toString(), system)
                }
                .sortedBy { it.label.lowercase() }
        }
    }

    fun edit(block: suspend SettingsStore.() -> Unit) {
        viewModelScope.launch { app.settings.block() }
    }

    /** false — нет сети. */
    fun updateLists(): Boolean {
        if (!network.value.connected) return false
        UpdateWorker.runNow(app)
        return true
    }

    fun setListEnabled(source: BlockSource, enabled: Boolean) {
        viewModelScope.launch {
            app.settings.setListEnabled(source.id, enabled)
            val neverLoaded = prefs.value.listStatus[source.id]?.updatedAt.let { it == null || it == 0L }
            if (enabled && source.url.isNotEmpty() && neverLoaded) updateLists()
        }
    }

    fun addList(name: String, url: String) {
        viewModelScope.launch {
            val id = "custom" + System.currentTimeMillis()
            app.settings.addCustomList(BlockSource(id, name.ifBlank { url.substringAfterLast('/') }, url, true))
            updateLists()
        }
    }

    fun removeList(id: String) {
        viewModelScope.launch {
            app.settings.removeCustomList(id)
            app.blocklists.delete(id)
        }
    }

    fun resetStats() = Stats.reset()
}
