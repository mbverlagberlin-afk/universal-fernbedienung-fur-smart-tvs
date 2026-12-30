package app.zappwerk.remote

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import app.zappwerk.core.Key
import app.zappwerk.remote.ui.UpdateActions
import app.zappwerk.remote.ui.ZappwerkUi

class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()
    private var tvTookKey = false
    private val updater get() = model.updater
    private var updatesAllowed by mutableStateOf(true)
    private var installAfterPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) model.openLast()
        setContent {
            ZappwerkUi(
                model, updatesAllowed,
                UpdateActions(
                    allow = ::askPermission,
                    later = { model.settings { it.copy(updateAsked = true) } },
                    install = { if (updater.allowed()) updater.install() else { installAfterPermission = true; askPermission() } },
                    check = { updater.check(quiet = false) },
                ),
            )
        }
    }

    override fun onStart() {
        super.onStart()
        updater.appVisible = true
        if (updater.state.value !is UpdateState.Ready && model.saved.value.settings.autoUpdate) updater.check(quiet = true)
        model.onVisible()
    }

    override fun onResume() {
        super.onResume()
        updatesAllowed = updater.allowed()
        if (installAfterPermission) {
            installAfterPermission = false
            if (updatesAllowed) updater.install()
        }
    }

    private fun askPermission() {
        model.settings { it.copy(updateAsked = true) }
        try {
            startActivity(Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:$packageName".toUri()))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(AndroidSettings.ACTION_SETTINGS))
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) updater.appVisible = false
        if (!isChangingConfigurations) model.onHidden()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = volumeKey(keyCode) ?: return super.onKeyDown(keyCode, event)
        tvTookKey = model.onVolumeKey(key)
        return tvTookKey || super.onKeyDown(keyCode, event)
    }

    // Swallow the matching release too, or Android plays its own volume sound.
    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        (volumeKey(keyCode) != null && tvTookKey) || super.onKeyUp(keyCode, event)

    private fun volumeKey(code: Int) = when (code) {
        KeyEvent.KEYCODE_VOLUME_UP -> Key.VOLUME_UP
        KeyEvent.KEYCODE_VOLUME_DOWN -> Key.VOLUME_DOWN
        else -> null
    }
}
