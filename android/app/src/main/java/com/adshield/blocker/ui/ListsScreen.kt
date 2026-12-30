package com.adshield.blocker.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.adshield.blocker.MainViewModel
import com.adshield.blocker.R
import com.adshield.blocker.data.BlockSource

@Composable
fun ListsScreen(vm: MainViewModel, message: (String) -> Unit) {
    val context = LocalContext.current
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val updating by vm.updating.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Button(
                onClick = { if (!vm.updateLists()) message(context.getString(R.string.update_no_network)) },
                enabled = !updating,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            ) { Text(stringResource(if (updating) R.string.updating else R.string.update_now)) }
            if (updating) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        items(prefs.sources, key = { it.id }) { source ->
            val status = prefs.listStatus[source.id]
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(source.name, style = MaterialTheme.typography.titleMedium)
                        val info = when {
                            source.id == BlockSource.BUILTIN -> stringResource(R.string.list_builtin)
                            status == null || status.updatedAt == 0L -> stringResource(R.string.list_never)
                            else -> stringResource(
                                R.string.list_stats,
                                status.count,
                                DateUtils.getRelativeTimeSpanString(status.updatedAt).toString(),
                            )
                        }
                        Text(info, style = MaterialTheme.typography.bodySmall)
                        if (source.custom) Text(source.url, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                        status?.error?.let {
                            Text(
                                stringResource(R.string.list_error, it),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (source.custom) {
                            TextButton(onClick = { vm.removeList(source.id) }) { Text(stringResource(R.string.delete)) }
                        }
                    }
                    Switch(
                        checked = source.id in prefs.enabledLists,
                        onCheckedChange = { vm.setListEnabled(source, it) },
                    )
                }
            }
        }
        item {
            Column(Modifier.padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.add_list), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    name, { name = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.list_name)) }, singleLine = true,
                )
                OutlinedTextField(
                    url, { url = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.list_url)) }, singleLine = true,
                )
                Button(onClick = {
                    val value = url.trim()
                    if (value.startsWith("https://") && value.length > 12 && value.none { it.isWhitespace() }) {
                        vm.addList(name.trim(), value)
                        name = ""
                        url = ""
                    } else {
                        message(context.getString(R.string.invalid_url))
                    }
                }) { Text(stringResource(R.string.add)) }
            }
        }
    }
}
