package app.zappwerk.core

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

internal val json = Json { ignoreUnknownKeys = true }
internal val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
internal val EMPTY_BODY = ByteArray(0).toRequestBody(null)

internal fun httpClient(tls: PinnedTls? = null, timeoutMs: Long = 4000): OkHttpClient =
    OkHttpClient.Builder()
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .followRedirects(false)
        .apply {
            if (tls != null) {
                sslSocketFactory(tls.context.socketFactory, tls.trustManager)
                hostnameVerifier(tls.hostnameVerifier)
            }
        }
        .build()

/** Releases sockets and threads right away instead of after OkHttp's idle timeout. */
internal fun OkHttpClient.shutdown() {
    dispatcher.cancelAll()
    dispatcher.executorService.shutdown()
    Thread { connectionPool.evictAll() }.start()
}

internal class HttpResult(val code: Int, val body: String) {
    val ok get() = code in 200..299
}

internal suspend fun OkHttpClient.fetch(request: Request): HttpResult = suspendCancellableCoroutine { cont ->
    val call = newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
        override fun onResponse(call: Call, response: Response) {
            val result = runCatching { response.use { HttpResult(it.code, it.body.string()) } }
            result.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
        }
    })
}

internal suspend fun OkHttpClient.get(url: String) = fetch(Request.Builder().url(url).build())
internal suspend fun OkHttpClient.post(url: String) = fetch(Request.Builder().url(url).post(EMPTY_BODY).build())

internal fun JsonElement?.obj(name: String): JsonObject? = (this as? JsonObject)?.get(name) as? JsonObject
internal fun JsonElement?.str(name: String): String? = ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull
internal fun parseObject(text: String): JsonObject? = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()

/** A WebSocket whose incoming JSON messages can be awaited in order. */
internal class JsonSocket private constructor() : WebSocketListener() {
    private val opened = CompletableDeferred<Unit>()
    private val _alive = MutableStateFlow(false)
    private lateinit var socket: WebSocket
    val alive: StateFlow<Boolean> = _alive
    val incoming = Channel<JsonObject>(Channel.UNLIMITED)

    override fun onOpen(webSocket: WebSocket, response: Response) {
        _alive.value = true
        opened.complete(Unit)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        parseObject(text)?.let { incoming.trySend(it) }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
        ended(IOException("Closed by TV ($code)"))
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = ended(t)

    private fun ended(t: Throwable) {
        _alive.value = false
        opened.completeExceptionally(t)
        incoming.close(t)
    }

    fun send(text: String) {
        if (!_alive.value || !socket.send(text)) throw TvException.Unreachable()
    }

    fun close() {
        socket.close(1000, null)
        _alive.value = false
    }

    companion object {
        suspend fun open(client: OkHttpClient, url: String): JsonSocket {
            val s = JsonSocket()
            // Websockets are quiet for long stretches; pings detect a TV that was switched off.
            val ws = client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(15, TimeUnit.SECONDS).build()
            s.socket = ws.newWebSocket(Request.Builder().url(url).build(), s)
            try {
                s.opened.await()
            } catch (t: Throwable) {
                s.socket.cancel()
                throw t
            }
            return s
        }
    }
}
