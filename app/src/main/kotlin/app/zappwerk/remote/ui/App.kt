package app.zappwerk.remote.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.zappwerk.core.Key
import app.zappwerk.core.TvApp
import app.zappwerk.remote.MainViewModel
import app.zappwerk.remote.UpdateState

/** What the remote screen can ask for. */
class RemoteActions(
    val press: (Key) -> Unit,
    val type: (String) -> Unit = {},
    val launch: (TvApp) -> Unit = {},
    val submitCode: (String) -> Unit = {},
    val retry: () -> Unit = {},
    val pairAgain: () -> Unit = {},
    val toggleTouchpad: () -> Unit = {},
    val close: () -> Unit = {},
)

@Composable
fun ZappwerkUi(model: MainViewModel, updatesAllowed: Boolean, updates: UpdateActions) {
    val update by model.updater.state.collectAsStateWithLifecycle()
    val saved by model.saved.collectAsStateWithLifecycle()
    val current by model.current.collectAsStateWithLifecycle()
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val view = LocalView.current
    val keepOn = saved.settings.keepScreenOn && current != null
    DisposableEffect(keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }

    ZappwerkTheme(saved.settings.theme) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            // Ask once, and only after the app has proved useful. Older Android versions always confirm each update anyway.
            val ask = Build.VERSION.SDK_INT >= 31 && saved.settings.autoUpdate && !saved.settings.updateAsked &&
                !updatesAllowed && saved.devices.isNotEmpty()
            val bar = !showSettings && (ask || update is UpdateState.Ready || update is UpdateState.Loading)
            Column {
                Box(Modifier.weight(1f).then(if (bar) Modifier.consumeWindowInsets(WindowInsets.navigationBars) else Modifier)) {
                    val device = current
                    when {
                        showSettings -> {
                            BackHandler { showSettings = false }
                            SettingsScreen(saved.settings, model::settings, update, updatesAllowed, updates) { showSettings = false }
                        }
                        device != null -> {
                            BackHandler { model.closeRemote() }
                            val status by model.controller.status.collectAsStateWithLifecycle()
                            val demo by model.demoAction.collectAsStateWithLifecycle()
                            RemoteScreen(
                                device, status, saved.settings, demo, model.controller.errors,
                                RemoteActions(
                                    press = model.controller::press,
                                    type = model.controller::type,
                                    launch = model.controller::launch,
                                    submitCode = model.controller::submitCode,
                                    retry = model::retry,
                                    pairAgain = model::pairAgain,
                                    toggleTouchpad = { model.settings { it.copy(touchpad = !it.touchpad) } },
                                    close = model::closeRemote,
                                ),
                            )
                        }
                        else -> {
                            val search by model.search.collectAsStateWithLifecycle()
                            DevicesScreen(
                                saved.devices, search,
                                onOpen = model::open, onAdd = model::add, onSearch = model::startSearch,
                                onDemo = model::addDemo, onRename = model::rename, onRemove = model::remove,
                                identify = model::identify, onSettings = { showSettings = true },
                            )
                        }
                    }
                }
                if (bar) UpdateBar(update, ask, updates)
            }
        }
    }
}
