package com.adshield.blocker.ui

import android.content.Intent
import android.net.InetAddresses
import android.os.Build
import android.provider.Settings
import android.util.Patterns
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adshield.blocker.MainViewModel
import com.adshield.blocker.R
import com.adshield.blocker.data.DnsMode

private fun isIpAddress(value: String): Boolean = if (Build.VERSION.SDK_INT >= 29) {
    InetAddresses.isNumericAddress(value)
} else {
    @Suppress("DEPRECATION")
    Patterns.IP_ADDRESS.matcher(value).matches()
}

@Composable
fun SettingsScreen(vm: MainViewModel, message: (String) -> Unit) {
    val context = LocalContext.current
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    var customDns by remember(prefs.customDns) { mutableStateOf(prefs.customDns) }

    fun open(action: String) {
        runCatching { context.startActivity(Intent(action)) }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        SwitchRow(R.string.start_on_boot, R.string.start_on_boot_hint, prefs.startOnBoot) {
            vm.edit { setStartOnBoot(it) }
        }
        SwitchRow(R.string.auto_update, null, prefs.autoUpdate) { vm.edit { setAutoUpdate(it) } }
        SwitchRow(R.string.nxdomain, R.string.nxdomain_hint, prefs.nxdomain) { vm.edit { setNxdomain(it) } }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.dns_server), style = MaterialTheme.typography.titleSmall)
        listOf(
            DnsMode.SYSTEM to R.string.dns_system,
            DnsMode.CLOUDFLARE to R.string.dns_cloudflare,
            DnsMode.GOOGLE to R.string.dns_google,
            DnsMode.QUAD9 to R.string.dns_quad9,
            DnsMode.CUSTOM to R.string.dns_custom,
        ).forEach { (mode, label) ->
            Row(
                Modifier.fillMaxWidth()
                    .selectable(prefs.dnsMode == mode, onClick = { vm.edit { setDnsMode(mode) } })
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(prefs.dnsMode == mode, onClick = null)
                Text(stringResource(label), Modifier.padding(start = 12.dp))
            }
        }
        if (prefs.dnsMode == DnsMode.CUSTOM) {
            OutlinedTextField(
                customDns, { customDns = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.dns_custom_hint)) }, singleLine = true,
            )
            Button(onClick = {
                val value = customDns.trim()
                if (isIpAddress(value)) vm.edit { setCustomDns(value) }
                else message(context.getString(R.string.invalid_ip))
            }) { Text(stringResource(R.string.save)) }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        OutlinedButton(onClick = { open(Settings.ACTION_VPN_SETTINGS) }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.open_vpn_settings))
        }
        OutlinedButton(onClick = { open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.open_battery_settings))
        }
        OutlinedButton(onClick = { vm.resetStats() }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.reset_stats))
        }
        Text(
            stringResource(R.string.limitations),
            Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun SwitchRow(title: Int, hint: Int?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, onValueChange = onChange).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(stringResource(title))
            if (hint != null) Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked, onCheckedChange = null)
    }
}
