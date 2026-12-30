package app.zappwerk.remote

import android.view.KeyEvent
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 36], qualifiers = "de-w400dp-h780dp-xhdpi")
class AppFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = rule.waitUntil(5000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun demoFromFirstStart() {
        rule.onNodeWithText("Ohne Fernseher ausprobieren").performClick()
        waitFor("Verbunden")
        rule.onNodeWithContentDescription("OK").performClick()
        waitFor("OK")
        rule.runOnUiThread { assertTrue(rule.activity.onKeyDown(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP))) }
        waitFor("VOLUME UP")
        rule.onNodeWithContentDescription("Deine Fernseher").performClick()
        waitFor("Demo-Fernseher")
        rule.onNodeWithContentDescription("Einstellungen").performClick()
        waitFor("Datenschutz")
    }

    @Test fun storeSurvivesRestart() {
        val file = File(rule.activity.filesDir, "t.json")
        val first = Store(file)
        first.secretsFor("tv")["token"] = "42"
        val identity = first.identity().encode()
        first.settings()
        val second = Store(file)
        assertEquals("42", second.secretsFor("tv")["token"])
        assertEquals(identity, second.identity().encode())
        second.forgetSecrets("tv")
        assertEquals(null, Store(file).secretsFor("tv")["token"])
        file.writeText("broken")
        assertNotNull(Store(file).saved.value)
    }

    private fun Store.settings() = update { it.copy(settings = it.settings.copy(haptics = false)) }
}
