package app.zappwerk.remote

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import app.zappwerk.core.AppCatalog
import app.zappwerk.core.Brand
import app.zappwerk.core.Key
import app.zappwerk.core.Status
import app.zappwerk.core.TvDevice
import app.zappwerk.core.TvException
import app.zappwerk.remote.ui.DevicesScreen
import app.zappwerk.remote.ui.NumberPad
import app.zappwerk.remote.ui.RemoteActions
import app.zappwerk.remote.ui.RemoteScreen
import app.zappwerk.remote.ui.SettingsScreen
import app.zappwerk.remote.ui.UpdateActions
import app.zappwerk.remote.ui.UpdateBar
import app.zappwerk.remote.ui.ZappwerkTheme
import app.zappwerk.remote.ui.isIpv4
import java.io.File
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Checks behaviour and writes a picture of every screen to app/build/screenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, sdk = [36], qualifiers = "de-w400dp-h780dp-xxhdpi")
class UiTest {
    @get:Rule val rule = createComposeRule()

    private val tv = TvDevice("1", Brand.SAMSUNG, "Wohnzimmer", "192.168.178.31", mac = "aa:bb:cc:dd:ee:ff")
    private val all = Status.Connected(Key.entries.toSet(), true, AppCatalog.samsung)
    private val pressed = mutableListOf<Key>()

    private fun show(theme: ThemeMode = ThemeMode.LIGHT, content: @Composable () -> Unit) = rule.setContent {
        ZappwerkTheme(theme) { Surface(color = MaterialTheme.colorScheme.background, content = content) }
    }

    private fun remote(status: Status, settings: Settings = Settings(), device: TvDevice = tv, theme: ThemeMode = ThemeMode.LIGHT, actions: RemoteActions = RemoteActions({ pressed += it })) =
        show(theme) { RemoteScreen(device, status, settings, "", emptyFlow(), actions) }

