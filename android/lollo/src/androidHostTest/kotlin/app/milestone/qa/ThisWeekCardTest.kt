package app.milestone.qa

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.milestone.ActivePainView
import app.milestone.PainArea
import app.milestone.PainDetail
import app.milestone.ItemStatus
import app.milestone.MesoPhase
import app.milestone.MilestoneTheme
import app.milestone.JvmDefaultsRule
import app.milestone.R
import app.milestone.ConsistencyView
import app.milestone.GuidanceView
import app.milestone.MuscleVolumeView
import app.milestone.PrescriptionView
import app.milestone.ProgramSummaryView
import app.milestone.ReadinessSignal
import app.milestone.ReadinessSignalView
import app.milestone.SessionPlanView
import app.milestone.SessionStatus
import app.milestone.SessionType
import app.milestone.WeekSection
import app.milestone.DayTraceView
import app.milestone.PlannedSessionView
import app.milestone.WeekTraceView
import app.milestone.WorkKind
import app.milestone.WorkView
import app.milestone.SessionDiscipline
import app.milestone.TodayActions
import app.milestone.TodayDestination
import app.milestone.ViewModel
import app.milestone.WeekActions
import app.milestone.WeightUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The week on Today: seven days on one line; what a mark leaves out
 *  (a partly done day) is stated in words in the day's preview. */
@RunWith(RobolectricTestRunner::class)
class ThisWeekCardTest {

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val jvmDefaults = JvmDefaultsRule()

