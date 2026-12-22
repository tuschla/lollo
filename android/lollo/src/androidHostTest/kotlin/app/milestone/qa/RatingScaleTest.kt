package app.milestone.qa

import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.milestone.AppClock
import app.milestone.AppliedCueLoads
import app.milestone.EffortScale
import app.milestone.EventDispatcher
import app.milestone.JvmDefaultsRule
import app.milestone.LiftResultView
import app.milestone.LocalEditorPinnedActions
import app.milestone.LogSetEditor
import app.milestone.MilestoneTheme
import app.milestone.ObservedAtRow
import app.milestone.PrescriptionView
import app.milestone.MorningCheckinSheet
import app.milestone.R
import app.milestone.RunTargetView
import app.milestone.RunTypeChips
import app.milestone.SessionPlanView
import app.milestone.SetEditorInputs
import app.milestone.ViewModel
import app.milestone.WeightUnit
import app.milestone.WorkoutType
import app.milestone.localizedDayFormatter
import app.milestone.planDayObservedAt
import app.milestone.todayEpochDay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.datetime.toKotlinLocalDate

/**
 * UI sweep §0.4 / §8 / §9: every 0–N rating is ONE segmented track in one row
 * (one adjustable TalkBack node, no gap cell), run type is a chip row, and a
 * free set opened from the Log chooser on a run day shows nothing of the run.
 * The editors' chips keep what they show: a two-decimal kg load through a ±
 * step, the locale's day/month order on the date chip, a past day's own load.
 */