    private fun shoot(name: String) {
        rule.waitForIdle()
        val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { rule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun remoteSendsKeys() {
        remote(all)
        shoot("1-remote")
        listOf("OK", "Hoch", "Links", "Lauter", "Nächster Sender", "Stumm", "Ein/Aus", "Startseite").forEach {
            rule.onNodeWithContentDescription(it).performClick()
        }
        assertEquals(listOf(Key.OK, Key.UP, Key.LEFT, Key.VOLUME_UP, Key.CHANNEL_UP, Key.MUTE, Key.POWER, Key.HOME), pressed)
    }

    @Test fun heldKeyRepeats() {
        remote(all)
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("Lauter").performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(1000)
        rule.onNodeWithContentDescription("Lauter").performTouchInput { up() }
        rule.mainClock.advanceTimeBy(1000)
        assertTrue("$pressed", pressed.size in 4..6)
    }

    @Test fun darkRemote() { remote(all, theme = ThemeMode.DARK); shoot("2-remote-dark") }

    @Test fun touchpadTurnsSwipesIntoArrows() {
        remote(all, Settings(touchpad = true))
        shoot("3-touchpad")
        val pad = rule.onNodeWithContentDescription("Wischen zum Bewegen, tippen für OK")
        pad.performTouchInput { swipeLeft(startX = centerX, endX = centerX - 60.dp.toPx()) }
        assertEquals(listOf(Key.LEFT), pressed)
        pad.performTouchInput { down(center); up() }
        rule.waitForIdle()
        assertEquals(listOf(Key.LEFT, Key.OK), pressed)
    }

    private val Int.dp get() = androidx.compose.ui.unit.Dp(toFloat())

    @Test fun fireTvExplainsMissingVolume() {
        val keys = setOf(Key.POWER, Key.UP, Key.DOWN, Key.LEFT, Key.RIGHT, Key.OK, Key.BACK, Key.HOME, Key.MENU, Key.PLAY_PAUSE, Key.REWIND, Key.FORWARD)
        remote(Status.Connected(keys, true, AppCatalog.fireTv), device = tv.copy(brand = Brand.FIRE_TV, name = "Schlafzimmer"))
        rule.onNodeWithContentDescription("Lauter").assertDoesNotExist()
        rule.onNodeWithText("keine Lautstärkeregelung", substring = true).assertExists()
        shoot("fire-tv")
    }

    @Test @Config(qualifiers = "de-w780dp-h360dp-xhdpi") fun landscape() { remote(all); shoot("landscape") }
    @Test @Config(qualifiers = "de-w320dp-h533dp-xhdpi") fun smallPhone() { remote(all); shoot("small") }
    @Test @Config(qualifiers = "de-w1000dp-h700dp-mdpi") fun tablet() { remote(all); shoot("tablet") }
    @Test @Config(qualifiers = "de-w400dp-h780dp-xxhdpi", fontScale = 1.6f) fun largeText() { remote(all); shoot("large-text") }

    @Test fun codeEntryAcceptsOnlyWholeHexCodes() {
        var sent = ""
        remote(Status.EnterCode(6, hex = true, previousWasWrong = true), actions = RemoteActions({}, submitCode = { sent = it }))
        rule.onNodeWithText("Koppeln").assertIsNotEnabled()
        rule.onNodeWithText("Code").performTextInput("a1x9f00z")
        rule.onNodeWithText("Koppeln").assertIsEnabled().performClick()
        assertEquals("A19F00", sent)
        shoot("4-code")
    }

    @Test fun confirm() { rule.mainClock.autoAdvance = false; remote(Status.ConfirmOnTv); shoot("confirm") }

    @Test fun unreachableOffersToWake() {
        remote(Status.Failed(TvException.Unreachable()))
        rule.onNodeWithText("Fernseher einschalten").performClick()
        assertEquals(listOf(Key.POWER), pressed)
        shoot("failed")
    }

    private fun devices(saved: List<TvDevice>, search: Search, found: TvDevice? = null, added: (TvDevice) -> Unit = {}) = show {
        DevicesScreen(saved, search, {}, added, {}, {}, { _, _ -> }, {}, { found }, {})
    }

    @Test fun deviceList() {
        devices(
            listOf(tv, TvDevice("2", Brand.LG, "Küche", "192.168.178.40")),
            Search(finished = true, found = listOf(TvDevice("3", Brand.FIRE_TV, "Schlafzimmer", "192.168.178.52"), TvDevice("4", Brand.ANDROID_TV, "Gästezimmer", "192.168.178.60"))),
        )
        shoot("5-devices")
    }

    @Test fun firstStart() { devices(emptyList(), Search()); shoot("first-start") }

    @Test fun ipAddresses() {
        listOf("192.168.178.20", "10.0.0.1", "255.255.255.255").forEach { assertTrue(it, isIpv4(it)) }
        listOf("", "192.168.178", "192.168.178.999", "1.2.3.4.5", "a.b.c.d", "1..2.3").forEach { assertTrue(it, !isIpv4(it)) }
    }

    @Test fun settings() { show { SettingsScreen(Settings(), {}, UpdateState.Current, false, UpdateActions(), {}) }; shoot("settings") }

    @Test fun updateBarInstalls() {
        var tapped = false
        show { UpdateBar(UpdateState.Ready("1.2.0"), ask = true, UpdateActions(install = { tapped = true })) }
        rule.onNodeWithText("Version 1.2.0 ist da").assertExists()
        rule.onNodeWithText("Einspielen").performClick()
        assertTrue(tapped)
    }

    @Test fun updateBarAsksOnce() {
        var later = false
        show { UpdateBar(UpdateState.Current, ask = true, UpdateActions(later = { later = true })) }
        shoot("update-ask")
        rule.onNodeWithText("Nicht jetzt").performClick()
        assertTrue(later)
    }

    @Test fun readsVersionFileOfTheStore() {
        val r = Updater.parse("""{"version":"1.2.0","build":3,"apk":"Zappwerk.apk?v=1.2.0","size":5,"sha256":"ab","neu":["x"]}""")
        assertEquals(Release("1.2.0", 3, "Zappwerk.apk?v=1.2.0", "ab"), r)
    }
    @Test fun numbers() { show { NumberPad(Key.entries.toSet()) { pressed += it } }; rule.onNodeWithText("7").performClick(); assertEquals(listOf(Key.NUM_7), pressed); shoot("numbers") }
}
