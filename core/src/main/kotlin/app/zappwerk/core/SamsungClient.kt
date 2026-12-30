package app.zappwerk.core

import java.util.Base64
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Samsung TVs with Tizen (2016 and later). */
class SamsungClient(
    private val host: String,
    private val secrets: Secrets,
    private val appName: String,
    private val plainPort: Int = 8001,
    private val securePort: Int = 8002,
    private val approvalTimeoutMs: Long = 60_000,
) : TvClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = httpClient(PinnedTls(secrets))
    private val _alive = MutableStateFlow(false)
    private var socket: JsonSocket? = null
    private var imeAnnounced = false
    private var paused = false

    override val alive: StateFlow<Boolean> = _alive
    override val keys: Set<Key> = CODES.keys + Key.entries.filter { it.digit != null }
    override val supportsText = true
    override val apps = AppCatalog.samsung
    override var mac: String? = null
        private set

    override suspend fun connect(prompt: PairingPrompt) {
        try {
            val info = http.get("http://${urlHost(host)}:$plainPort/api/v2/")
            val device = parseObject(info.body).obj("device")
            mac = device.str("wifiMac")?.takeIf { it.count { c -> c == ':' } == 5 }
            val secure = device.str("TokenAuthSupport") == "true" || secrets[TOKEN] != null
            val name = java.net.URLEncoder.encode(Base64.getEncoder().encodeToString(appName.toByteArray()), "UTF-8")
            val path = "/api/v2/channels/samsung.remote.control?name=$name"
            val url = if (secure) {
                "wss://${urlHost(host)}:$securePort$path" + (secrets[TOKEN]?.let { "&token=$it" } ?: "")
            } else {
                "ws://${urlHost(host)}:$plainPort$path"
            }
            val s = JsonSocket.open(http, url)
            socket = s
            if (secrets[TOKEN] == null) prompt.confirmOnTv()
            withTimeout(approvalTimeoutMs) { awaitApproval(s) }
            _alive.value = true
            scope.launch {
                // Keep draining: newer firmware hands out a fresh token at any time.
                try {
                    for (msg in s.incoming) saveToken(msg.obj("data").str("token"))
                } catch (_: Exception) {
                }
                _alive.value = false
            }
        } catch (e: TimeoutCancellationException) {
            close()
            throw TvException.PairingRejected()
        } catch (e: Exception) {
            close()
            throw if (e is kotlinx.coroutines.CancellationException) e else e.toTvException()
        }
    }

    private suspend fun awaitApproval(s: JsonSocket) {
        while (true) {
            val msg = s.incoming.receive()
            when (msg.str("event")) {
                "ms.channel.connect" -> {
                    saveToken(msg.obj("data").str("token"))
                    return
                }
                "ms.channel.unauthorized", "ms.channel.timeOut" -> {
                    secrets[TOKEN] = null
                    throw TvException.PairingRejected()
                }
            }
        }
    }

    private fun saveToken(token: String?) {
        if (!token.isNullOrEmpty()) secrets[TOKEN] = token
    }

    private fun control(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = write("ms.remote.control", build)

    private fun write(method: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        val s = socket ?: throw TvException.Unreachable()
        s.send(buildJsonObject { put("method", method); putJsonObject("params", build) }.toString())
    }

    override suspend fun send(key: Key) {
        val code = when {
            key.digit != null -> "KEY_${key.digit}"
            // There is no documented toggle key, so alternate, starting with pause.
            key == Key.PLAY_PAUSE -> (if (paused) "KEY_PLAY" else "KEY_PAUSE").also { paused = !paused }
            else -> CODES[key] ?: return
        }
        control {
            put("Cmd", "Click")
            put("DataOfCmd", code)
            put("Option", "false")
            put("TypeOfRemote", "SendRemoteKey")
        }
    }

    override suspend fun sendText(text: String) {
        if (!imeAnnounced) {
            write("ms.channel.emit") {
                put("event", "custom.remote.textReceived")
                put("to", "broadcast")
            }
            imeAnnounced = true
        }
        control {
            put("Cmd", Base64.getEncoder().encodeToString(text.toByteArray()))
            put("DataOfCmd", "base64")
            put("TypeOfRemote", "SendInputString")
        }
    }

    override suspend fun launch(app: TvApp) {
        val started = try {
            app.ids.any { http.post("http://${urlHost(host)}:$plainPort/api/v2/applications/$it").ok }
        } catch (e: java.io.IOException) {
            throw e.toTvException()
        }
        if (!started) throw TvException.CommandFailed(app.name)
    }

    override fun close() {
        _alive.value = false
        socket?.close()
        scope.cancel()
        http.shutdown()
    }

    private companion object {
        const val TOKEN = "samsung_token"
        val CODES = mapOf(
            Key.POWER to "KEY_POWER", Key.UP to "KEY_UP", Key.DOWN to "KEY_DOWN", Key.LEFT to "KEY_LEFT",
            Key.RIGHT to "KEY_RIGHT", Key.OK to "KEY_ENTER", Key.BACK to "KEY_RETURN", Key.HOME to "KEY_HOME",
            Key.MENU to "KEY_MENU", Key.VOLUME_UP to "KEY_VOLUP", Key.VOLUME_DOWN to "KEY_VOLDOWN",
            Key.MUTE to "KEY_MUTE", Key.CHANNEL_UP to "KEY_CHUP", Key.CHANNEL_DOWN to "KEY_CHDOWN",
            Key.PLAY_PAUSE to "KEY_PAUSE", Key.REWIND to "KEY_REWIND", Key.FORWARD to "KEY_FF",
            Key.SOURCE to "KEY_SOURCE", Key.GUIDE to "KEY_GUIDE", Key.INFO to "KEY_INFO", Key.RED to "KEY_RED",
            Key.GREEN to "KEY_GREEN", Key.YELLOW to "KEY_YELLOW", Key.BLUE to "KEY_BLUE",
        )
    }
}