    @Test
    fun aPartlyDoneDaySaysSoInItsPreview() {
        java.util.Locale.setDefault(java.util.Locale.US)
        val monday = java.time.LocalDate.of(2026, 9, 21).toEpochDay()
        val statuses = listOf(SessionStatus.Done, SessionStatus.Partial, SessionStatus.Missed, SessionStatus.Next, SessionStatus.Planned, SessionStatus.Rest, SessionStatus.Planned)
        val week = statuses.mapIndexed { i, status ->
            SessionPlanView(epoch_day = monday + i, title = "Day $i", session_type = if (status == SessionStatus.Rest) SessionType.Rest else SessionType.LiftMaxEffort, status = status)
        }
        var selected by mutableStateOf(-1L)
        rule.setContent {
            MilestoneTheme {
                WeekSection(
                    trace = traceOf(week), consistency = null,
                    week = week,
                    today = monday + 3,
                    weightUnit = WeightUnit.Kg,
                    program = null,
                    painArea = null,
                    onRemovePlan = {},
                    actions = noActions,
                    heroDay = monday + 3,
                    openDay = selected,
                    onOpenDay = { selected = it },
                )
            }
        }
        val word = str(R.string.main_week_day_partial)
        rule.onNodeWithContentDescription(str(R.string.main_week_a11y_partial), substring = true).assertIsDisplayed()
        assertEquals("the day carries one mark, no word", 0, rule.onAllNodesWithText(word, useUnmergedTree = true).fetchSemanticsNodes().size)
        rule.onNodeWithContentDescription("Tuesday", substring = true).performClick()
        rule.onNodeWithText(word, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun theStripFillsTheCardInSevenEqualColumns() {
        val monday = java.time.LocalDate.of(2026, 9, 21).toEpochDay()
        val week = (0 until 7).map { SessionPlanView(epoch_day = monday + it, title = "Day $it", session_type = SessionType.RunEasy, status = SessionStatus.Planned) }
        rule.setContent {
            MilestoneTheme {
                WeekSection(
                    trace = traceOf(week), consistency = null, week = week, today = monday, weightUnit = WeightUnit.Kg, program = null,
                    painArea = null, onRemovePlan = {}, actions = noActions,
                    heroDay = monday, openDay = -1L, onOpenDay = {},
                )
            }
        }
        val card = rule.onNodeWithTag("this-week").fetchSemanticsNode().boundsInRoot
        val days = rule.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes()
            .map { it.boundsInRoot }
        assertEquals(7, days.size)
        val widths = days.map { it.width }
        assertTrue("equal columns: $widths", widths.max() - widths.min() <= 1f)
        // The last column ends at the section's edge, not short of it.
        assertEquals(card.right, days.maxOf { it.right }, 2f)
        assertEquals(card.left, days.minOf { it.left }, 2f)
    }

    /** A day is spoken with its discipline from the string resources, never from the
     *  enum's name; its face has the size. */
    @Test
    fun theStripNamesEachDisciplineFromItsStringResource() {
        java.util.Locale.setDefault(java.util.Locale.US)
        val monday = java.time.LocalDate.of(2026, 9, 21).toEpochDay()
        val types = listOf(SessionType.LiftMaxEffort, SessionType.RunEasy, SessionType.Rest)
        val week = types.mapIndexed { i, type ->
            SessionPlanView(epoch_day = monday + i, title = "Day $i", session_type = type, status = SessionStatus.Planned)
        }
        rule.setContent {
            MilestoneTheme {
                WeekSection(
                    trace = traceOf(week), consistency = null, week = week, today = monday, weightUnit = WeightUnit.Kg, program = null,
                    painArea = null, onRemovePlan = {}, actions = noActions,
                    heroDay = monday, openDay = -1L, onOpenDay = {},
                )
            }
        }
        val labels = listOf(R.string.main_week_discipline_lift, R.string.main_week_discipline_run, R.string.main_week_discipline_rest)
            .map { str(it) }
        labels.zip(listOf("Monday", "Tuesday", "Wednesday")).forEach { (label, weekday) ->
            rule.onNodeWithContentDescription("$weekday, $label", substring = true).assertIsDisplayed()
        }
    }

    /** A week row can read "missed" without the core's missed-session note (a hold
     *  is active, or the work was logged nearby); the repeating-week explanation
     *  still stays off the face. */
    @Test
    fun aMissedRowWithoutItsNoteKeepsTheRepeatingWeekNoteOffTheFace() {
        val monday = java.time.LocalDate.of(2026, 9, 21).toEpochDay()
        val week = listOf(
            SessionStatus.Missed, SessionStatus.Blocked, SessionStatus.Planned, SessionStatus.Planned, SessionStatus.Rest, SessionStatus.Planned, SessionStatus.Rest,
        ).mapIndexed { i, status ->
            SessionPlanView(epoch_day = monday + i, title = "Day $i", session_type = SessionType.LiftMaxEffort, status = status)
        }
        val consistency = ConsistencyView(
            this_week_done = 0,
            this_week_planned = 4,
            repeating_week = true,
            notes = listOf(
                GuidanceView(summary = "0 of 4 planned sessions done this week."),
                GuidanceView(summary = "Repeating this plan week: last week had 2 of 4 sessions."),
            ),
        )
        rule.setContent {
            MilestoneTheme {
                WeekSection(
                    trace = traceOf(week), consistency = consistency, week = week, today = monday + 1, weightUnit = WeightUnit.Kg,
                    program = null, painArea = null, onRemovePlan = {}, actions = null,
                    heroDay = -1L, openDay = -1L, onOpenDay = {},
                )
            }
        }
        assertEquals(
            0,
            rule.onAllNodesWithText("Repeating this plan week", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes().size,
        )
    }

    /** An item a left-knee report stopped reads "Stopped · Left knee" in the week
     *  strip, as in the hero, never the bare "Stopped · pain". */
    @Test
    fun aPainStoppedItemReadsTheSameAreaInTheWeekStrip() {
        java.util.Locale.setDefault(java.util.Locale.US)
        val day = java.time.LocalDate.of(2026, 9, 24).toEpochDay()
        val stopped = PrescriptionView(
            summary = "Back Squat 3×5", exercise = "Back Squat", sets = 3, sets_done = 1,
            done = true, status = ItemStatus.StoppedPain,
        )
        val open = PrescriptionView(summary = "Bench Press 3×5", exercise = "Bench Press", sets = 3)
        val session = SessionPlanView(
            epoch_day = day, title = "Strength A", session_type = SessionType.LiftMaxEffort, status = SessionStatus.Next,
            items = listOf(stopped, open),
        )
        val model = ViewModel(
            today_epoch_day = day,
            next_session = session,
            week_plan = listOf(session),
            this_week = traceOf(listOf(session)),
            readiness_summary = listOf(
                ReadinessSignalView(signal = ReadinessSignal.Pain, state = "reported"),
            ),
            active_pain = ActivePainView(
                report = PainDetail(severity = 6, location = "Left knee"),
                area = PainArea.LeftKnee,
                context = "Left knee · sharp or joint pain · 6/10",
            ),
        )
        rule.setContent {
            MilestoneTheme {
                TodayDestination(
                    model, rememberLazyListState(),
                    TodayActions(
                        onEvent = {}, onStartSetup = {}, onRerunSetup = {}, onOpenProfile = {}, onOpenSheet = {},
                        onLogPlanItem = {}, onLogPastItem = { _, _ -> }, onLogPastRun = {}, onTrackRun = {}, onOpenExercise = {},
                    ),
                )
            }
        }
        val list = rule.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasTestTag("this-week"))
        rule.onNodeWithContentDescription("Thursday", substring = true).scrollClearOfChrome().performClick()
        rule.waitForIdle()
        val inWeek = hasAnyAncestor(hasTestTag("this-week"))
        list.performScrollToNode(inWeek and hasTestTag("plan-item:Back Squat"))
        val bare = str(R.string.plan_stopped_pain)
        val area = str(R.string.plan_stopped_area, "Left knee")
        assertEquals(0, rule.onAllNodes(inWeek and hasText(bare), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue(rule.onAllNodes(inWeek and hasText(area), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun theMuscleVolumeToggleSpeaksItsState() {
        val program = ProgramSummaryView(
            name = "Hypertrophy", phase = MesoPhase.Build, week = 1, weeks_total = 6,
            muscle_volume = listOf(MuscleVolumeView(muscle = "Chest", target_sets = 10, delivered_sets = 10f, label = "Chest 10 of 10")),
        )
        rule.setContent {
            MilestoneTheme {
                WeekSection(
                    trace = null, consistency = null, week = emptyList(), today = 0L, weightUnit = WeightUnit.Kg,
                    program = program, painArea = null, onRemovePlan = {}, actions = null,
                    heroDay = -1L, openDay = -1L, onOpenDay = {},
                )
            }
        }
        val toggle = rule.onNode(hasText(str(R.string.main_muscle_volume_all_on_target)) and hasClickAction())
        toggle.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, str(R.string.ui_cd_collapsed)))
        toggle.performClick()
        toggle.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, str(R.string.ui_cd_expanded)))
    }

    /** The week's drawable days as the core sends them beside [week]. */
    private fun traceOf(week: List<SessionPlanView>) = WeekTraceView(
        monday_epoch_day = week.first().epoch_day,
        days = week.map { s ->
            val lift = s.session_type.discipline == SessionDiscipline.Lift
            DayTraceView(
                epoch_day = s.epoch_day,
                planned = if (s.session_type == SessionType.Rest) null else PlannedSessionView(
                    session_type = s.session_type, title = s.title, status = s.status,
                    sets = if (lift) 8 else 0, km = if (lift) 0.0 else 8.0, label = if (lift) "8 sets" else "8 km",
                ),
                done = if (s.status.isDone || s.status == SessionStatus.Partial) listOf(WorkView(kind = WorkKind.Lift, sets = 4, label = "4 sets")) else emptyList(),
            )
        },
    )

    private val noActions = WeekActions(
        onLogItem = { _, _ -> },
        onLogRun = {},
        onEndExercise = { _, _ -> },
        onReopen = { _, _ -> },
        onMove = { _, _ -> },
    )
}
