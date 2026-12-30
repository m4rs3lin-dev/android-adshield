package com.adshield.blocker.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adshield.blocker.MainViewModel
import com.adshield.blocker.R
import com.adshield.blocker.data.BlockSource
import com.adshield.blocker.data.today
import com.adshield.blocker.vpn.VpnStatus

@Composable
fun HomeScreen(vm: MainViewModel, onToggle: () -> Unit) {
    val context = LocalContext.current
    val status by vm.status.collectAsStateWithLifecycle()
    val counters by vm.counters.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val network by vm.network.collectAsStateWithLifecycle()
    val matcher by vm.matcher.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val on = status == VpnStatus.Running
    val current = counters.day == today()
    val listsMissing = prefs.listStatus.none { (id, s) -> id != BlockSource.BUILTIN && s.updatedAt > 0 }

    LazyColumn(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        item {
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onToggle,
                    shape = CircleShape,
                    modifier = Modifier.size(200.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (status == VpnStatus.Starting) {
                            CircularProgressIndicator()
                        } else {
                            Icon(painterResource(R.drawable.ic_shield), null, Modifier.size(64.dp))
                        }
                        Text(stringResource(if (on) R.string.turn_off else R.string.turn_on), fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(
                        when (status) {
                            VpnStatus.Running -> R.string.status_on
                            VpnStatus.Starting -> R.string.status_starting
                            else -> R.string.status_off
                        },
                    ),
                    style = MaterialTheme.typography.titleMedium,
                )
                (status as? VpnStatus.Error)?.let {
                    Text(it.message, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(20.dp))
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${if (current) counters.blocked else 0}", fontSize = 48.sp, fontWeight = FontWeight.Bold)
                        Text(stringResource(R.string.blocked_today))
                        Text(
                            stringResource(R.string.queries_today, if (current) counters.queries else 0L),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Text(stringResource(R.string.domains_loaded, matcher.size), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (!network.connected) Warning(stringResource(R.string.warn_no_network))
                network.privateDns?.let { host ->
                    Warning(stringResource(R.string.warn_private_dns, host))
                    TextButton(onClick = {
                        runCatching { context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
                    }) { Text(stringResource(R.string.open_network_settings)) }
                }
                if (listsMissing) Warning(stringResource(R.string.warn_no_lists))
                if (recent.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        stringResource(R.string.recent_blocked),
                        Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
        items(recent, key = { it }) { domain ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(domain, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                if (domain in prefs.allowedDomains) {
                    Text("✓", Modifier.padding(horizontal = 24.dp, vertical = 12.dp))
                } else {
                    TextButton(onClick = { vm.edit { setDomainAllowed(domain, true) } }) {
                        Text(stringResource(R.string.allow))
                    }
                }
            }
        }
    }
}

@Composable
private fun Warning(text: String) {
    Card(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Text(text, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
    }
}
