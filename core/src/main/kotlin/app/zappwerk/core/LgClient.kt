package app.zappwerk.core

import java.net.ConnectException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** LG TVs with webOS (2014 and later). */
class LgClient(
    private val host: String,
    private val secrets: Secrets,
    private val plainPort: Int = 3000,
    private val securePort: Int = 3001,
    private val approvalTimeoutMs: Long = 60_000,
) : TvClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val http = httpClient(PinnedTls(secrets))
    private val _alive = MutableStateFlow(false)
    private val pending = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private val counter = java.util.concurrent.atomic.AtomicInteger()
    private var main: JsonSocket? = null
    private var pointer: JsonSocket? = null
    private var paused = false

    override val alive: StateFlow<Boolean> = _alive
    override val keys: Set<Key> = Key.entries.toSet()
    override val supportsText = true
    override var apps = AppCatalog.lg
        private set
    override var mac: String? = null
        private set

    override suspend fun connect(prompt: PairingPrompt) {
        try {
            val s = openMain()
            main = s
            withTimeout(approvalTimeoutMs) { register(s, prompt) }
            scope.launch {
                try {
                    for (msg in s.incoming) pending.remove(msg.str("id"))?.complete(msg)
                } catch (_: Exception) {
                }
                _alive.value = false
                pending.values.forEach { it.completeExceptionally(TvException.Unreachable()) }
            }
            openPointer()
            _alive.value = true
            scope.launch { loadExtras() }
        } catch (e: TimeoutCancellationException) {
            close()
            throw TvException.PairingRejected()
        } catch (e: Exception) {
            close()
            throw if (e is CancellationException) e else e.toTvException()
        }
    }

    private suspend fun openMain(): JsonSocket = try {
        JsonSocket.open(http, "wss://${urlHost(host)}:$securePort/")
    } catch (e: ConnectException) {
        // Older sets only offer the plain port. Never downgrade once a certificate was seen.
        if (secrets["tls_pin"] != null) throw e
        JsonSocket.open(http, "ws://${urlHost(host)}:$plainPort/")
    }

    private suspend fun register(s: JsonSocket, prompt: PairingPrompt) {
        val payload = JsonObject(MANIFEST + listOfNotNull(secrets[KEY]?.let { "client-key" to JsonPrimitive(it) }))
        s.send(buildJsonObject {
            put("type", "register")
            put("id", "register_0")
            put("payload", payload)
        }.toString())
        while (true) {
            val msg = s.incoming.receive()
            if (msg.str("id") != "register_0") continue
            when (msg.str("type")) {
                "registered" -> {
                    msg.obj("payload").str("client-key")?.let { secrets[KEY] = it }
                    return
                }
                "error" -> {
                    secrets[KEY] = null
                    throw TvException.PairingRejected()
                }
                "response" -> if (msg.obj("payload").str("pairingType") == "PROMPT") prompt.confirmOnTv()
            }
        }
    }

    /** Buttons travel over a second socket whose address the TV hands out per session. */
    private suspend fun openPointer() {
        val path = request("com.webos.service.networkinput/getPointerInputSocket").str("socketPath")
            ?: throw TvException.CommandFailed("No input socket")
        val target = java.net.URI(path)
        // Only follow the TV to itself, whatever address it reports.
        val port = if (target.port > 0) target.port else if (target.scheme == "wss") securePort else plainPort
        pointer = JsonSocket.open(http, "${target.scheme}://${urlHost(host)}:$port${target.rawPath}")
    }

    private suspend fun loadExtras() {
        runCatching {
            val info = request("com.webos.service.connectionmanager/getinfo")
            mac = info.obj("wiredInfo").str("macAddress") ?: info.obj("wifiInfo").str("macAddress")
        }
        runCatching {
            val points = request("com.webos.applicationManager/listLaunchPoints")["launchPoints"] as? JsonArray
            val installed = points.orEmpty().mapNotNull { p ->
                TvApp(p.str("title") ?: return@mapNotNull null, listOf(p.str("id") ?: return@mapNotNull null))
            }
            if (installed.isNotEmpty()) apps = AppCatalog.sortKnownFirst(installed, AppCatalog.lg)
        }
    }

    private suspend fun request(uri: String, payload: JsonObject = JsonObject(emptyMap())): JsonObject {
        val s = main ?: throw TvException.Unreachable()
        val id = "z_${counter.incrementAndGet()}"
        val reply = CompletableDeferred<JsonObject>()
        pending[id] = reply
        try {
            s.send(buildJsonObject {
                put("type", "request")
                put("id", id)
                put("uri", "ssap://$uri")
                put("payload", payload)
            }.toString())
            val msg = try {
                withTimeout(5000) { reply.await() }
            } catch (e: TimeoutCancellationException) {
                throw TvException.CommandFailed(uri)
            }
            if (msg.str("type") == "error") throw TvException.CommandFailed(msg.str("error") ?: uri)
            return msg.obj("payload") ?: JsonObject(emptyMap())
        } finally {
            pending.remove(id)
        }
    }

    override suspend fun send(key: Key) {
        when (key) {
            Key.POWER -> request("system/turnOff")
            Key.PLAY_PAUSE -> {
                button(if (paused) "PLAY" else "PAUSE")
                paused = !paused
            }
            else -> button(key.digit?.toString() ?: BUTTONS.getValue(key))
        }
    }

    private suspend fun button(name: String) {
        val text = "type:button\nname:$name\n\n"
        try {
            (pointer ?: throw TvException.Unreachable()).send(text)
        } catch (e: TvException.Unreachable) {
            // The input socket may expire on its own while the main one stays up.
            if (!_alive.value) throw e
            openPointer()
            pointer!!.send(text)
        }
    }

    override suspend fun sendText(text: String) {
        request("com.webos.service.ime/insertText", buildJsonObject { put("text", text); put("replace", 0) })
    }

    override suspend fun launch(app: TvApp) {
        var last: TvException? = null
        for (id in app.ids) {
            try {
                request("system.launcher/launch", buildJsonObject { put("id", id) })
                return
            } catch (e: TvException.CommandFailed) {
                last = e
            }
        }
        throw last ?: TvException.CommandFailed(app.name)
    }

    override fun close() {
        _alive.value = false
        pointer?.close()
        main?.close()
        scope.cancel()
        http.shutdown()
    }

    private companion object {
        const val KEY = "lg_client_key"

        /** Registration manifest published with LG's open-source Connect SDK (Apache-2.0). */
        val MANIFEST: JsonObject by lazy {
            val stream = checkNotNull(LgClient::class.java.getResourceAsStream("/app/zappwerk/core/webos_register.json"))
            json.parseToJsonElement(stream.use { it.readBytes().decodeToString() }) as JsonObject
        }
        val BUTTONS = mapOf(
            Key.UP to "UP", Key.DOWN to "DOWN", Key.LEFT to "LEFT", Key.RIGHT to "RIGHT", Key.OK to "ENTER",
            Key.BACK to "BACK", Key.HOME to "HOME", Key.MENU to "MENU", Key.VOLUME_UP to "VOLUMEUP",
            Key.VOLUME_DOWN to "VOLUMEDOWN", Key.MUTE to "MUTE", Key.CHANNEL_UP to "CHANNELUP",
            Key.CHANNEL_DOWN to "CHANNELDOWN", Key.REWIND to "REWIND", Key.FORWARD to "FASTFORWARD",
            Key.SOURCE to "INPUT_HUB", Key.GUIDE to "GUIDE", Key.INFO to "INFO", Key.RED to "RED",
            Key.GREEN to "GREEN", Key.YELLOW to "YELLOW", Key.BLUE to "BLUE",
        )
    }
}
