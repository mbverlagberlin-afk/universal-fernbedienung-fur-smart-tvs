package app.zappwerk.core

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal fun urlHost(host: String) = if (':' in host) "[$host]" else host

data class Ports(
    val roku: Int = 8060,
    val samsung: Int = 8001,
    val fireDial: Int = 8009,
    val androidTv: Int = 6466,
    val lg: List<Int> = listOf(3001, 3000),
)

/** Something that answered on the network, not yet known to be a TV. */
data class Candidate(val host: String, val description: String? = null, val name: String? = null)

object Discovery {
    private val TARGETS = listOf(
        "roku:ecp",
        "urn:samsung.com:device:RemoteControlReceiver:1",
        "urn:lge-com:service:webos-second-screen:1",
        "urn:dial-multiscreen-org:service:dial:1",
    )

    /** Sends SSDP searches and emits every distinct host that answers within [timeoutMs]. */
    fun ssdp(timeoutMs: Long = 5000, group: InetSocketAddress = InetSocketAddress("239.255.255.250", 1900)): Flow<Candidate> = flow {
        DatagramSocket().use { socket ->
            socket.soTimeout = 300
            val seen = HashSet<String>()
            val end = System.nanoTime() + timeoutMs * 1_000_000
            val buf = ByteArray(4096)
            var nextSearch = 0L
            while (currentCoroutineContext().isActive && System.nanoTime() < end) {
                val now = System.nanoTime()
                if (now >= nextSearch) {
                    // UDP gets lost, especially on Wi-Fi, so ask more than once.
                    TARGETS.forEach { runCatching { socket.send(search(it, group)) } }
                    nextSearch = now + 1_500_000_000
                }
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val host = packet.address.hostAddress ?: continue
                if (seen.add(host)) {
                    emit(Candidate(host, header(String(buf, 0, packet.length), "LOCATION")))
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun search(target: String, group: InetSocketAddress): DatagramPacket {
        val text = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $target\r\n\r\n"
        val data = text.toByteArray()
        return DatagramPacket(data, data.size, group)
    }

    internal fun header(response: String, name: String): String? =
        response.lineSequence().firstOrNull { it.startsWith("$name:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()

    /** Asks [candidate] which TV system it runs. Returns null when it is not a supported TV. */
    suspend fun identify(candidate: Candidate, ports: Ports = Ports()): TvDevice? = coroutineScope {
        val host = candidate.host
        val http = httpClient(timeoutMs = 2500)
        try {
            val base = "http://${urlHost(host)}"
            suspend fun body(url: String) = runCatching { http.get(url) }.getOrNull()?.takeIf { it.ok }?.body
            val roku = async { body("$base:${ports.roku}/query/device-info") }
            val samsung = async { body("$base:${ports.samsung}/api/v2/") }
            val fire = async { body("$base:${ports.fireDial}/apps/FireTVRemote") }
            val atv = async { isOpen(host, ports.androidTv) }
            val lg = async { ports.lg.map { p -> async { isOpen(host, p) } }.awaitAll().any { it } }

            roku.await()?.takeIf { "<device-info>" in it }?.let { xml ->
                return@coroutineScope device(
                    Brand.ROKU, host, xmlValue(xml, "user-device-name") ?: xmlValue(xml, "friendly-device-name"),
                    xmlValue(xml, "model-name"), xmlValue(xml, "ethernet-mac") ?: xmlValue(xml, "wifi-mac"),
                    xmlValue(xml, "serial-number"),
                )
            }
            samsung.await()?.let(::parseObject)?.obj("device")?.let { d ->
                return@coroutineScope device(
                    Brand.SAMSUNG, host, d.str("name")?.removePrefix("[TV] "), d.str("modelName"), d.str("wifiMac"), d.str("id"),
                )
            }
            if (fire.await()?.contains("FireTVRemote") == true) {
                return@coroutineScope device(Brand.FIRE_TV, host, friendlyName(http, candidate), null, null, null)
            }
            if (atv.await()) return@coroutineScope device(Brand.ANDROID_TV, host, friendlyName(http, candidate), null, null, null)
            if (lg.await()) return@coroutineScope device(Brand.LG, host, friendlyName(http, candidate), null, null, null)
            null
        } finally {
            http.shutdown()
        }
    }

    private fun device(brand: Brand, host: String, name: String?, model: String?, mac: String?, id: String?) =
        TvDevice("${brand.name}:${id ?: host}", brand, name ?: brand.name, host, model, mac)

    /** Reads the name from the UPnP description, but only from the device itself. */
    private suspend fun friendlyName(http: okhttp3.OkHttpClient, c: Candidate): String? {
        c.name?.let { return it }
        val url = c.description ?: return null
        if (!url.startsWith("http://${urlHost(c.host)}:")) return null
        val xml = runCatching { http.get(url) }.getOrNull()?.takeIf { it.ok }?.body ?: return null
        return xmlValue(xml, "friendlyName")
    }

    private suspend fun isOpen(host: String, port: Int): Boolean = withContext(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress(host, port), 1500) } }.isSuccess
    }
}

object WakeOnLan {
    internal fun packet(mac: String): ByteArray? {
        val hex = mac.filter { it.isLetterOrDigit() }
        if (hex.length != 12 || hex.any { Character.digit(it, 16) < 0 }) return null
        val address = hex.hexToBytes()
        return ByteArray(6) { 0xFF.toByte() } + (1..16).flatMap { address.toList() }.toByteArray()
    }

    /** Sends the magic packet to every local broadcast address and to [host] directly. */
    suspend fun send(mac: String, host: String) = withContext(Dispatchers.IO) {
        val data = packet(mac) ?: return@withContext
        val targets = LinkedHashSet<InetAddress>()
        runCatching { targets += InetAddress.getByName("255.255.255.255") }
        runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence().filter { it.isUp && !it.isLoopback }
                .flatMap { it.interfaceAddresses.asSequence() }.mapNotNullTo(targets) { it.broadcast }
        }
        runCatching { targets += InetAddress.getByName(host) }
        DatagramSocket().use { socket ->
            socket.broadcast = true
            repeat(3) {
                targets.forEach { t -> runCatching { socket.send(DatagramPacket(data, data.size, t, 9)) } }
            }
        }
    }
}
