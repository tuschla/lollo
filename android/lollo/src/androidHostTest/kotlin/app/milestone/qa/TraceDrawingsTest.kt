package app.milestone.qa

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.milestone.AppTheme
import app.milestone.BlockRows
import app.milestone.BlockSession
import app.milestone.BlockWeek
import app.milestone.DarkMode
import app.milestone.JvmDefaultsRule
import app.milestone.LocalReducedMotion
import app.milestone.LolloTheme
import app.milestone.PlateStack
import app.milestone.RestTrace
import app.milestone.RidgeDay
import app.milestone.RidgeSession
import app.milestone.SessionTrace
import app.milestone.TraceExercise
import app.milestone.TraceKind
import app.milestone.WeekRidge
import app.milestone.WeightUnit
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the drawings say to TalkBack and what a tap on them reaches; how they look is
 *  [DesignCatalogTest]'s. */
@RunWith(RobolectricTestRunner::class)
class TraceDrawingsTest {

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val jvmDefaults = JvmDefaultsRule()

    @Before
    fun englishUs() = Locale.setDefault(Locale.US)

    private fun show(rtl: Boolean = false, content: @Composable () -> Unit) = rule.setContent {
        LolloTheme(AppTheme.Rose, DarkMode.Light, dynamicColor = false) {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                Box(Modifier.width(360.dp)) { content() }
            }
        }
    }

    @Test
    fun session_speaksItsSetsAndEachExercise() {
        show { SessionTrace(listOf(TraceExercise("Back squat", 4, 4), TraceExercise("Bench press", 3, 1))) }
        rule.onNodeWithContentDescription("5 of 7 sets done, Back squat 4 of 4, Bench press 1 of 3").assertExists()
    }

    @Test
    fun rest_speaksWhereItLeads_andThatItIsOver() {
        var progress by mutableFloatStateOf(0.99f)
        show { RestTrace(progress, nextSet = 3) }
        rule.onNodeWithContentDescription("Resting before set 3").assertExists()
        progress = 1f
        rule.onNodeWithContentDescription("Rest over, set 3 next").assertExists()
    }

    @Test
    fun plates_speakTheirWeights() {
        show { PlateStack(listOf(20.0, 2.5), WeightUnit.Kg) }
        rule.onNodeWithContentDescription("Per side: 20 · 2.5 kg").assertExists()
    }

    @Test
    fun ridge_dayIsAButton() {
        var opened = -1
        val days = listOf("Mo", "Tu", "We").map { RidgeDay(it, "$it, run", listOf(RidgeSession(TraceKind.Run, 0.5f, "6", "km", done = true))) }
        show { WeekRidge(days) { opened = it } }
        rule.onNodeWithContentDescription("Tu, run").performClick()
        assertEquals(1, opened)
    }

    private val done = listOf(BlockSession(TraceKind.Lift, 1f, done = true))
    private val planned = listOf(BlockSession(TraceKind.Run, 1f, done = false))
    private val week = BlockWeek("Wk 1", "24 km", "Week 1", listOf(done, planned, emptyList(), emptyList(), emptyList(), emptyList(), done))

    /** The grid is one tap surface. Taps along the row reach the done days in the order
     *  they are drawn, Monday from the start edge, and never the planned run between. */
    @Test
    fun block_tapOpensTheDoneDayUnderTheFinger() {
        val opened = mutableListOf<Pair<Int, Int>>()
        var rtl by mutableStateOf(false)
        rule.setContent {
            LolloTheme(AppTheme.Rose, DarkMode.Light, dynamicColor = false) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Box(Modifier.width(360.dp).testTag("block")) { BlockRows(listOf(week)) { w, d -> opened += w to d } }
                }
            }
        }
        for ((direction, days) in listOf(false to listOf(0 to 0, 0 to 6), true to listOf(0 to 6, 0 to 0))) {
            rtl = direction
            rule.waitForIdle()
            opened.clear()
            val block = rule.onNodeWithTag("block").fetchSemanticsNode().boundsInRoot
            val y = rule.onNodeWithContentDescription("Week 1").fetchSemanticsNode().boundsInRoot.center.y - block.top
            for (step in 0 until 36) {
                rule.onNodeWithTag("block").performTouchInput { click(Offset(width * (step + 0.5f) / 36, y)) }
                rule.mainClock.advanceTimeBy(500)
            }
            assertEquals("rtl=$direction", days, opened.distinct())
        }
    }

    @Test
    fun block_offersItsDoneDaysAsActions() {
        val opened = mutableListOf<Pair<Int, Int>>()
        show { BlockRows(listOf(week)) { w, d -> opened += w to d } }
        // The days take taps without a click action, so the accessibility crawl's size check
        // does not see them.
        rule.onNodeWithContentDescription("Week 1").assertHeightIsAtLeast(48.dp)
        val actions = rule.onNodeWithContentDescription("Week 1").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Open Monday", "Open Sunday"), actions.map { it.label })
        rule.runOnIdle { actions.last().action() }
        assertEquals(listOf(0 to 6), opened.toList())
    }

    /** Android's "Remove animations" is the animator duration scale at 0. */
    @Test
    fun reducedMotion_followsTheSystemSetting() {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        fun scale(value: Float) {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, value)
            resolver.notifyChange(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), null)
        }
        scale(1f)
        var reduced = true
        show { reduced = LocalReducedMotion.current }
        rule.waitForIdle()
        assertFalse(reduced)
        scale(0f)
        rule.waitForIdle()
        assertTrue(reduced)
        scale(1f)
    }
}
