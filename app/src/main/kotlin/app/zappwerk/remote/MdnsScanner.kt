package app.zappwerk.remote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import app.zappwerk.core.Candidate
import java.util.ArrayDeque
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Finds TVs that announce themselves over Bonjour rather than SSDP. */
class MdnsScanner(private val context: Context) {

    fun scan(): Flow<Candidate> = callbackFlow {
        val nsd = context.getSystemService(NsdManager::class.java)
        val lock = context.applicationContext.getSystemService(WifiManager::class.java)
            ?.createMulticastLock("zappwerk-scan")?.apply { setReferenceCounted(false); acquire() }

        // Before Android 14, NsdManager fails when asked to resolve two services at once.
        val queue = ArrayDeque<NsdServiceInfo>()
        var busy = false
        fun next() {
            val info = synchronized(queue) {
                if (busy) return
                queue.poll()?.also { busy = true }
            } ?: return
            @Suppress("DEPRECATION")
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = done()
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    val host = serviceInfo.host?.hostAddress
                    // Fire TV announces a cryptic service name and puts the real one in "n".
                    val name = if (FIRE_TV in serviceInfo.serviceType) {
                        serviceInfo.attributes["n"]?.decodeToString()
                    } else {
                        serviceInfo.serviceName
                    }
                    if (host != null && '%' !in host) trySend(Candidate(host, name = name))
                    done()
                }

                private fun done() {
                    synchronized(queue) { busy = false }
                    next()
                }
            })
        }

        val listeners = listOf("_androidtvremote2._tcp", "$FIRE_TV._tcp").map { type ->
            object : NsdManager.DiscoveryListener {
                override fun onServiceFound(info: NsdServiceInfo) {
                    synchronized(queue) { queue.add(info) }
                    next()
                }
                override fun onServiceLost(info: NsdServiceInfo) = Unit
                override fun onDiscoveryStarted(type: String) = Unit
                override fun onDiscoveryStopped(type: String) = Unit
                override fun onStartDiscoveryFailed(type: String, errorCode: Int) = Unit
                override fun onStopDiscoveryFailed(type: String, errorCode: Int) = Unit
            }.also { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, it) }
        }
        awaitClose {
            listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
            lock?.release()
        }
    }

    private companion object {
        const val FIRE_TV = "_amzn-wplay"
    }
}
