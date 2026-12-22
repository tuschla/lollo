package app.milestone.qa

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.milestone.BlockSection
import app.milestone.BlockView
import app.milestone.DayTraceView
import app.milestone.DistanceUnit
import app.milestone.HistoryDestination
import app.milestone.JvmDefaultsRule
import app.milestone.LiftResultView
import app.milestone.MilestoneTheme
import app.milestone.PlannedSessionView
import app.milestone.R
import app.milestone.RunResultView
import app.milestone.SessionStatus
import app.milestone.SessionType
import app.milestone.TraceKind
import app.milestone.ViewModel
import app.milestone.WeekTraceView
import app.milestone.WorkKind
import app.milestone.WorkView
import app.milestone.AppClock
import app.milestone.blockMarks
import app.milestone.groupLiftSessions
import app.milestone.loggedWeeks
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The training block, or the last weeks, at the top of History: which marks a day has,
 *  what a row says and what a tap opens. */
@RunWith(RobolectricTestRunner::class)
class HistoryBlockTest {

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val jvmDefaults = JvmDefaultsRule()

    private val utc = kotlinx.datetime.TimeZone.UTC

    @Before
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.US)
    }

    /** 2024-10-07, a Monday. */
    private val monday = 20_003L

    private fun set(day: Long, i: Int = 0) =
        LiftResultView(exercise = "Squat", weight_kg = 100.0, reps = 5, observed_at = day * 86_400 + 64_800 + i * 180, entry_id = day * 100 + i)

    private fun run(day: Long, km: Double, hour: Int = 7) =
        RunResultView(distance_km = km, duration_min = 30.0, started_at = day * 86_400 + hour * 3600L, observed_at = day * 86_400 + hour * 3600L + 1800, entry_id = day * 100 + 50 + hour)

    private fun lift(sets: Int) = WorkView(WorkKind.Lift, sets = sets, label = "$sets sets")

    private fun planned(type: SessionType, status: SessionStatus) = PlannedSessionView(session_type = type, title = "Heavy day", status = status)

    @Test
    fun loggedWeeks_holdOneEntryPerKindAndDay_oldestWeekFirst() {
        val lifts = (0 until 20).map { set(monday, it) }
        val runs = listOf(run(monday, 5.0), run(monday, 3.0, hour = 12), run(monday - 7, 10.0), run(monday - 70, 9.0))
        val weeks = loggedWeeks(groupLiftSessions(lifts, utc), runs, monday + 2, utc, DistanceUnit.Km)
        assertEquals((5 downTo 0).map { monday - 7 * it }, weeks.map { it.monday_epoch_day })
        assertEquals(listOf("", "", "", "", "10 km", "8 km"), weeks.map { it.done_label })
        val today = weeks.last().days[0].done
        assertEquals(listOf(WorkKind.Lift to 20, WorkKind.Run to 0), today.map { it.kind to it.sets })
        assertEquals(8.0, today[1].km, 0.0)
        assertTrue(weeks.last().current && weeks.count { it.current } == 1)
        assertTrue("nothing in the six weeks: no rows", loggedWeeks(emptyList(), runs.takeLast(1), monday, utc, DistanceUnit.Km).isEmpty())
    }

    @Test
    fun aDayHasItsDoneWorkAndOnlyTheSessionStillOpen() {
        fun day(d: Int, planned: PlannedSessionView?, vararg done: WorkView) = DayTraceView(monday + d, planned, done.toList())
        val week = WeekTraceView(
            monday_epoch_day = monday, number = 1, attempts = 1, current = true,
            days = listOf(
                day(0, planned(SessionType.LiftMaxEffort, SessionStatus.Done), lift(16)),
                // Finished on another day: no outline is left behind.
                day(1, planned(SessionType.LiftMaxEffort, SessionStatus.Done)),
                // A run logged where a lift is planned.
                day(2, planned(SessionType.LiftMaxEffort, SessionStatus.Planned), WorkView(WorkKind.Run, km = 4.0)),
                day(3, planned(SessionType.LiftMaxEffort, SessionStatus.Partial), lift(8)),
                day(4, planned(SessionType.RunEasy, SessionStatus.Planned)),
                day(5, null), day(6, null),
            ),
        )
        val marks = blockMarks(listOf(week)).single().map { d -> d.map { Triple(it.kind, it.done, if (it.done) it.size else 0f) } }
        assertEquals(
            listOf(
                listOf(Triple(TraceKind.Lift, true, 1f)),
                emptyList(),
                listOf(Triple(TraceKind.Run, true, 1f), Triple(TraceKind.Lift, false, 0f)),
                listOf(Triple(TraceKind.Lift, true, 0.5f)),
                listOf(Triple(TraceKind.Run, false, 0f)),
                emptyList(), emptyList(),
            ),
            marks,
        )
    }

    @Test
    fun aLongBlockOpensOnTheWeeksAroundThisOne() {
        val weeks = (1..16).map { n ->
            WeekTraceView(
                monday_epoch_day = monday + 7L * (n - 10), number = n, attempts = if (n <= 10) 1 else 0, current = n == 10,
                days = (0..6).map { DayTraceView(monday + 7L * (n - 10) + it) },
            )
        }
        rule.setContent { MilestoneTheme { BlockSection(BlockView(10, 16, weeks), emptyList(), DistanceUnit.Km) {} } }
        fun rows() = (1..16).filter { rule.onAllNodes(hasContentDescription("Week of", substring = true)).fetchSemanticsNodes().isNotEmpty() && shown(it) }
        assertEquals((8..13).toList(), rows())
        rule.onNodeWithText(str(R.string.history_block_show_all, 16)).performClick()
        assertEquals((1..16).toList(), rows())
    }

    /** Whether the row of block week [n] is on screen, by its Monday. */
    private fun shown(n: Int): Boolean {
        val date = java.time.LocalDate.ofEpochDay(monday + 7L * (n - 10)).format(java.time.format.DateTimeFormatter.ofPattern("MMM d", Locale.US))
        return rule.onAllNodes(hasContentDescription("Week of $date:", substring = true)).fetchSemanticsNodes().isNotEmpty()
    }

    /** Without a plan History shows the last weeks, no outline and no word of a plan; a
     *  day's action opens the run logged on it. */
    @Test
    fun withoutAPlan_theLastWeeksOpenTheirDays() {
        val today = AppClock.nowSec() / 86_400
        rule.setContent { MilestoneTheme { HistoryDestination(model = ViewModel(runs = listOf(run(today - 7, 5.0)))) } }
        rule.waitForIdle()
        rule.onAllNodesWithText(str(R.string.history_weeks_title, 6)).assertCountEquals(1)
        rule.onAllNodesWithText(str(R.string.trace_block_caption)).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.trace_block_caption_done)).assertCountEquals(1)
        val row = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and hasContentDescription("3.1 miles", substring = true))
        val node = row.fetchSemanticsNode()
        assertTrue(node.config[SemanticsProperties.ContentDescription].single().startsWith("Week of "))
        val open = node.config[SemanticsActions.CustomActions].single()
        rule.runOnIdle { open.action() }
        rule.waitForNode(androidx.compose.ui.test.hasTestTag("run-delete"))
    }
}