@RunWith(RobolectricTestRunner::class)
class RatingScaleTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val jvmDefaults = JvmDefaultsRule()

    @After
    fun tearDown() {
        EventDispatcher.model.value = null
    }

    private var picked: Int? = null

    private fun showEffort() {
        rule.setContent {
            MilestoneTheme {
                var value by remember { mutableStateOf<Int?>(null) }
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    EffortScale(value, { value = it; picked = it })
                }
            }
        }
    }

    @Test
    fun aTapPicksAValueAndNamesIt_aSecondTapClearsIt() {
        showEffort()
        rule.pickRating("effort-scale", 5)
        assertEquals(5, picked)
        rule.onNodeWithText(str(R.string.history_effort_selected, 5, str(R.string.history_effort_anchor_5))).assertExists()
        rule.pickRating("effort-scale", 5)
        assertNull(picked)
    }

    @Test
    fun aTapInRtlPicksTheTappedSegment() {
        rule.setContent {
            MilestoneTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    var value by remember { mutableStateOf<Int?>(null) }
                    Column(Modifier.fillMaxSize().padding(16.dp)) {
                        EffortScale(value, { value = it; picked = it })
                    }
                }
            }
        }
        rule.pickRating("effort-scale", 9)
        assertEquals(9, picked)
    }

    @Test
    fun theTrackIsOneAdjustableNode() {
        showEffort()
        val track = rule.onNodeWithTag("effort-scale")
        track.assert(hasContentDescription(str(R.string.history_effort_overline)))
        track.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, str(R.string.rating_unrated)))
        track.performSemanticsAction(SemanticsActions.SetProgress) { it(7f) }
        rule.waitForIdle()
        assertEquals(7, picked)
        track.assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                str(R.string.rating_effort_spoken, 7, str(R.string.history_effort_anchor_7)),
            ),
        )
        // The eleven values are not eleven focus targets.
        assertEquals(0, rule.onAllNodes(isSelectable()).fetchSemanticsNodes().size)
    }

    @Test
    fun allElevenValuesSitInOneRowWithNoGapCell() {
        showEffort()
        val bounds = (0..10).map { rule.onNodeWithTag("effort-scale-$it", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
        assertEquals("one row", 1, bounds.map { it.top }.distinct().size)
        val gapPx = with(rule.density) { 5.dp.toPx() }
        bounds.zipWithNext().forEach { (a, b) -> assertTrue("contiguous segments: ${a.right} → ${b.left}", b.left - a.right < gapPx) }
        val widths = bounds.map { it.width }
        assertTrue("equal segments: $widths", widths.max() - widths.min() <= 1f)
    }

    @Test
    fun runTypeIsOneChipRowInRunnerOrder() {
        var type: WorkoutType? = null
        rule.setContent {
            MilestoneTheme {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    RunTypeChips(type, { type = it })
                }
            }
        }
        val lefts = WorkoutType.entries.map { rule.onNodeWithTag("run-type-${it.name}").fetchSemanticsNode().boundsInRoot.left }
        assertTrue("chips flow left to right in runner order: $lefts", lefts.first() < lefts[1])
        rule.onNodeWithText(str(R.string.run_type_tempo)).performClick()
        assertEquals(WorkoutType.Tempo, type)
    }

    @Test
    fun aFreeSetOnARunDayShowsNothingOfTheRun() {
        java.util.Locale.setDefault(java.util.Locale.US)
        EventDispatcher.model.value = ViewModel()
        val run = PrescriptionView(
            summary = "5:36–6:06 /km (easy) · ≤ 140 bpm",
            exercise = "",
            sets = 1,
            intensity_label = "5:36–6:06 /km (easy) · ≤ 140 bpm · effort 3–5 of 10",
            run_target = RunTargetView(),
        )
        rule.setContent {
            MilestoneTheme {
                Column(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalEditorPinnedActions provides true) {
                        LogSetEditor(
                            inputs = SetEditorInputs(recentExercises = listOf("Back Squat")),
                            planSession = SessionPlanView(items = listOf(run)),
                            weightUnit = WeightUnit.Lb,
                            onSave = {},
                        )
                    }
                }
            }
        }
        for (runText in listOf("/km", "/mi", "bpm", " km", "effort 3")) {
            assertEquals("no \"$runText\" on a free set", 0, rule.onAllNodes(hasText(runText, substring = true)).fetchSemanticsNodes().size)
        }
        assertEquals(0, rule.onAllNodes(hasText(str(R.string.log_set_header_n_of_n, 1, 1))).fetchSemanticsNodes().size)
        rule.onNodeWithTag("exercise-search").assertExists()
        // Weight, reps and effort wait for an exercise.
        val weight = hasContentDescription(str(R.string.log_field_weight), substring = true)
        assertEquals(0, rule.onAllNodes(weight).fetchSemanticsNodes().size)
        rule.onNodeWithText("Back Squat").scrollClearOfChrome().performClick()
        rule.waitForIdle()
        assertTrue("the weight well shows once Back Squat is picked", rule.onAllNodes(weight).fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun everyCheckinScaleIsOneRowAndTheNoteSaysWhichWayItReads() {
        rule.setContent {
            MilestoneTheme {
                Column(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalEditorPinnedActions provides true) {
                        MorningCheckinSheet(onSubmit = { _, _ -> })
                    }
                }
            }
        }
        rule.onNodeWithText(str(R.string.log_checkin_scale_note)).assertExists()
        val scales = listOf(
            "sleep" to (1..5),
            "soreness" to (5 downTo 1),
            "mood" to (1..5),
            "fatigue" to (5 downTo 1),
            "stress" to (5 downTo 1),
        )
        for ((key, values) in scales) {
            val tag = "checkin-$key"
            val bounds = values.map { rule.onNodeWithTag("$tag-$it", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot }
            assertEquals("$tag is one row", 1, bounds.map { it.top }.distinct().size)
            assertTrue("$tag keeps the core's order, left to right", bounds.zipWithNext().all { (a, b) -> a.left < b.left })
        }
        // The worse end sits on the left of a reversed scale.
        rule.pickRating("checkin-soreness", 5)
        val words = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .resources.getStringArray(R.array.rating_soreness_words)
        rule.onNodeWithText(str(R.string.rating_value_word, 5, words[4])).assertExists()
    }

    @Test
    fun aPlateChipKeepsATwoDecimalKgLoad() {
        rule.setContent {
            MilestoneTheme {
                Column(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalEditorPinnedActions provides true) {
                        LogSetEditor(
                            initial = LiftResultView(exercise = "Bench", weight_kg = 101.25, reps = 5),
                            weightUnit = WeightUnit.Kg,
                            onSave = {},
                        )
                    }
                }
            }
        }
        rule.onNodeWithContentDescription(str(R.string.ui_cd_adjust_add, "2.5", "kg")).performClick()
        rule.waitForIdle()
        val shown = rule.onAllNodes(hasContentDescription("103.75", substring = true)).fetchSemanticsNodes()
        assertTrue("+2.5 on 101.25 kg reads 103.75, not 103.8", shown.isNotEmpty())
    }

    /** A cue load applied in today's loop ("Use 140 kg") never seeds a past
     *  day's entry of the same exercise: it opens on its prescribed 100 kg. */
    @Test
    fun aPastDayEntryIgnoresTodaysCueLoad() {
        Locale.setDefault(Locale.US)
        val item = PrescriptionView(
            summary = "Pause Squat 3×5", exercise = "Pause Squat", sets = 3, reps_low = 5, reps_high = 5, load_kg = 100.0,
        )
        AppliedCueLoads.record(item, 140.0)
        val pastNoon = planDayObservedAt(todayEpochDay() - 2)
        rule.setContent {
            MilestoneTheme {
                Column(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalEditorPinnedActions provides true) {
                        LogSetEditor(prescription = item, initialObservedAt = pastNoon, weightUnit = WeightUnit.Kg, onSave = {})
                    }
                }
            }
        }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodes(hasContentDescription(", 140 kg", substring = true)).fetchSemanticsNodes().size)
        assertTrue(rule.onAllNodes(hasContentDescription(", 100 kg", substring = true)).fetchSemanticsNodes().isNotEmpty())
    }

    /** On a German-only phone (device locale list [de-DE]) the chip reads
     *  English (the app's language) in the region's day-first order, never a
     *  German month name. */
    @Test
    fun theDateChipUsesTheAppLanguageInTheRegionsOrder() {
        val deviceLocales = LocaleList.getDefault()
        // The whole list: Locale.setDefault alone puts de-DE in front of the
        // sandbox's en-US, and the app takes that English entry.
        LocaleList.setDefault(LocaleList(Locale.GERMANY))
        try {
            val zone = ZoneId.systemDefault()
            val day = Instant.ofEpochMilli(AppClock.nowMillis()).atZone(zone).toLocalDate().minusDays(40)
            val epochSec = day.atTime(12, 0).atZone(zone).toEpochSecond()
            rule.setContent {
                MilestoneTheme {
                    ObservedAtRow(epochSec, withTime = false) {}
                }
            }
            val expected = localizedDayFormatter("MMMd", Locale.Builder().setLanguage("en").setRegion("DE").build()).format(day.toKotlinLocalDate())
            val german = localizedDayFormatter("MMMd", Locale.GERMANY).format(day.toKotlinLocalDate())
            assertTrue("\"$expected\" is not the German \"$german\"", expected != german)
            val found = rule.onAllNodes(hasText(expected), useUnmergedTree = true).fetchSemanticsNodes()
            assertTrue("date chip reads \"$expected\"", found.isNotEmpty())
        } finally {
            LocaleList.setDefault(deviceLocales)
        }
    }

    /** Going from a set of 8 to an exercise of 12 to 20 shows its own count, not the last
     *  one's (the reps row used to stay scrolled where the first exercise left it). */
    @Test
    fun theRepsFollowTheExercise() {
        Locale.setDefault(Locale.US)
        val row = PrescriptionView(exercise = "Row", sets = 1, reps_low = 8, reps_high = 8, load_kg = 60.0, sets_done = 1, done = true)
        val calf = PrescriptionView(exercise = "Calf raise", sets = 3, reps_low = 12, reps_high = 20, load_kg = 40.0)
        setLoop(row, SessionPlanView(items = listOf(row, calf)))
        rule.onNodeWithTag("editor-primary").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("${str(R.string.log_field_reps)}, 16 ${plural(R.plurals.log_unit_reps, 16)}").assertExists()
        rule.onNodeWithTag("loop-exercise").assert(hasText("Calf raise"))
    }

    /** A set the core refuses is taken back: no mark, no Undo, no rest, and what was
     *  entered is there to log again. */
    @Test
    fun aRefusedSetIsTakenBackWithItsFields() {
        Locale.setDefault(Locale.US)
        EventDispatcher.model.value = ViewModel()
        val squat = PrescriptionView(exercise = "Back squat", sets = 4, reps_low = 3, reps_high = 3, load_kg = 120.0, rest_sec = 180)
        val sent = mutableListOf<app.milestone.Event>()
        setLoop(squat, SessionPlanView(items = listOf(squat)), sent::add)
        val twoLeft = hasContentDescription(str(R.string.log_effort_cd, "2")) and isSelectable()
        rule.onNode(twoLeft).performClick()
        rule.onNodeWithTag("editor-primary").performClick()
        assertEquals(1, sent.size)
        rule.waitUntil(10_000) { rule.onAllNodes(hasText(str(R.string.log_undo))).fetchSemanticsNodes().isEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText(setHeader(1, 4)).assertExists()
        rule.onNode(twoLeft and androidx.compose.ui.test.isSelected()).assertExists()
        assertNull(app.milestone.RestAlarm.running.value)
    }

    private fun setLoop(item: PrescriptionView, session: SessionPlanView, onSave: (app.milestone.Event) -> Unit = {}) = rule.setContent {
        MilestoneTheme {
            Column(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalEditorPinnedActions provides true) {
                    LogSetEditor(prescription = item, planSession = session, weightUnit = WeightUnit.Kg, onSave = onSave)
                }
            }
        }
    }
}
