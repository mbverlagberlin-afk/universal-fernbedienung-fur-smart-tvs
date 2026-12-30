package app.zappwerk.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Pretends to be a TV, so that the app can be tried and reviewed without one. */
class DemoClient(private val onAction: (String) -> Unit) : TvClient {
    private val _alive = MutableStateFlow(false)
    override val alive: StateFlow<Boolean> = _alive
    override val keys = Key.entries.toSet()
    override val supportsText = true
    override val apps = AppCatalog.androidTv
    override suspend fun connect(prompt: PairingPrompt) { _alive.value = true }
    override suspend fun send(key: Key) = onAction(key.name.removePrefix("NUM_").replace('_', ' '))
    override suspend fun sendText(text: String) = onAction("„$text“")
    override suspend fun launch(app: TvApp) = onAction("▶ ${app.name}")
    override fun close() { _alive.value = false }
}
