package app.zappwerk.core

import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ClientsTest {
    private val received = LinkedBlockingQueue<String>()
    private fun next() = checkNotNull(received.poll(5, TimeUnit.SECONDS)) { "TV received nothing" }
    private fun run(block: suspend () -> Unit) = runBlocking { withTimeout(30_000) { block() } }

    private suspend inline fun <reified T : Throwable> expect(block: () -> Unit): T {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return t
            throw t
        }
        fail("Expected ${T::class.simpleName}")
        error("unreachable")
    }

    private fun socket(onOpen: (WebSocket) -> Unit = {}, onText: (WebSocket, String) -> Unit) =
        MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = onOpen(webSocket)
            override fun onMessage(webSocket: WebSocket, text: String) = onText(webSocket, text)
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
        }).build()

    // --- Samsung ---

    private fun samsungRest() = fakeTv { r ->
        received += "${r.method} ${r.url.encodedPath}"
        when (r.url.encodedPath) {
            "/api/v2/" -> respond(body = """{"device":{"name":"[TV] Wohnzimmer","TokenAuthSupport":"true","wifiMac":"aa:bb:cc:dd:ee:ff","id":"uuid:1","modelName":"QE55"}}""")
            "/api/v2/applications/11101200001" -> respond(body = "true")
            else -> respond(404, "{}")
        }
    }

    @Test fun samsungPairsStoresTokenAndSendsKeys() = run {
        val rest = samsungRest()
        val urls = LinkedBlockingQueue<String>()
        val wss = fakeTv(tvCertificate()) { r ->
            urls += r.url.toString()
            socket({ it.send("""{"event":"ms.channel.connect","data":{"token":"12345678"}}""") }) { _, t -> received += t }
        }
        val secrets = MemorySecrets()
        val prompt = TestPrompt()
        val c = SamsungClient("127.0.0.1", secrets, "Zappwerk", rest.port, wss.port)
        c.connect(prompt)
        assertEquals(1, prompt.confirmations)
        assertEquals("12345678", secrets["samsung_token"])
        assertEquals("aa:bb:cc:dd:ee:ff", c.mac)
        assertEquals("GET /api/v2/", next())
        c.send(Key.VOLUME_UP)
        val msg = json.parseToJsonElement(next()).jsonObject
        assertEquals("ms.remote.control", msg.str("method"))
        assertEquals("KEY_VOLUP", msg.obj("params").str("DataOfCmd"))
        c.send(Key.NUM_7)
        assertTrue("KEY_7" in next())
        c.sendText("Grüße")
        next() // announcement
        val typed = json.parseToJsonElement(next()).obj("params")
        assertEquals("Grüße", String(Base64.getDecoder().decode(typed.str("Cmd"))))
        // Falls back to the app ID of older models.
        c.launch(c.apps.first { it.name == "Netflix" })
        assertEquals("POST /api/v2/applications/3201907018807", next())
        assertEquals("POST /api/v2/applications/11101200001", next())
        c.close()

        val again = SamsungClient("127.0.0.1", secrets, "Zappwerk", rest.port, wss.port)
        val quiet = TestPrompt()
        again.connect(quiet)
        assertEquals(0, quiet.confirmations)
        assertFalse("token" in urls.poll()!!)
        assertTrue(urls.poll()!!.endsWith("&token=12345678"))
        again.close()
    }

    @Test fun samsungRejection() = run {
        val rest = samsungRest()
        val wss = fakeTv(tvCertificate()) { socket({ it.send("""{"event":"ms.channel.unauthorized"}""") }) { _, _ -> } }
        expect<TvException.PairingRejected> {
            SamsungClient("127.0.0.1", MemorySecrets(), "Z", rest.port, wss.port).connect(TestPrompt())
        }
    }

    @Test fun changedCertificateIsRefused() = run {
        val rest = samsungRest()
        val secrets = MemorySecrets()
        val greet = { ws: WebSocket -> ws.send("""{"event":"ms.channel.connect","data":{"token":"1"}}"""); Unit }
        val real = fakeTv(tvCertificate()) { socket(greet) { _, _ -> } }
        SamsungClient("127.0.0.1", secrets, "Z", rest.port, real.port).apply { connect(TestPrompt()); close() }
        val impostor = fakeTv(tvCertificate()) { socket(greet) { _, t -> received += t } }
        expect<TvException.IdentityChanged> {
            SamsungClient("127.0.0.1", secrets, "Z", rest.port, impostor.port).connect(TestPrompt())
        }
        assertEquals(0, impostor.requestCount)
    }

    // --- LG ---

    private fun lgTv(secure: Boolean) = fakeTv(if (secure) tvCertificate() else null) { r ->
        if (r.url.encodedPath == "/pointer") {
            socket { _, t -> received += t }
        } else {
            socket { ws, t ->
                val m = json.parseToJsonElement(t).jsonObject
                val id = m.str("id")
                when (m.str("uri") ?: m.str("type")) {
                    "register" -> {
                        if (m.obj("payload").str("client-key") == null) {
                            ws.send("""{"type":"response","id":"$id","payload":{"pairingType":"PROMPT","returnValue":true}}""")
                        }
                        ws.send("""{"type":"registered","id":"$id","payload":{"client-key":"abc"}}""")
                    }
                    "ssap://com.webos.service.networkinput/getPointerInputSocket" -> {
                        val scheme = if (secure) "wss" else "ws"
                        ws.send("""{"type":"response","id":"$id","payload":{"socketPath":"$scheme://10.9.9.9:${r.url.port}/pointer"}}""")
                    }
                    "ssap://com.webos.service.connectionmanager/getinfo" ->
                        ws.send("""{"type":"response","id":"$id","payload":{"wiredInfo":{"macAddress":"11:22:33:44:55:66"}}}""")
                    "ssap://com.webos.applicationManager/listLaunchPoints" ->
                        ws.send("""{"type":"response","id":"$id","payload":{"launchPoints":[{"id":"zdf","title":"ZDF"},{"id":"netflix","title":"Netflix"}]}}""")
                    else -> {
                        received += t
                        ws.send("""{"type":"response","id":"$id","payload":{"returnValue":true}}""")
                    }
                }
            }
        }
    }

    @Test fun lgPairsAndUsesPointerSocket() = run {
        val tv = lgTv(secure = true)
        val secrets = MemorySecrets()
        val prompt = TestPrompt()
        val c = LgClient("127.0.0.1", secrets, plainPort = 1, securePort = tv.port)
        c.connect(prompt)
        assertEquals(1, prompt.confirmations)
        assertEquals("abc", secrets["lg_client_key"])
        c.send(Key.OK)
        assertEquals("type:button\nname:ENTER\n\n", next())
        c.send(Key.POWER)
        assertTrue("ssap://system/turnOff" in next())
        c.sendText("hallo")
        assertTrue("\"text\":\"hallo\"" in next())
        while (c.apps.size != 2) kotlinx.coroutines.delay(20)
        assertEquals(listOf("Netflix", "ZDF"), c.apps.map { it.name })
        assertEquals("11:22:33:44:55:66", c.mac)
        c.close()
        val quiet = TestPrompt()
        LgClient("127.0.0.1", secrets, 1, tv.port).apply { connect(quiet); close() }
        assertEquals(0, quiet.confirmations)
    }

    @Test fun lgFallsBackToPlainPortOnOldTvs() = run {
        val tv = lgTv(secure = false)
        val c = LgClient("127.0.0.1", MemorySecrets(), plainPort = tv.port, securePort = 1)
        c.connect(TestPrompt())
        c.send(Key.NUM_3)
        assertEquals("type:button\nname:3\n\n", next())
        c.close()
        // A TV known by its certificate must not be reached without encryption.
        val pinned = MemorySecrets().apply { this["tls_pin"] = "x" }
        expect<TvException.Unreachable> { LgClient("127.0.0.1", pinned, tv.port, 1).connect(TestPrompt()) }
    }

    // --- Roku ---

    private fun roku(isTv: Boolean, code: Int = 200) = fakeTv { r ->
        when (r.url.encodedPath) {
            "/query/device-info" -> respond(code, "<device-info><is-tv>$isTv</is-tv><user-device-name>K&amp;uuml;che</user-device-name><serial-number>S1</serial-number></device-info>")
            "/query/apps" -> respond(body = """<apps><app id="999" subtype="ndka" type="appl" version="1.0">Arte</app><app id="12" type="appl">Netflix</app></apps>""")
            else -> { received += "${r.method} ${r.url.encodedPath}"; respond() }
        }
    }

    @Test fun rokuKeysTextAndApps() = run {
        val c = RokuClient("127.0.0.1", roku(isTv = true).port)
        c.connect(TestPrompt())
        assertTrue(Key.VOLUME_UP in c.keys)
        assertEquals(listOf("Netflix", "Arte"), c.apps.map { it.name })
        c.send(Key.OK)
        assertEquals("POST /keypress/Select", next())
        c.sendText("a ü")
        assertEquals("POST /keypress/Lit_a", next())
        assertEquals("POST /keypress/Lit_%20", next())
        assertEquals("POST /keypress/Lit_%C3%BC", next())
        c.launch(c.apps[0])
        assertEquals("POST /launch/12", next())
        c.close()
    }

    @Test fun rokuStickHasNoVolumeAndRefusalIsExplained() = run {
        val c = RokuClient("127.0.0.1", roku(isTv = false).port)
        c.connect(TestPrompt())
        assertFalse(Key.VOLUME_UP in c.keys)
        expect<TvException.RemoteDisabled> { RokuClient("127.0.0.1", roku(true, 403).port).connect(TestPrompt()) }
    }

    // --- Fire TV ---

    @Test fun fireTvPairsAfterWrongPin() = run {
        val dial = fakeTv { respond(201) }
        val tv = fakeTv(tvCertificate()) { r ->
            val body = r.body?.utf8().orEmpty()
            val authorised = r.headers["X-Client-Token"] == "tok"
            when (val p = r.url.encodedPath) {
                "/v1/FireTV/pin/display" -> respond()
                "/v1/FireTV/pin/verify" -> respond(body = if ("1234" in body) """{"description":"tok"}""" else """{"description":""}""")
                "/v1/FireTV/status" -> respond(if (authorised) 200 else 401)
                "/v1/FireTV/keyboard" -> respond(404)
                else -> {
                    received += "$p?${r.url.query} $body ${r.headers["Content-Type"]}"
                    respond(if (!authorised) 401 else if ("backward" in body) 400 else 200)
                }
            }
        }
        val secrets = MemorySecrets()
        val prompt = TestPrompt({ "0000" }, { "1234" })
        val c = FireTvClient("127.0.0.1", secrets, "Zappwerk", tv.port, dial.port, 0)
        c.connect(prompt)
        assertEquals(listOf(false, true), prompt.wrongFlags)
        assertFalse(Key.VOLUME_UP in c.keys)
        c.send(Key.UP)
        assertTrue(next().startsWith("/v1/FireTV?action=dpad_up "))
        c.send(Key.REWIND)
        val scan = next()
        assertTrue(scan, "backward" in scan && scan.endsWith("application/json; charset=utf-8"))
        assertTrue("\"back\"" in next())
        c.sendText("x")
        assertTrue(next().startsWith("/v1/FireTV/text"))
        c.launch(c.apps[0])
        assertTrue(next().startsWith("/v1/FireTV/app/com.netflix.ninja"))
        // A forgotten token leads back to pairing.
        secrets["fire_token"] = "old"
        expect<TvException.PairingRejected> { c.send(Key.UP) }
        assertNull(secrets["fire_token"])
        assertFalse(c.alive.value)
    }

    // --- Android TV ---

    @Test fun androidTvPairsOverMutualTls() = run {
        FakeAndroidTv().use { tv ->
            val secrets = MemorySecrets()
            val identity = ClientIdentity.decode(ClientIdentity.create("Zappwerk").encode())
            fun client() = AndroidTvClient("127.0.0.1", secrets, identity, "Zappwerk", tv.remotePort, tv.pairingPort)
            val prompt = TestPrompt({ "000000".let { if (tv.code.startsWith("00")) "010000" else it } }, { tv.code.uppercase() })
            val c = client()
            c.connect(prompt)
            assertEquals(1, prompt.wrongFlags.count { it })
            assertEquals(615, tv.next().message(1)!!.int(1))
            assertEquals(615, tv.next().message(2)!!.int(1))
            assertEquals(42, tv.next().message(9)!!.int(1))
            c.send(Key.NUM_9)
            assertEquals(16, tv.next().message(10)!!.int(1))
            c.sendText("für")
            val edit = tv.next().message(21)!!
            assertEquals(5, edit.int(1))
            assertEquals(7, edit.int(2))
            assertEquals("für", edit.message(3)!!.message(2)!!.string(3))
            c.launch(c.apps[1])
            assertEquals("https://www.youtube.com", tv.next().message(90)!!.string(1))
            c.close()
            client().apply { connect(TestPrompt()); close() }
        }
    }

    @Test fun lostConnectionIsNoticed() = run {
        val rest = samsungRest()
        val wss = fakeTv(tvCertificate()) {
            socket({ it.send("""{"event":"ms.channel.connect","data":{"token":"1"}}""") }) { ws, _ -> ws.close(1001, "off") }
        }
        val c = SamsungClient("127.0.0.1", MemorySecrets(), "Z", rest.port, wss.port)
        c.connect(TestPrompt())
        c.send(Key.POWER)
        c.alive.first { !it }
        expect<TvException.Unreachable> { c.send(Key.UP) }
    }
}
