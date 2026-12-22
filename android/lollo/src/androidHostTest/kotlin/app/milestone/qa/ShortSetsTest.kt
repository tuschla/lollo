package app.milestone.qa

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import app.milestone.AppTheme
import app.milestone.DarkMode
import app.milestone.JvmDefaultsRule
import app.milestone.LolloTheme
import app.milestone.SessionTrace
import app.milestone.ShortSet
import app.milestone.TraceExercise
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** What a session's line says of a set that counts but missed its reps or its time. */
@RunWith(RobolectricTestRunner::class)
class ShortSetsTest {

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val jvmDefaults = JvmDefaultsRule()

    @Before
    fun englishUs() = Locale.setDefault(Locale.US)

    private fun show(vararg exercises: TraceExercise) = rule.setContent {
        LolloTheme(AppTheme.Rose, DarkMode.Light, dynamicColor = false) {
            Box(Modifier.width(360.dp)) { SessionTrace(exercises.toList()) }
        }
    }

    @Test
    fun aShortSetIsSpokenAfterItsExercise() {
        show(
            TraceExercise("Back squat", 3, 3, listOf(ShortSet(1, 4), ShortSet(2, 1))),
            TraceExercise("Dead hang", 3, 1, listOf(ShortSet(0, 12, seconds = true))),
        )
        rule.onNodeWithContentDescription(
            "4 of 6 sets done, Back squat 3 of 3, set 2 had 4 reps, under the plan, set 3 had 1 rep, under the plan, " +
                "Dead hang 1 of 3, set 1 had 12 seconds, under the plan",
        ).assertExists()
    }

    /** Past twenty sets the line has a bar per exercise; it says the same. */
    @Test
    fun aShortSetOfALongSessionIsSpokenToo() {
        show(TraceExercise("Leg press", 12, 12), TraceExercise("Leg curl", 12, 1, listOf(ShortSet(0, 7))))
        rule.onNode(hasContentDescription("Leg curl 1 of 12, set 1 had 7 reps, under the plan", substring = true)).assertExists()
    }

    /** At a large font the reps need more room than there is over the line. */
    @Test
    fun atALargeFontTheRepsTakeTheirOwnHeight() {
        RuntimeEnvironment.setFontScale(2f)
        try {
            rule.setContent {
                LolloTheme(AppTheme.Rose, DarkMode.Light, dynamicColor = false) {
                    Column(Modifier.width(360.dp)) {
                        SessionTrace(listOf(TraceExercise("Row", 3, 1)))
                        SessionTrace(listOf(TraceExercise("Row", 3, 1, listOf(ShortSet(0, 7)))))
                    }
                }
            }
            val plain = rule.onNodeWithContentDescription("1 of 3 sets done, Row 1 of 3").getBoundsInRoot()
            val short = rule.onNode(hasContentDescription("under the plan", substring = true)).getBoundsInRoot()
            assertTrue("$short over $plain", short.bottom - short.top > plain.bottom - plain.top)
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }
}
