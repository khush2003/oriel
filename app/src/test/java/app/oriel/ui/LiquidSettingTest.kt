package app.oriel.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.oriel.TestApp
import app.oriel.data.SettingsState
import app.oriel.data.ThemeMode
import app.oriel.ui.theme.LocalLiquidMotion
import app.oriel.ui.theme.OrielTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The Liquid motion setting: on by default, never under Reduce motion. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestApp::class, sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class LiquidSettingTest {
    @get:Rule
    val rule = createComposeRule()

    @Test fun onForANewInstall() = assertTrue(SettingsState().liquidMotion)

    @Test fun outsideTheThemeItsOff() {
        var seen: Boolean? = null
        rule.setContent { seen = LocalLiquidMotion.current }
        rule.waitForIdle()
        assertEquals(false, seen)
    }

    private fun provided(liquidMotion: Boolean, reduceAnimation: Boolean): Boolean {
        var seen: Boolean? = null
        rule.setContent { OrielTheme(ThemeMode.DARK, reduceAnimation = reduceAnimation, liquidMotion = liquidMotion) { seen = LocalLiquidMotion.current } }
        rule.waitForIdle()
        return seen!!
    }

    @Test fun onWhenTurnedOn() = assertTrue(provided(liquidMotion = true, reduceAnimation = false))
    @Test fun offWhenOff() = assertFalse(provided(liquidMotion = false, reduceAnimation = false))
    @Test fun offUnderReduceMotion() = assertFalse(provided(liquidMotion = true, reduceAnimation = true))
}
