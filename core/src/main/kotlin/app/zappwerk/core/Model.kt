package app.zappwerk.core

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

enum class Brand { SAMSUNG, LG, ANDROID_TV, ROKU, FIRE_TV, DEMO }

@Serializable
data class TvDevice(
    val id: String,
    val brand: Brand,
    val name: String,
    val host: String,
    val model: String? = null,
    val mac: String? = null,
)

enum class Key {
    POWER, UP, DOWN, LEFT, RIGHT, OK, BACK, HOME, MENU,
    VOLUME_UP, VOLUME_DOWN, MUTE, CHANNEL_UP, CHANNEL_DOWN,
    PLAY_PAUSE, REWIND, FORWARD, SOURCE, GUIDE, INFO,
    RED, GREEN, YELLOW, BLUE,
    NUM_0, NUM_1, NUM_2, NUM_3, NUM_4, NUM_5, NUM_6, NUM_7, NUM_8, NUM_9;

    val digit: Int? get() = if (name.startsWith("NUM_")) name.last().digitToInt() else null
}

/** An app the TV can start. [ids] are tried in order because IDs differ between model years. */
@Serializable
data class TvApp(val name: String, val ids: List<String>)

sealed class TvException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Unreachable(cause: Throwable? = null) : TvException("TV not reachable", cause)
    class PairingRejected : TvException("Pairing was rejected or timed out")
    class PairingCancelled : TvException("Pairing was cancelled")

    /** The TV answers with a different certificate than the one it was paired with. */
    class IdentityChanged(cause: Throwable? = null) : TvException("TV certificate changed", cause)

    /** Roku: "Control by mobile apps" is switched off or limited in the TV's settings. */
    class RemoteDisabled : TvException("Remote control is disabled on the TV")
    class CommandFailed(detail: String) : TvException(detail)
}

/** How the user takes part in pairing. */
interface PairingPrompt {
    /** The TV is showing an allow/deny question. */
    fun confirmOnTv()

    /** The TV is showing a code. Returns what the user typed, or null if they cancelled. */
    suspend fun requestCode(length: Int, hex: Boolean, previousWasWrong: Boolean): String?
}

/** Per-TV storage for tokens and certificate pins. */
interface Secrets {
    operator fun get(name: String): String?
    operator fun set(name: String, value: String?)
}

class MemorySecrets : Secrets {
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun get(name: String): String? = map[name]
    override fun set(name: String, value: String?) {
        if (value == null) map.remove(name) else map[name] = value
    }
}

interface TvClient {
    /** Keys this TV understands. May shrink or grow once connected. */
    val keys: Set<Key>
    val supportsText: Boolean
    val apps: List<TvApp>
    val alive: StateFlow<Boolean>

    /** MAC address learned from the TV, used to wake it later. */
    val mac: String? get() = null

    suspend fun connect(prompt: PairingPrompt)
    suspend fun send(key: Key)
    suspend fun sendText(text: String)
    suspend fun launch(app: TvApp)
    fun close()
}
