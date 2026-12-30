package app.zappwerk.core

import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** Android TV and Google TV, using the "Android TV Remote" protocol, version 2. */
class AndroidTvClient(
    private val host: String,
    private val secrets: Secrets,
    private val identity: ClientIdentity,
    private val appName: String,
    private val remotePort: Int = 6466,
    private val pairingPort: Int = 6467,
) : TvClient {
    private val _alive = MutableStateFlow(false)
    private val writeLock = Any()
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var pairing: SSLSocket? = null
    @Volatile private var imeCounter = 0
    @Volatile private var fieldCounter = 0
    private var hasImeCounter = false
    private var hasFieldCounter = false

    override val alive: StateFlow<Boolean> = _alive
    override val keys: Set<Key> = Key.entries.toSet()
    override val supportsText = true
    override val apps = AppCatalog.androidTv

    override suspend fun connect(prompt: PairingPrompt) {
        try {
            if (secrets[PAIRED] == null) pair(prompt)
            try {
                openRemote()
            } catch (e: IOException) {
                // The TV refuses our certificate when it has forgotten this phone.
                if (e !is SSLException || e.toTvException() is TvException.IdentityChanged) throw e
                secrets[PAIRED] = null
                pair(prompt)
                openRemote()
            }
        } catch (e: Exception) {
            close()
            throw if (e is CancellationException) e else e.toTvException()
        }
    }

    private suspend fun open(port: Int, pinName: String): SSLSocket = withContext(Dispatchers.IO) {
        val tls = PinnedTls(secrets, pinName, arrayOf(identity.keyManager))
        val s = tls.context.socketFactory.createSocket() as SSLSocket
        try {
            s.connect(InetSocketAddress(host, port), 4000)
            s.soTimeout = 10_000
            s.tcpNoDelay = true
            s.startHandshake()
            s
        } catch (t: Throwable) {
            runCatching { s.close() }
            throw t
        }
    }

    // --- Pairing -----------------------------------------------------------------------------

    private suspend fun pair(prompt: PairingPrompt) {
        var wrong = false
        repeat(3) {
            // Pairing starts a new trust relationship; a wrong code also makes the TV start over.
            val s = open(pairingPort, "tls_pin_pairing")
            pairing = s
            try {
                exchange(s, 11) { message(10) { string(1, "atvremote"); string(2, appName) } }
                exchange(s, 20) { message(20) { message(1) { varint(1, HEX); varint(2, 6) }; varint(3, INPUT) } }
                exchange(s, 31) { message(30) { message(1) { varint(1, HEX); varint(2, 6) }; varint(2, INPUT) } }
                val code = prompt.requestCode(6, hex = true, previousWasWrong = wrong)
                    ?: throw TvException.PairingCancelled()
                val secret = pairingSecret(
                    identity.certificate, s.session.peerCertificates[0] as X509Certificate, code,
                )
                if (secret != null) {
                    exchange(s, 41) { message(40) { bytes(1, secret) } }
                    secrets[PAIRED] = "1"
                    return
                }
                wrong = true
            } finally {
                pairing = null
                withContext(Dispatchers.IO + kotlinx.coroutines.NonCancellable) { runCatching { s.close() } }
            }
        }
        throw TvException.PairingRejected()
    }

    private suspend fun exchange(s: SSLSocket, expected: Int, build: ProtoWriter.() -> Unit) =
        withContext(Dispatchers.IO) {
            val msg = ProtoWriter().varint(1, 2).varint(2, 200).apply(build)
            s.outputStream.write(msg.delimited())
            s.outputStream.flush()
            val reply = ProtoReader.readDelimited(s.inputStream)
            if (reply.int(2) != 200 || !reply.has(expected)) throw TvException.PairingRejected()
        }

    // --- Remote ------------------------------------------------------------------------------

    private suspend fun openRemote() {
        val s = open(remotePort, "tls_pin")
        socket = s
        val started = CompletableDeferred<Unit>()
        Thread({ readLoop(s, started) }, "atv-remote").apply { isDaemon = true }.start()
        try {
            withTimeout(10_000) { started.await() }
        } catch (e: TimeoutCancellationException) {
            throw TvException.Unreachable(e)
        }
        _alive.value = true
    }

    private fun readLoop(s: SSLSocket, started: CompletableDeferred<Unit>) {
        try {
            s.soTimeout = 30_000 // The TV pings every few seconds.
            val input = s.inputStream.buffered()
            while (true) handle(ProtoReader.readDelimited(input), started)
        } catch (e: Exception) {
            started.completeExceptionally(e)
            runCatching { s.close() }
            if (socket === s) _alive.value = false
        }
    }

    private fun handle(msg: ProtoReader, started: CompletableDeferred<Unit>) {
        msg.message(1)?.let { configure ->
            val features = FEATURES and configure.int(1)
            write {
                message(1) {
                    varint(1, features)
                    message(2) { varint(3, 1); string(4, "1"); string(5, "atvremote"); string(6, "1.0.0") }
                }
            }
        }
        if (msg.has(2)) write { message(2) { varint(1, FEATURES) } }
        msg.message(8)?.let { ping -> write { message(9) { varint(1, ping.int(1)) } } }
        msg.message(20)?.let { ime ->
            imeCounter = ime.message(1)?.int(1) ?: 0
            fieldCounter = ime.message(2)?.int(1) ?: 0
            hasImeCounter = imeCounter != 0
            hasFieldCounter = fieldCounter != 0
        }
        msg.message(22)?.message(2)?.let {
            fieldCounter = it.int(1)
            hasFieldCounter = true
        }
        msg.message(21)?.let {
            if (!hasImeCounter) imeCounter = it.int(1)
            if (!hasFieldCounter) fieldCounter = it.int(2)
        }
        if (msg.has(40)) started.complete(Unit)
    }

    private fun write(build: ProtoWriter.() -> Unit) {
        val s = socket ?: throw TvException.Unreachable()
        val data = ProtoWriter().apply(build).delimited()
        synchronized(writeLock) {
            s.outputStream.write(data)
            s.outputStream.flush()
        }
    }

    private suspend fun command(build: ProtoWriter.() -> Unit) = withContext(Dispatchers.IO) {
        if (!_alive.value) throw TvException.Unreachable()
        try {
            write(build)
        } catch (e: IOException) {
            _alive.value = false
            throw e.toTvException()
        }
    }

    override suspend fun send(key: Key) {
        val code = key.digit?.plus(7) ?: CODES.getValue(key)
        command { message(10) { varint(1, code); varint(2, SHORT_PRESS) } }
    }

    override suspend fun sendText(text: String) {
        if (text.isEmpty()) return
        command {
            message(21) {
                varint(1, imeCounter)
                varint(2, fieldCounter)
                message(3) {
                    varint(1, 1)
                    message(2) { varint(1, text.length); varint(2, text.length); string(3, text) }
                }
            }
        }
    }

    override suspend fun launch(app: TvApp) = command { message(90) { string(1, app.ids.first()) } }

    override fun close() {
        _alive.value = false
        val open = listOfNotNull(socket, pairing)
        socket = null
        // Closing a TLS socket writes to the network, which Android forbids on the main thread.
        if (open.isNotEmpty()) Thread { open.forEach { runCatching { it.close() } } }.start()
    }

    companion object {
        private const val PAIRED = "atv_paired"
        private const val HEX = 3
        private const val INPUT = 1
        private const val SHORT_PRESS = 3
        private const val FEATURES = 1 or 2 or 4 or 32 or 64 or 512 // ping, key, ime, power, volume, app link

        /** Returns null when [code] does not belong to these two certificates, i.e. was mistyped. */
        internal fun pairingSecret(client: X509Certificate, server: X509Certificate, code: String): ByteArray? {
            if (code.length != 6 || code.any { Character.digit(it, 16) < 0 }) return null
            val clientKey = client.publicKey as RSAPublicKey
            val serverKey = server.publicKey as? RSAPublicKey ?: throw TvException.PairingRejected()
            val codeBytes = code.hexToBytes()
            val hash = MessageDigest.getInstance("SHA-256").run {
                update(clientKey.modulus.unsigned())
                update(clientKey.publicExponent.unsigned())
                update(serverKey.modulus.unsigned())
                update(serverKey.publicExponent.unsigned())
                update(codeBytes, 1, 2)
                digest()
            }
            return hash.takeIf { it[0] == codeBytes[0] }
        }

        private fun BigInteger.unsigned(): ByteArray = toByteArray().let { if (it[0] == 0.toByte()) it.drop(1).toByteArray() else it }

        /** Android key codes. */
        private val CODES = mapOf(
            Key.POWER to 26, Key.UP to 19, Key.DOWN to 20, Key.LEFT to 21, Key.RIGHT to 22, Key.OK to 23,
            Key.BACK to 4, Key.HOME to 3, Key.MENU to 82, Key.VOLUME_UP to 24, Key.VOLUME_DOWN to 25,
            Key.MUTE to 164, Key.CHANNEL_UP to 166, Key.CHANNEL_DOWN to 167, Key.PLAY_PAUSE to 85,
            Key.REWIND to 89, Key.FORWARD to 90, Key.SOURCE to 178, Key.GUIDE to 172, Key.INFO to 165,
            Key.RED to 183, Key.GREEN to 184, Key.YELLOW to 185, Key.BLUE to 186,
        )
    }
}
