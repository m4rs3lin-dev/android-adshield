package com.adshield.blocker

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.adshield.blocker.ui.AdShieldTheme
import com.adshield.blocker.ui.HomeScreen
import com.adshield.blocker.ui.ListsScreen
import com.adshield.blocker.ui.SettingsScreen
import com.adshield.blocker.ui.WhitelistScreen
import com.adshield.blocker.vpn.AdBlockVpnService
import com.adshield.blocker.vpn.VpnState
import com.adshield.blocker.vpn.VpnStatus
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { AdShieldTheme { Root() } }
    }
}

private enum class Tab(val title: Int, val icon: Int) {
    HOME(R.string.tab_home, R.drawable.ic_home),
    LISTS(R.string.tab_lists, R.drawable.ic_list),
    WHITELIST(R.string.tab_whitelist, R.drawable.ic_check),
    SETTINGS(R.string.tab_settings, R.drawable.ic_settings),
}

@Composable
private fun Root(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val app = context.applicationContext as App
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var otherVpnDialog by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val status by vm.status.collectAsStateWithLifecycle()

    fun message(text: String) {
        scope.launch { snackbar.showSnackbar(text) }
    }

    val vpnPermission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) AdBlockVpnService.start(context)
        else VpnState.status.value = VpnStatus.Error(context.getString(R.string.error_vpn_denied))
    }

    fun requestVpn() {
        try {
            val intent = VpnService.prepare(context)
            if (intent == null) AdBlockVpnService.start(context) else vpnPermission.launch(intent)
        } catch (e: Exception) {
            VpnState.status.value = VpnStatus.Error(context.getString(R.string.error_vpn_start, e.message))
        }
    }

    fun checkOtherVpn() {
        if (app.network.isOtherVpnActive()) otherVpnDialog = true else requestVpn()
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) message(context.getString(R.string.notifications_denied))
        checkOtherVpn() // VPN работает и без уведомлений
    }

    fun toggle() {
        if (status == VpnStatus.Running || status == VpnStatus.Starting) {
            AdBlockVpnService.stop(context)
        } else if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            checkOtherVpn()
        }
    }

    LaunchedEffect(status) {
        (status as? VpnStatus.Error)?.let { snackbar.showSnackbar(it.message) }
    }

    if (otherVpnDialog) {
        AlertDialog(
            onDismissRequest = { otherVpnDialog = false },
            title = { Text(stringResource(R.string.other_vpn_title)) },
            text = { Text(stringResource(R.string.other_vpn_text)) },
            confirmButton = {
                TextButton(onClick = { otherVpnDialog = false; requestVpn() }) {
                    Text(stringResource(R.string.continue_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { otherVpnDialog = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = tab == item.ordinal,
                        onClick = { tab = item.ordinal },
                        icon = { Icon(painterResource(item.icon), contentDescription = null) },
                        label = { Text(stringResource(item.title), maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (Tab.entries[tab]) {
                Tab.HOME -> HomeScreen(vm, ::toggle)
                Tab.LISTS -> ListsScreen(vm, ::message)
                Tab.WHITELIST -> WhitelistScreen(vm, ::message)
                Tab.SETTINGS -> SettingsScreen(vm, ::message)
            }
        }
    }
}
