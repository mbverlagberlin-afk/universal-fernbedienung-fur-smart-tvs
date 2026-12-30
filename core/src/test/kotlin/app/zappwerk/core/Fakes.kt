package app.zappwerk.core

import java.security.cert.X509Certificate
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate

/** A certificate like the ones TVs ship: self-signed and not naming the address. */
fun tvCertificate(): HeldCertificate = HeldCertificate.Builder().commonName("SmartViewSDK").rsa2048().build()

fun fakeTv(cert: HeldCertificate? = null, handler: (RecordedRequest) -> MockResponse): MockWebServer =
    MockWebServer().apply {
        if (cert != null) useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = handler(request)
        }
        start()
    }

fun respond(code: Int = 200, body: String = "") = MockResponse.Builder().code(code).body(body).build()

class TestPrompt(private vararg val codes: () -> String?) : PairingPrompt {
    var confirmations = 0
    val wrongFlags = mutableListOf<Boolean>()
    override fun confirmOnTv() { confirmations++ }
    override suspend fun requestCode(length: Int, hex: Boolean, previousWasWrong: Boolean): String? {
        wrongFlags += previousWasWrong
        return codes[wrongFlags.size - 1]()
    }
}

/** Speaks both Android TV ports over real mutual TLS. */
class FakeAndroidTv(pairingAt: Int = 0, remoteAt: Int = 0) : AutoCloseable {
    private val cert = tvCertificate()
    internal val received = LinkedBlockingQueue<ProtoReader>()
    @Volatile var pairedClient: X509Certificate? = null
    @Volatile var code = ""
    private val pairing = listen(pairingAt) { pair(it) }
    private val remote = listen(remoteAt) { remote(it) }
    val pairingPort get() = pairing.localPort
    val remotePort get() = remote.localPort

    private fun listen(port: Int, handler: (SSLSocket) -> Unit): SSLServerSocket {
        val keys = HandshakeCertificates.Builder().heldCertificate(cert).build().keyManager
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = Unit
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) = Unit
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(arrayOf(keys), arrayOf(trustAll), null) }
        val server = ctx.serverSocketFactory.createServerSocket(port) as SSLServerSocket
        server.needClientAuth = true
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val s = server.accept() as SSLSocket
                    thread(isDaemon = true) { runCatching { s.use(handler) } }
                }
            }
        }
        return server
    }

    private fun SSLSocket.reply(build: ProtoWriter.() -> Unit) {
        outputStream.write(ProtoWriter().apply(build).delimited())
        outputStream.flush()
    }

    private fun pair(s: SSLSocket) {
        s.startHandshake()
        val client = s.session.peerCertificates[0] as X509Certificate
        check(ProtoReader.readDelimited(s.inputStream).message(10)!!.string(1) == "atvremote")
        s.reply { varint(1, 2); varint(2, 200); message(11) {} }
        check(ProtoReader.readDelimited(s.inputStream).has(20))
        s.reply { varint(1, 2); varint(2, 200); message(20) {} }
        check(ProtoReader.readDelimited(s.inputStream).has(30))
        // Find a code whose first byte is the checksum, as the TV would display it.
        code = (0..255).map { "%02xbeef".format(it) }
            .first { AndroidTvClient.pairingSecret(client, cert.certificate, it) != null }
        s.reply { varint(1, 2); varint(2, 200); message(31) {} }
        check(ProtoReader.readDelimited(s.inputStream).has(40))
        pairedClient = client
        s.reply { varint(1, 2); varint(2, 200); message(41) {} }
    }

    private fun remote(s: SSLSocket) {
        s.startHandshake()
        if (s.session.peerCertificates[0] != pairedClient) return
        s.reply { message(1) { varint(1, 0x26F); message(2) { string(1, "Fake TV") } } }
        received += ProtoReader.readDelimited(s.inputStream)
        s.reply { message(2) {} }
        received += ProtoReader.readDelimited(s.inputStream)
        s.reply { message(40) { varint(1, 1) } }
        s.reply { message(20) { message(1) { varint(1, 5) }; message(2) { varint(1, 7) } } }
        s.reply { message(8) { varint(1, 42) } }
        while (true) received += ProtoReader.readDelimited(s.inputStream)
    }

    internal fun next(): ProtoReader = checkNotNull(received.poll(5, TimeUnit.SECONDS)) { "TV received nothing" }

    override fun close() {
        pairing.close()
        remote.close()
    }
}
