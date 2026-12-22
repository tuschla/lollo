package app.milestone.qa

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.milestone.Event
import app.milestone.EventDispatcher
import app.milestone.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * History renders logged training the way it was trained: one row per lifting
 * SESSION (a local day), not one per set, and every distance in the user's own
 * unit. Drives the real app over the real core (see [ScenarioBaselineTest]).
 */
@RunWith(RobolectricTestRunner::class)
class HistorySessionTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
    }

    @After
    fun tearDown() {
        QaHarness.teardown()
        QaHarness.freshProcess()
    }

    @Test
    fun sixSetsOfTwoExercisesOnOneDay_renderAsOneSessionRow() {
        val at = QaHarness.daysAgoAtMidday(1)
        val squats = (0 until 3).map { i ->
            val t = at + i * 180L
            Event.LogSet("Back Squat", 100.0, 5, 8.0, t, t * 1000)
        }
        val bench = (0 until 3).map { i ->
            val t = at + 900L + i * 180L
            Event.LogSet("Bench Press", 70.0, 8, 0.0, t, t * 1000)
        }
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()) + squats + bench)
        rule.launchApp()
        rule.selectTab(str(R.string.main_dest_history))
        // ONE row for the day: its exercises, their count, the sets and the weight.
        val counts = str(R.string.history_row_join, plural(R.plurals.history_exercise_count, 2, 2), plural(R.plurals.history_set_count, 6, 6))
        val face = str(R.string.history_row_join, counts, "3\u202F180 kg")
        rule.scrollToText(face)
        rule.onAllNodesWithText(face).assertCountEquals(1)
        rule.onAllNodesWithText("Back Squat, Bench Press").assertCountEquals(1)

        // Tapping the card opens the session sheet: the day's volume in the subtitle,
        // one card per exercise with a
        // set table of 48dp rows, each openable for edit/delete, and the ActionRows
        // footer's single "Delete session" row.
        val header = counts.replace(", ", " · ")
        rule.onNodeWithText(face).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        val volume = str(R.string.history_session_volume, "3\u202F180", "kg")
        rule.onAllNodesWithText("$header · $volume").assertCountEquals(1)
        rule.onAllNodes(hasContentDescription(str(R.string.history_set_n, 3) + ",", substring = true)).assertCountEquals(2)
        // What the list's folded lines used to say: three sets at each load and reps.
        fun setsOf(kg: Int, reps: Int) = rule.onAllNodesWithTag("lift-set-row").fetchSemanticsNodes().count { row ->
            row.config[SemanticsProperties.ContentDescription].any { "$kg kg" in it.replace('\u00A0', ' ') && Regex("""\b$reps\b""") in it }
        }
        assertEquals("3 × 5 @ 100 kg", 3, setsOf(100, 5))
        assertEquals("3 × 8 @ 70 kg", 3, setsOf(70, 8))
        val rows = rule.onAllNodesWithTag("lift-set-row").fetchSemanticsNodes().map { it.boundsInRoot }
        assertEquals(6, rows.size)
        val rowPx = with(rule.density) { UxInvariants.MIN_TOUCH.toPx() }
        rows.forEach { assertEquals("a set row is 48dp tall", rowPx, it.height, 1.5f) }
        // One column grid across both cards: every row starts and ends at the same x.
        assertTrue("set rows align across cards", rows.all { it.left == rows[0].left && it.right == rows[0].right })
        // Squats carry their logged effort as reps left; bench sets logged none.
        rule.onAllNodes(hasContentDescription(plural(R.plurals.log_reps_left, 2, 2), substring = true)).assertCountEquals(3)
        rule.onAllNodesWithText(str(R.string.history_delete_session)).assertCountEquals(1)
        // Deleting the session always confirms first.
        rule.onNodeWithTag("lift-session-delete").scrollClearOfChrome().performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(str(R.string.history_delete_session_title)).assertCountEquals(1)
    }

    @Test
    fun setDetail_showsTheSetLargeWithItsFactsAndConfirmsDelete() {
        val t = QaHarness.daysAgoAtMidday(1)
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), Event.LogSet("Deadlift", 100.0, 5, 8.0, t, t * 1000)))
        rule.launchApp()
        rule.selectTab(str(R.string.main_dest_history))
        val face = str(
            R.string.history_row_join,
            str(R.string.history_row_join, plural(R.plurals.history_exercise_count, 1, 1), plural(R.plurals.history_set_count, 1, 1)), "500 kg",
        )
        rule.scrollToText(face)
        rule.onNodeWithText(face).performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onAllNodesWithTag("lift-set-row")[0].performClick()
        rule.waitForIdle()

        // The set is the sheet's one large figure, its reps left a caption below it.
        val load = str(R.string.log_set_line_reps, str(R.string.log_value_with_unit, "100", "kg"), 5)
        rule.onAllNodesWithText(load).assertCountEquals(1)
        rule.onAllNodesWithText(plural(R.plurals.log_reps_left, 2, 2)).assertCountEquals(1)
        // Key/value facts: the load is a share of the ESTIMATED max.
        rule.onAllNodes(hasText(str(R.string.history_set_e1rm_label)) and !hasTestTag("history-record")).assertCountEquals(1)
        rule.onAllNodesWithText(str(R.string.history_pct_e1rm, 0).substringAfter('0'), substring = true).assertCountEquals(1)
        // No filled slab: Edit and Delete are ActionRows, and Delete confirms first.
        rule.onAllNodesWithText(str(R.string.main_edit)).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.history_edit_set)).assertCountEquals(1)
        rule.onNodeWithTag("set-detail-delete").scrollClearOfChrome().performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(str(R.string.main_delete_set_title)).assertCountEquals(1)
        assertEquals(1, EventDispatcher.model.value!!.lifts.size)
    }

    @Test
    fun jumpToMonth_isOneCalendarIconOnTheFirstMonthHeader() {
        val recent = QaHarness.daysAgoAtMidday(1)
        val older = QaHarness.daysAgoAtMidday(45)
        QaHarness.seedLog(
            ctx,
            listOf(
                QaHarness.strengthProfile(),
                Event.LogSet("Back Squat", 100.0, 5, 8.0, older, older * 1000),
                Event.LogSet("Back Squat", 100.0, 5, 8.0, recent, recent * 1000),
            ),
        )
        rule.launchApp()
        rule.selectTab(str(R.string.main_dest_history))
        rule.scrollToText("500 kg")
        // A 48dp icon button named "Jump to month", never a bold text link; one only.
        val jump = rule.onAllNodesWithTag("history-jump-to-month").fetchSemanticsNodes()
        assertEquals(1, jump.size)
        val px48 = with(rule.density) { UxInvariants.MIN_TOUCH.toPx() }
        assertEquals(px48, jump[0].boundsInRoot.width, 1.5f)
        assertEquals(px48, jump[0].boundsInRoot.height, 1.5f)
        rule.onAllNodes(hasContentDescription(str(R.string.main_jump_to_month))).assertCountEquals(1)
        rule.onAllNodesWithText(str(R.string.main_jump_to_month)).assertCountEquals(0)
        rule.onNodeWithTag("history-jump-to-month").performClick()
        rule.waitForIdle()
        val months = rule.onAllNodes(hasClickAction() and hasText(" 20", substring = true)).fetchSemanticsNodes()
        assertTrue("the picker lists both months", months.size >= 2)
    }

    @Test
    fun milesUser_seesMilesInTheHistoryTileAndChart() {
        QaHarness.legacyDistanceUnit(ctx, app.milestone.DistanceUnit.Mi)
        QaHarness.seedLog(
            ctx,
            listOf(QaHarness.strengthProfile(), QaHarness.loggedRun(QaHarness.daysAgoAtMidday(1))),
        )
        rule.launchApp()
        rule.selectTab(str(R.string.main_dest_history))

        // The week's run distance: 5 km reads as 3.1 mi, never "5.0 km".
        rule.onAllNodesWithText("3.1\u00A0mi").assertCountEquals(1)
        rule.onAllNodesWithText("km", substring = true).assertCountEquals(0)

        // The progress block opens on the 16-week chart (Runs is the default
        // segment: the run is the newest entry); it speaks miles, never kilometers.
        val weekly = hasContentDescription(strPrefix(R.string.history_weekly_desc, 16), substring = true)
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(weekly)
        val spoken = rule.onNode(weekly).fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription].joinToString(" ")
        assertTrue(spoken, spoken.contains("3.1 miles"))
        assertFalse(spoken, spoken.contains("km") || spoken.contains("kilometer"))

        rule.onNode(hasText(str(R.string.history_progress_days, 14)) and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText(str(R.string.history_bars_total, "3.1", "mi")).assertCountEquals(1)

        // A run without HR shows no dead "HR -" row on its card (a retired row, so
        // there is no resource to resolve it from).
        rule.scrollToText(QaHarness.expectedRunDistanceLabel(5.0))
        rule.onAllNodesWithText("HR -", substring = true).assertCountEquals(0)
    }
}
