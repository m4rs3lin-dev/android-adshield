package com.adshield.blocker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adshield.blocker.MainViewModel
import com.adshield.blocker.R
import com.adshield.blocker.filter.ListParser

@Composable
fun WhitelistScreen(vm: MainViewModel, message: (String) -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = page) {
            Tab(page == 0, onClick = { page = 0 }, text = { Text(stringResource(R.string.apps)) })
            Tab(page == 1, onClick = { page = 1 }, text = { Text(stringResource(R.string.domains)) })
        }
        if (page == 0) Apps(vm) else Domains(vm, message)
    }
}

@Composable
private fun Apps(vm: MainViewModel) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val apps by vm.apps.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var showSystem by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadApps() }

    val all = apps
    if (all == null) {
        Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) { CircularProgressIndicator() }
        return
    }
    val visible = all.filter {
        (showSystem || !it.system || it.packageName in prefs.excludedApps) &&
            (it.label.contains(query, true) || it.packageName.contains(query, true))
    }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text(
                stringResource(R.string.apps_hint),
                Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.search)) }, singleLine = true,
            )
            CheckRow(stringResource(R.string.show_system), null, showSystem) { showSystem = it }
        }
        items(visible, key = { it.packageName }) { entry ->
            CheckRow(entry.label, entry.packageName, entry.packageName in prefs.excludedApps) { checked ->
                vm.edit { setAppExcluded(entry.packageName, checked) }
            }
        }
    }
}

@Composable
private fun CheckRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, onValueChange = onChange).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
        Checkbox(checked, onCheckedChange = null)
    }
}

@Composable
private fun Domains(vm: MainViewModel, message: (String) -> Unit) {
    val context = LocalContext.current
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text(
                stringResource(R.string.domains_hint),
                Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                input, { input = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.domain_example)) }, singleLine = true,
            )
            Button(
                modifier = Modifier.padding(vertical = 8.dp),
                onClick = {
                    // Принимаем и вставленную целиком ссылку.
                    val host = input.trim().substringAfter("://").substringBefore('/').removePrefix("*.")
                    val domain = ListParser.normalize(host)
                    if (domain == null) {
                        message(context.getString(R.string.invalid_domain))
                    } else {
                        vm.edit { setDomainAllowed(domain, true) }
                        input = ""
                    }
                },
            ) { Text(stringResource(R.string.add)) }
            if (prefs.allowedDomains.isEmpty()) Text(stringResource(R.string.no_domains))
        }
        items(prefs.allowedDomains.sorted(), key = { it }) { domain ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(domain, Modifier.weight(1f))
                TextButton(onClick = { vm.edit { setDomainAllowed(domain, false) } }) {
                    Text(stringResource(R.string.delete))
                }
            }
        }
    }
}
