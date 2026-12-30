package app.zappwerk.remote.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.zappwerk.core.Brand
import app.zappwerk.core.TvDevice
import app.zappwerk.remote.R
import app.zappwerk.remote.Search
import kotlinx.coroutines.launch

@StringRes
fun Brand.label(): Int = when (this) {
    Brand.SAMSUNG -> R.string.brand_samsung
    Brand.LG -> R.string.brand_lg
    Brand.ANDROID_TV -> R.string.brand_android_tv
    Brand.ROKU -> R.string.brand_roku
    Brand.FIRE_TV -> R.string.brand_fire_tv
    Brand.DEMO -> R.string.brand_demo
}

@Composable
fun TvDevice.displayName(): String = if (name == brand.name) stringResource(brand.label()) else name

@Composable
fun DevicesScreen(
    devices: List<TvDevice>,
    search: Search,
    onOpen: (TvDevice) -> Unit,
    onAdd: (TvDevice) -> Unit,
    onSearch: () -> Unit,
    onDemo: () -> Unit,
    onRename: (TvDevice, String) -> Unit,
    onRemove: (TvDevice) -> Unit,
    identify: suspend (String) -> TvDevice?,
    onSettings: () -> Unit,
) {
    var addByIp by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<TvDevice?>(null) }

    Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            contentPadding = PaddingValues(20.dp, 12.dp, 20.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.devices_title),
                        Modifier.weight(1f).semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
                    )
                    IconButton(onSettings) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings)) }
                }
                Spacer(Modifier.height(8.dp))
            }

            if (devices.isEmpty()) {
                item {
                    Text(stringResource(R.string.devices_empty_title), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.devices_empty_body),
                        style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                }
            }
            items(devices, key = { "saved-${it.id}" }) { d ->
                DeviceRow(d, onClick = { onOpen(d) }) {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text(stringResource(R.string.rename)) }, { menu = false; renaming = d })
                            DropdownMenuItem({ Text(stringResource(R.string.remove)) }, { menu = false; onRemove(d) })
                        }
                    }
                }
            }

            if (search.running || search.found.isNotEmpty() || search.finished) {
                item {
                    Spacer(Modifier.height(10.dp))
                    if (search.running) {
                        Text(stringResource(R.string.searching), style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else if (search.found.isNotEmpty()) {
                        Text(stringResource(R.string.found), style = MaterialTheme.typography.titleMedium)
                    } else if (devices.none { it.brand != Brand.DEMO }) {
                        Text(stringResource(R.string.found_none), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            items(search.found, key = { "found-${it.id}" }) { d ->
                DeviceRow(d, onClick = { onAdd(d) }) {
                    Icon(Icons.Rounded.Add, stringResource(R.string.add), Modifier.padding(12.dp))
                }
            }

            item {
                Spacer(Modifier.height(10.dp))
                Button(onSearch, Modifier.fillMaxWidth().height(54.dp), enabled = !search.running) {
                    Icon(Icons.Rounded.Search, null)
                    Text(stringResource(R.string.search), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(4.dp))
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    PlainAction(R.string.add_ip) { addByIp = true }
                    if (devices.none { it.brand == Brand.DEMO }) PlainAction(R.string.demo, onDemo)
                }
            }
        }
    }

    if (addByIp) AddByIpDialog(identify, { addByIp = false }) { addByIp = false; onAdd(it) }
    renaming?.let { d ->
        TextDialog(R.string.rename, R.string.name, d.displayName(), R.string.save, { renaming = null }) {
            onRename(d, it)
            renaming = null
        }
    }
}

@Composable
private fun PlainAction(@StringRes label: Int, onClick: () -> Unit) = TextButton(onClick) {
    Text(stringResource(label), color = MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun DeviceRow(device: TvDevice, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    Surface(onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Tv, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(device.displayName(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = listOfNotNull(
                    stringResource(device.brand.label()).takeIf { device.name != device.brand.name },
                    device.host.takeIf { device.brand != Brand.DEMO },
                ).joinToString(" · ")
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            trailing()
        }
    }
}

@Composable
private fun AddByIpDialog(identify: suspend (String) -> TvDevice?, onDismiss: () -> Unit, onFound: (TvDevice) -> Unit) {
    var ip by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_ip)) },
        text = {
            Column {
                Text(stringResource(R.string.add_ip_hint))
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    ip, { ip = it.trim(); failed = false }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.ip_address)) }, placeholder = { Text("192.168.178.20") },
                    singleLine = true, isError = failed,
                    supportingText = if (failed) ({ Text(stringResource(R.string.ip_not_found)) }) else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            }
        },
        confirmButton = {
            Button(
                {
                    busy = true
                    scope.launch {
                        val device = identify(ip)
                        busy = false
                        if (device == null) failed = true else onFound(device)
                    }
                },
                enabled = !busy && isIpv4(ip),
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.add))
            }
        },
        dismissButton = { PlainAction(R.string.cancel, onDismiss) },
    )
}

internal fun isIpv4(text: String): Boolean =
    text.split('.').let { parts -> parts.size == 4 && parts.all { it.length in 1..3 && it.all(Char::isDigit) && it.toInt() <= 255 } }

@Composable
fun TextDialog(
    @StringRes title: Int, @StringRes label: Int, initial: String, @StringRes confirm: Int,
    onDismiss: () -> Unit, hint: String? = null, onConfirm: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column {
                if (hint != null) {
                    Text(hint)
                    Spacer(Modifier.height(12.dp))
                }
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) }, singleLine = true)
            }
        },
        confirmButton = { Button({ onConfirm(text) }, enabled = text.isNotBlank()) { Text(stringResource(confirm)) } },
        dismissButton = { PlainAction(R.string.cancel, onDismiss) },
    )
}
