package app.zappwerk.remote

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import app.zappwerk.core.Key
import app.zappwerk.remote.ui.ZappwerkUi

class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()
    private var tvTookKey = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) model.openLast()
        setContent { ZappwerkUi(model) }
    }

    override fun onStart() {
        super.onStart()
        model.onVisible()
    }

    override fun onStop() {
        super.onStop()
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
