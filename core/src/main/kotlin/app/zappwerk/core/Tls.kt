package app.zappwerk.core

import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class PinMismatchException : CertificateException("Certificate differs from the paired one")

/**
 * TVs use self-signed certificates, so there is no authority to check against. Like SSH, the
 * certificate seen first is remembered in [secrets] and every later connection must present it.
 */
class PinnedTls(
    private val secrets: Secrets,
    private val pinName: String = "tls_pin",
    keyManagers: Array<KeyManager>? = null,
) {
    val trustManager: X509TrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            throw CertificateException("Client certificates are not accepted")
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val leaf = chain.firstOrNull() ?: throw CertificateException("Empty certificate chain")
            val seen = fingerprint(leaf)
            val pinned = secrets[pinName]
            if (pinned == null) secrets[pinName] = seen else if (pinned != seen) throw PinMismatchException()
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    val context: SSLContext = SSLContext.getInstance("TLS").apply {
        init(keyManagers, arrayOf(trustManager), SecureRandom())
    }

    /** A TV's certificate never names its IP address; the pin takes the place of the name check. */
    val hostnameVerifier = HostnameVerifier { _, session ->
        val leaf = session.peerCertificates.firstOrNull() as? X509Certificate
        leaf != null && fingerprint(leaf) == secrets[pinName]
    }

    companion object {
        fun fingerprint(cert: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(cert.encoded).toHex()
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()

/** Turns low-level failures into something the UI can explain. */
internal fun Throwable.toTvException(): TvException {
    if (this is TvException) return this
    var t: Throwable? = this
    while (t != null) {
        if (t is PinMismatchException) return TvException.IdentityChanged(this)
        t = t.cause
    }
    return TvException.Unreachable(this)
}
