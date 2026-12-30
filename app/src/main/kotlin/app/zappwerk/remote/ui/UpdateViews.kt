package app.zappwerk.remote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.zappwerk.remote.BuildConfig
import app.zappwerk.remote.R
import app.zappwerk.remote.UpdateState

class UpdateActions(
    val allow: () -> Unit = {},
    val later: () -> Unit = {},
    val install: () -> Unit = {},
    val check: () -> Unit = {},
)

/** Strip at the bottom of the screen: a new version, or the one-time question about automatic updates. */
@Composable
fun UpdateBar(state: UpdateState, ask: Boolean, actions: UpdateActions) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val text = when {
                state is UpdateState.Loading -> stringResource(R.string.update_loading, state.percent)
                state is UpdateState.Ready -> stringResource(R.string.update_ready, state.version)
                else -> stringResource(R.string.update_ask)
            }
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            when {
                state is UpdateState.Ready -> Button(actions.install) { Text(stringResource(R.string.update_install)) }
                state !is UpdateState.Loading && ask -> {
                    TextButton(actions.later) { Text(stringResource(R.string.update_later), color = MaterialTheme.colorScheme.onSecondaryContainer) }
                    Button(actions.allow) { Text(stringResource(R.string.update_allow)) }
                }
            }
        }
    }
}

/** Status and buttons below the switch in the settings. */
@Composable
fun UpdateStatus(state: UpdateState, needsPermission: Boolean, actions: UpdateActions) {
    Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val text = when (state) {
            UpdateState.Unknown -> stringResource(R.string.version, BuildConfig.VERSION_NAME)
            UpdateState.Checking -> stringResource(R.string.update_checking)
            UpdateState.Current -> stringResource(R.string.update_current, BuildConfig.VERSION_NAME)
            is UpdateState.Ready -> stringResource(R.string.update_ready, state.version)
            is UpdateState.Loading -> stringResource(R.string.update_loading, state.percent)
            is UpdateState.Failed -> stringResource(
                when (state.reason) {
                    UpdateState.Reason.CHECK -> R.string.update_error_check
                    UpdateState.Reason.DOWNLOAD -> R.string.update_error_download
                    UpdateState.Reason.INVALID -> R.string.update_error_invalid
                    UpdateState.Reason.STORAGE -> R.string.update_error_storage
                    UpdateState.Reason.INSTALL -> R.string.update_error_install
                },
            )
        }
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (needsPermission) {
            Text(stringResource(R.string.update_permission), style = MaterialTheme.typography.bodyMedium)
            Button(actions.allow) { Text(stringResource(R.string.update_allow)) }
        }
        when (state) {
            is UpdateState.Ready -> Button(actions.install) { Text(stringResource(R.string.update_install)) }
            UpdateState.Checking, is UpdateState.Loading -> {}
            else -> OutlinedButton(actions.check) { Text(stringResource(R.string.update_check), color = MaterialTheme.colorScheme.onSurface) }
        }
    }
}
