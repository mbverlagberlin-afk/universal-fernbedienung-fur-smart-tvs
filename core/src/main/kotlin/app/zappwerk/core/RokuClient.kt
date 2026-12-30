package app.zappwerk.core

import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Roku players and Roku TVs, using Roku's documented External Control Protocol. */
class RokuClient(host: String, port: Int = 8060) : TvClient {
    private val base = "http://${urlHost(host)}:$port"
    private val http = httpClient()
    private val _alive = MutableStateFlow(false)
    override val alive: StateFlow<Boolean> = _alive
    override var keys: Set<Key> = CODES.keys
        private set
    override val supportsText = true
    override var apps = AppCatalog.roku
        private set
    override var mac: String? = null
        private set

    override suspend fun connect(prompt: PairingPrompt) {
        try {
            val info = http.get("$base/query/device-info")
            if (info.code == 401 || info.code == 403) throw TvException.RemoteDisabled()
            if (!info.ok) throw TvException.Unreachable()
            mac = xmlValue(info.body, "ethernet-mac") ?: xmlValue(info.body, "wifi-mac")
            // Volume, channel and power only exist on TVs, not on sticks and boxes.
            keys = if (xmlValue(info.body, "is-tv") == "true") CODES.keys else CODES.keys - TV_ONLY
            // The app list is optional: with "limited" mobile control the TV refuses it.
            val list = http.get("$base/query/apps")
            if (list.ok) {
                val installed = APP.findAll(list.body)
                    .map { TvApp(unescapeXml(it.groupValues[2]), listOf(it.groupValues[1])) }.toList()
                if (installed.isNotEmpty()) apps = AppCatalog.sortKnownFirst(installed, AppCatalog.roku)
            }
            _alive.value = true
        } catch (e: IOException) {
            throw e.toTvException()
        }
    }

    private suspend fun command(path: String) {
        val result = try {
            http.post("$base/$path")
        } catch (e: IOException) {
            _alive.value = false
            throw e.toTvException()
        }
        if (result.code == 401 || result.code == 403) throw TvException.RemoteDisabled()
        if (!result.ok) throw TvException.CommandFailed("HTTP ${result.code}")
    }

    override suspend fun send(key: Key) {
        command("keypress/${CODES[key] ?: return}")
    }

    override suspend fun sendText(text: String) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val char = String(Character.toChars(cp))
            command("keypress/Lit_" + java.net.URLEncoder.encode(char, "UTF-8").replace("+", "%20"))
            i += Character.charCount(cp)
        }
    }

    override suspend fun launch(app: TvApp) = command("launch/${app.ids.first()}")

    override fun close() {
        _alive.value = false
        http.shutdown()
    }

    private companion object {
        val APP = Regex("""<app\s[^>]*?id="([^"]+)"[^>]*>([^<]+)</app>""")
        val TV_ONLY = setOf(
            Key.POWER, Key.VOLUME_UP, Key.VOLUME_DOWN, Key.MUTE, Key.CHANNEL_UP, Key.CHANNEL_DOWN, Key.SOURCE,
        )
        val CODES = mapOf(
            Key.POWER to "Power", Key.UP to "Up", Key.DOWN to "Down", Key.LEFT to "Left", Key.RIGHT to "Right",
            Key.OK to "Select", Key.BACK to "Back", Key.HOME to "Home", Key.MENU to "Info", Key.INFO to "Info",
            Key.VOLUME_UP to "VolumeUp", Key.VOLUME_DOWN to "VolumeDown", Key.MUTE to "VolumeMute",
            Key.CHANNEL_UP to "ChannelUp", Key.CHANNEL_DOWN to "ChannelDown", Key.PLAY_PAUSE to "Play",
            Key.REWIND to "Rev", Key.FORWARD to "Fwd", Key.SOURCE to "InputTuner",
        )
    }
}

internal fun xmlValue(xml: String, tag: String): String? =
    Regex("<$tag>([^<]*)</$tag>").find(xml)?.groupValues?.get(1)?.trim()?.ifEmpty { null }?.let(::unescapeXml)

internal fun unescapeXml(s: String): String = s.replace("&lt;", "<").replace("&gt;", ">")
    .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")
