package com.adshield.blocker.vpn

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.adshield.blocker.App
import com.adshield.blocker.MainActivity
import com.adshield.blocker.R
import com.adshield.blocker.data.Prefs
import com.adshield.blocker.data.Stats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * DNS-фильтр на базе VpnService. В TUN направляется только адрес виртуального DNS-сервера,
 * поэтому TCP и весь прочий трафик идут напрямую и не изменяются.
 */
class AdBlockVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var proxy: TunProxy? = null

    @Volatile
    private var prefs = Prefs()

    private val app get() = application as App

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            app.scope.launch { app.settings.setWasRunning(false) }
            shutdown(VpnStatus.Stopped)
            return START_NOT_STICKY
        }
        // Пустой intent (перезапуск системой) и «постоянная VPN» тоже означают «запустить».
        try {
            showForeground()
        } catch (e: Exception) {
            Log.e(TAG, "startForeground", e)
            shutdown(VpnStatus.Error(getString(R.string.error_vpn_start, e.message)))
            return START_NOT_STICKY
        }
        if (job == null) start()
        return START_STICKY
    }

    private fun start() {
        VpnState.status.value = VpnStatus.Starting
        job = scope.launch {
            launch { app.settings.prefs.collect { prefs = it } }
            launch {
                var last = -1L
                while (true) {
                    Stats.rollOver()
                    val blocked = Stats.counters.value.blocked
                    if (blocked != last) {
                        last = blocked
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
                    }
                    delay(3000)
                }
            }
            app.blocklists.ready.first { it }
            prefs = app.settings.prefs.first()
            // Изменение списка исключённых приложений требует пересоздать интерфейс.
            app.settings.prefs.map { it.excludedApps }.distinctUntilChanged().collectLatest { excluded ->
                if (proxy != null) delay(1000)
                connect(excluded)
            }
        }
    }

    private fun connect(excluded: Set<String>) {
        try {
            val tun = establish(excluded)
                ?: return shutdown(VpnStatus.Error(getString(R.string.error_vpn_establish)))
            proxy?.stop()
            proxy = TunProxy(
                tun = tun,
                isBlocked = { app.blocklists.matcher.value.isBlocked(it, prefs.allowedDomains) },
                useNxdomain = { prefs.nxdomain },
                upstream = UpstreamResolver(this, { prefs }, { app.network.info.value.dnsServers }),
                onQuery = Stats::record,
                onFailure = { failed, e ->
                    scope.launch {
                        // Ошибка старого, уже заменённого интерфейса не должна выключать новый.
                        if (proxy === failed) shutdown(VpnStatus.Error(getString(R.string.error_vpn_start, e.message)))
                    }
                },
            )
            VpnState.status.value = VpnStatus.Running
            app.scope.launch { app.settings.setWasRunning(true) }
        } catch (e: Exception) {
            Log.e(TAG, "establish", e)
            shutdown(VpnStatus.Error(getString(R.string.error_vpn_start, e.message)))
        }
    }

    private fun establish(excluded: Set<String>): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .setMtu(1500)
            .addAddress("10.111.222.1", 32)
            .addDnsServer(DNS4)
            .addRoute(DNS4, 32)
            .allowFamily(OsConstants.AF_INET)
            .allowFamily(OsConstants.AF_INET6)
            .setConfigureIntent(openAppIntent())
        // На части прошивок IPv6 отключён — тогда работаем только по IPv4.
        try {
            builder.addAddress("fd00:ad5:1e1d::1", 128)
            builder.addDnsServer(DNS6)
            builder.addRoute(DNS6, 128)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "IPv6 недоступен", e)
        }
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)

        // Само приложение — мимо VPN, чтобы исключить петли.
        for (pkg in excluded + packageName) {
            try {
                builder.addDisallowedApplication(pkg)
            } catch (_: PackageManager.NameNotFoundException) {
                // приложение уже удалено
            }
        }
        return builder.establish()
    }

    private fun shutdown(status: VpnStatus) {
        job?.cancel()
        job = null
        proxy?.stop()
        proxy = null
        VpnState.status.value = status
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onRevoke() {
        app.scope.launch { app.settings.setWasRunning(false) }
        shutdown(VpnStatus.Error(getString(R.string.error_vpn_revoked)))
    }

    override fun onDestroy() {
        proxy?.stop()
        proxy = null
        scope.cancel()
        if (VpnState.status.value !is VpnStatus.Error) VpnState.status.value = VpnStatus.Stopped
        super.onDestroy()
    }

    private fun showForeground() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW),
        )
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun notification() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_shield)
        .setContentTitle(getString(R.string.notification_title))
        .setContentText(getString(R.string.notification_text, Stats.counters.value.blocked))
        .setContentIntent(openAppIntent())
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .addAction(
            0,
            getString(R.string.notification_stop),
            PendingIntent.getService(
                this, 1, Intent(this, AdBlockVpnService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .build()

    companion object {
        const val DNS4 = "10.111.222.2"
        const val DNS6 = "fd00:ad5:1e1d::2"
        private const val ACTION_STOP = "com.adshield.blocker.STOP"
        private const val CHANNEL = "status"
        private const val NOTIFICATION_ID = 1
        private const val TAG = "AdBlockVpn"

        /** Вызывать только после того, как VpnService.prepare() вернул null. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, AdBlockVpnService::class.java))
            } catch (e: Exception) {
                Log.e(TAG, "Не удалось запустить сервис", e)
                VpnState.status.value = VpnStatus.Error(context.getString(R.string.error_vpn_start, e.message))
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, AdBlockVpnService::class.java).setAction(ACTION_STOP))
        }
    }
}
