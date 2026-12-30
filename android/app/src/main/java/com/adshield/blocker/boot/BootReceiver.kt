package com.adshield.blocker.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.adshield.blocker.App
import com.adshield.blocker.vpn.AdBlockVpnService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as App
        val pending = goAsync()
        app.scope.launch {
            try {
                val prefs = app.settings.prefs.first()
                val wanted = if (action == Intent.ACTION_BOOT_COMPLETED) prefs.startOnBoot else prefs.wasRunning
                if (wanted && VpnService.prepare(context) == null) AdBlockVpnService.start(context)
            } finally {
                pending.finish()
            }
        }
    }
}
