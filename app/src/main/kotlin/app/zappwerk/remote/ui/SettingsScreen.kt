package app.zappwerk.remote.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.zappwerk.remote.BuildConfig
import app.zappwerk.remote.R
import app.zappwerk.remote.Settings
import app.zappwerk.remote.ThemeMode
import app.zappwerk.remote.UpdateState

private const val LICENCES = """Apache License 2.0
https://www.apache.org/licenses/LICENSE-2.0

• AndroidX, Jetpack Compose, Material Icons – The Android Open Source Project
• Kotlin, kotlinx.coroutines, kotlinx.serialization – JetBrains
• OkHttp, Okio – Square, Inc.
• Connect SDK (webOS registration manifest) – LG Electronics"""

@Composable
fun SettingsScreen(
    settings: Settings,
    change: ((Settings) -> Settings) -> Unit,
    update: UpdateState,
    updatesAllowed: Boolean,
    updates: UpdateActions,
    onBack: () -> Unit,
) {
    var dialog by rememberSaveable { mutableStateOf<Int?>(null) }
    Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back_nav)) }
                Text(
                    stringResource(R.string.settings), Modifier.padding(start = 4.dp).semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                )
            }
            Toggle(R.string.set_haptics, settings.haptics) { on -> change { it.copy(haptics = on) } }
            Toggle(R.string.set_volume, settings.volumeKeys) { on -> change { it.copy(volumeKeys = on) } }
            Toggle(R.string.set_screen, settings.keepScreenOn) { on -> change { it.copy(keepScreenOn = on) } }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.set_theme), style = MaterialTheme.typography.bodyLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val labels = listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark)
                    ThemeMode.entries.forEachIndexed { i, mode ->
                        SegmentedButton(
                            settings.theme == mode, { change { it.copy(theme = mode) } },
                            SegmentedButtonDefaults.itemShape(i, labels.size),
                        ) { Text(stringResource(labels[i])) }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Toggle(R.string.set_updates, settings.autoUpdate) { on -> change { it.copy(autoUpdate = on) } }
            UpdateStatus(update, settings.autoUpdate && !updatesAllowed, updates)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Link(R.string.privacy) { dialog = R.string.privacy }
            Link(R.string.licences) { dialog = R.string.licences }
            Column(Modifier.padding(20.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val muted = MaterialTheme.colorScheme.onSurfaceVariant
                Text(stringResource(R.string.trademarks), style = MaterialTheme.typography.bodySmall, color = muted)
                Text(stringResource(R.string.version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall, color = muted)
            }
        }
    }
    dialog?.let { title ->
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(title)) },
            text = {
                Text(
                    if (title == R.string.privacy) stringResource(R.string.privacy_body) else LICENCES,
                    Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton({ dialog = null }) { Text(stringResource(R.string.close), color = MaterialTheme.colorScheme.onSurface) }
            },
        )
    }
}

@Composable
private fun Toggle(@StringRes label: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f).padding(end = 16.dp), style = MaterialTheme.typography.bodyLarge)
        Switch(on, null)
    }
}

@Composable
private fun Link(@StringRes label: Int, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 20.dp), Alignment.CenterStart) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
    }
}
