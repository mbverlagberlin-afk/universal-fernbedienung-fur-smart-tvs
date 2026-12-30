package app.zappwerk.core

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/** The key and self-signed certificate an Android TV recognises this phone by. */
class ClientIdentity private constructor(val privateKey: PrivateKey, val certificate: X509Certificate) {

    fun encode(): String {
        val b64 = Base64.getEncoder()
        return b64.encodeToString(privateKey.encoded) + ":" + b64.encodeToString(certificate.encoded)
    }

    val keyManager = object : X509ExtendedKeyManager() {
        override fun chooseClientAlias(types: Array<String>?, issuers: Array<Principal>?, socket: Socket?) = "client"
        override fun chooseEngineClientAlias(types: Array<String>?, issuers: Array<Principal>?, e: SSLEngine?) = "client"
        override fun getClientAliases(type: String?, issuers: Array<Principal>?) = arrayOf("client")
        override fun getServerAliases(type: String?, issuers: Array<Principal>?): Array<String>? = null
        override fun chooseServerAlias(type: String?, issuers: Array<Principal>?, socket: Socket?): String? = null
        override fun getCertificateChain(alias: String?) = arrayOf(certificate)
        override fun getPrivateKey(alias: String?) = privateKey
    }

    companion object {
        fun decode(text: String): ClientIdentity {
            val (key, cert) = text.split(":").map { Base64.getDecoder().decode(it) }
            return ClientIdentity(
                KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(key)),
                parse(cert),
            )
        }

        fun create(commonName: String): ClientIdentity {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val algorithm = seq(SHA256_WITH_RSA, byteArrayOf(5, 0))
            val name = seq(der(0x31, seq(COMMON_NAME, der(0x0C, commonName.toByteArray()))))
            val serial = der(0x02, BigInteger(63, java.security.SecureRandom()).add(BigInteger.ONE).toByteArray())
            // Fixed, wide validity so that a wrong clock on phone or TV cannot break pairing.
            val validity = seq(der(0x17, "200101000000Z".toByteArray()), der(0x17, "491231235959Z".toByteArray()))
            val version3 = der(0xA0, der(0x02, byteArrayOf(2)))
            val tbs = seq(version3, serial, algorithm, name, validity, name, pair.public.encoded)
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(pair.private)
                update(tbs)
                sign()
            }
            return ClientIdentity(pair.private, parse(seq(tbs, algorithm, der(0x03, byteArrayOf(0) + signature))))
        }

        private fun parse(der: ByteArray) =
            CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate

        private val SHA256_WITH_RSA = "06092a864886f70d01010b".hexToBytes()
        private val COMMON_NAME = "0603550403".hexToBytes()

        private fun seq(vararg parts: ByteArray) = der(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })

        private fun der(tag: Int, content: ByteArray): ByteArray = ByteArrayOutputStream().apply {
            write(tag)
            val n = content.size
            when {
                n < 0x80 -> write(n)
                n < 0x100 -> { write(0x81); write(n) }
                else -> { write(0x82); write(n shr 8); write(n and 0xFF) }
            }
            write(content)
        }.toByteArray()
    }
}
