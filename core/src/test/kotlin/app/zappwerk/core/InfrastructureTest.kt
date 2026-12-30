package app.zappwerk.core

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InfrastructureTest {
    private fun run(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000, block) }

    @Test fun magicPacket() {
        val p = WakeOnLan.packet("AA-bb:cc:dd:ee:0F")!!
        assertEquals(102, p.size)
        assertArrayEquals("ffffffffffffaabbccddee0f".hexToBytes(), p.copyOf(12))
        assertNull(WakeOnLan.packet("none"))
    }

    @Test fun ssdpReportsEachHostOnce() = run {
        val server = DatagramSocket(0)
        thread(isDaemon = true) {
            val packet = DatagramPacket(ByteArray(2000), 2000)
            while (true) {
                server.receive(packet)
                val reply = "HTTP/1.1 200 OK\r\nLocation: http://127.0.0.1:1/d.xml\r\n\r\n".toByteArray()
                server.send(DatagramPacket(reply, reply.size, packet.socketAddress))
            }
        }
        val found = Discovery.ssdp(1000, InetSocketAddress("127.0.0.1", server.localPort)).toList()
        assertEquals(listOf(Candidate("127.0.0.1", "http://127.0.0.1:1/d.xml")), found)
    }

    @Test fun identifiesEachSystem() = run {
        val none = Ports(1, 1, 1, 1, listOf(1))
        val here = Candidate("127.0.0.1")
        val roku = fakeTv { respond(body = "<device-info><user-device-name>Bad &amp; Flur</user-device-name><serial-number>S1</serial-number></device-info>") }
        assertEquals("Bad & Flur", Discovery.identify(here, none.copy(roku = roku.port))!!.name)
        val samsung = fakeTv { respond(body = """{"device":{"name":"[TV] Wohnzimmer","id":"u1"}}""") }
        val s = Discovery.identify(here, none.copy(samsung = samsung.port))!!
        assertEquals("Wohnzimmer" to "SAMSUNG:u1", s.name to s.id)
        val fire = fakeTv { respond(body = "<service><name>FireTVRemote</name></service>") }
        assertEquals(Brand.FIRE_TV, Discovery.identify(here, none.copy(fireDial = fire.port))!!.brand)
        ServerSocket(0).use { open ->
            assertEquals(Brand.ANDROID_TV, Discovery.identify(here, none.copy(androidTv = open.localPort))!!.brand)
            assertEquals(Brand.LG, Discovery.identify(here, none.copy(lg = listOf(open.localPort, 1)))!!.brand)
        }
        assertNull(Discovery.identify(here, none))
    }

    private class ScriptedClient(val fail: TvException? = null, val sent: MutableList<Key>) : TvClient {
        override val keys = Key.entries.toSet()
        override val supportsText = true
        override val apps = emptyList<TvApp>()
        override val alive = MutableStateFlow(false)
        override val mac = "11:22:33:44:55:66"
        override suspend fun connect(prompt: PairingPrompt) { fail?.let { throw it }; alive.value = true }
        override suspend fun send(key: Key) { sent += key; if (key == Key.POWER) alive.value = false }
        override suspend fun sendText(text: String) = Unit
        override suspend fun launch(app: TvApp) = Unit
        override fun close() { alive.value = false }
    }

    @Test fun controllerWakesSleepingTvWithPowerKey() = run {
        val scope = CoroutineScope(Dispatchers.Default)
        val sent = Collections.synchronizedList(mutableListOf<Key>())
        val macs = Collections.synchronizedList(mutableListOf<String>())
        var tvIsOn = true
        val c = RemoteController(
            scope,
            { ScriptedClient(if (tvIsOn) null else TvException.Unreachable(), sent) },
            onMacLearned = { _, mac -> macs += mac },
            wake = { _, _ -> tvIsOn = true },
            wakeIntervalMs = 10,
        )
        val device = TvDevice("1", Brand.LG, "TV", "h")
        c.connect(device)
        c.status.first { it is Status.Connected }
        while (macs.isEmpty()) kotlinx.coroutines.delay(5)
        tvIsOn = false
        c.press(Key.POWER)
        c.status.first { it is Status.Failed }
        assertEquals("11:22:33:44:55:66", macs.single())
        c.press(Key.POWER)
        c.status.first { it is Status.Connected }
        c.press(Key.UP)
        while (Key.UP !in sent) kotlinx.coroutines.delay(5)
        assertTrue(sent.first() == Key.POWER)
        scope.cancel()
    }
}
