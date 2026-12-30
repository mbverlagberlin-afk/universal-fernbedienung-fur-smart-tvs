package app.zappwerk.core

import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Fire TV sticks and TVs through the on-device service that Amazon's own phone remote uses.
 * It is undocumented and offers no volume, mute or channel keys.
 */
class FireTvClient(
    host: String,
    private val secrets: Secrets,
    private val appName: String,
    port: Int = 8080,
    dialPort: Int = 8009,
    private val wakeDelayMs: Long = 1500,
) : TvClient {
    private val base = "https://${urlHost(host)}:$port/v1"
    private val dial = "http://${urlHost(host)}:$dialPort/apps/FireTVRemote"
    private val http = httpClient(PinnedTls(secrets))
    private val _alive = MutableStateFlow(false)
    override val alive: StateFlow<Boolean> = _alive
    override val keys: Set<Key> = ACTIONS.keys + setOf(Key.PLAY_PAUSE, Key.REWIND, Key.FORWARD)
    override val supportsText = true
    override val apps = AppCatalog.fireTv

    override suspend fun connect(prompt: PairingPrompt) {
        try {
            if (secrets[TOKEN] != null) {
                val status = request("FireTV/status", get = true)
                if (status.code == 401 || status.code == 403) secrets[TOKEN] = null
            }
            if (secrets[TOKEN] == null) pair(prompt)
            _alive.value = true
        } catch (e: IOException) {
            throw e.toTvException()
        }
    }

    private suspend fun pair(prompt: PairingPrompt) {
        val shown = request("FireTV/pin/display", buildJsonObject { put("friendlyName", appName) }.toString().body())
        if (!shown.ok) throw TvException.PairingRejected()
        var wrong = false
        repeat(3) {
            val pin = prompt.requestCode(4, hex = false, previousWasWrong = wrong) ?: throw TvException.PairingCancelled()
            val reply = request("FireTV/pin/verify", buildJsonObject { put("pin", pin) }.toString().body())
            val token = if (reply.ok) parseObject(reply.body).str("description") else null
            if (!token.isNullOrEmpty()) {
                secrets[TOKEN] = token
                return
            }
            wrong = true
        }
        throw TvException.PairingRejected()
    }

    private suspend fun request(path: String, body: RequestBody = EMPTY_BODY, get: Boolean = false): HttpResult {
        val request = Request.Builder().url("$base/$path")
            .header("X-Api-Key", API_KEY)
            .header("Content-Type", "application/json; charset=utf-8")
            .apply { secrets[TOKEN]?.let { header("X-Client-Token", it) } }
            .apply { if (!get) post(body) }
            .build()
        return try {
            http.fetch(request)
        } catch (e: IOException) {
            if (e.toTvException() is TvException.IdentityChanged) throw e
            // The service sleeps with the device; DIAL answers even then and starts it.
            http.post(dial)
            delay(wakeDelayMs)
            http.fetch(request)
        }
    }

    private suspend fun command(path: String, body: RequestBody = EMPTY_BODY): HttpResult {
        val result = try {
            request(path, body)
        } catch (e: IOException) {
            _alive.value = false
            throw e.toTvException()
        }
        if (result.code == 401 || result.code == 403) {
            _alive.value = false
            secrets[TOKEN] = null
            throw TvException.PairingRejected()
        }
        return result
    }

    private fun HttpResult.orFail() {
        if (!ok) throw TvException.CommandFailed("HTTP $code")
    }

    override suspend fun send(key: Key) = when (key) {
        Key.PLAY_PAUSE -> command("media?action=play").orFail()
        Key.REWIND -> scan("backward", "back")
        Key.FORWARD -> scan("forward")
        else -> command("FireTV?action=${ACTIONS.getValue(key)}").orFail()
    }

    /** Firmware versions disagree on the name for "backward". */
    private suspend fun scan(vararg directions: String) {
        var last: HttpResult? = null
        for (d in directions) {
            last = command("media?action=scan", buildJsonObject {
                put("direction", d)
                put("durationInSeconds", "10")
                put("speed", "1")
            }.toString().body())
            if (last.ok) return
        }
        last!!.orFail()
    }

    override suspend fun sendText(text: String) {
        val body = buildJsonObject { put("text", text) }.toString().body()
        if (!command("FireTV/keyboard", body).ok) command("FireTV/text", body).orFail()
    }

    override suspend fun launch(app: TvApp) {
        if (app.ids.none { command("FireTV/app/$it").ok }) throw TvException.CommandFailed(app.name)
    }

    override fun close() {
        _alive.value = false
        http.shutdown()
    }

    // toRequestBody(MediaType) on bytes keeps the charset parameter, which the service insists on.
    private fun String.body() = toByteArray().toRequestBody(JSON_TYPE)

    private companion object {
        const val TOKEN = "fire_token"

        /** Fixed public value that every client of this service sends; not a credential. */
        const val API_KEY = "0987654321"
        val ACTIONS = mapOf(
            Key.POWER to "power", Key.UP to "dpad_up", Key.DOWN to "dpad_down", Key.LEFT to "dpad_left",
            Key.RIGHT to "dpad_right", Key.OK to "select", Key.BACK to "back", Key.HOME to "home", Key.MENU to "menu",
        )
    }
}
