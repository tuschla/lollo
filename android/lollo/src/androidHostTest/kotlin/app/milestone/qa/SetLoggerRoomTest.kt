package app.milestone.qa

import android.Manifest
import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.milestone.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * The set logger in a rest on a 411 × 915 dp phone, as crowded as it gets: the notice about
 * the rest alert, the set of the exercise before, and the warm-ups or the other versions of
 * the next one. Its weight, reps and hold stay on the screen without scrolling. Also what
 * the figures say as they change: the plates, and the target of a timed hold.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h915dp-xhdpi")
class SetLoggerRoomTest {

    @get:Rule
    val rule = createComposeRule()

    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val now = QaHarness.PINNED_NOW_MILLIS

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
        TestClock.frozenAtMillis = now
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
    }

    @After
    fun tearDown() {
        RuntimeEnvironment.setFontScale(1f)
        releaseClock()
    }

    private val row = PrescriptionView(exercise = "Barbell row", sets = 1, sets_done = 1, done = true, reps_low = 8, reps_high = 8, rest_sec = 180)
    private val squat = PrescriptionView(
        exercise = "Back squat", sets = 4, reps_low = 3, reps_high = 5, load_kg = 120.0, rest_sec = 180, target_rpe = 8.0,
        plates_per_side = listOf(20.0, 20.0, 10.0), face_detail = "4\u00D73\u20135 @\u00A0120\u00A0kg", face_lead = "4\u00D73\u20135 @\u00A0120\u00A0kg",
    )
    private val rungs = CalisItemView(
        rung = 4, load_capable = true,
        easier = CalisRungView(3, "Diamond push-up on the knees", "8\u201312 reps", available = true),
        harder = CalisRungView(5, "Pseudo-planche push-up", "5\u20138 reps", available = true),
    )
    private val pullUp = PrescriptionView(
        exercise = "Pull-up", sets = 4, reps_low = 5, reps_high = 8, added_kg = 10.0, rest_sec = 180, target_rpe = 8.0,
        face_detail = "4\u00D75\u20138 +10\u00A0kg", face_lead = "4\u00D75\u20138 +10\u00A0kg", calis = rungs,
    )
    private val hang = PrescriptionView(
        exercise = "Dead hang", sets = 3, timed_hold = true, hold_low_sec = 20, hold_high_sec = 40, added_kg = 0.0, rest_sec = 90,
        face_detail = "3\u00D720\u201340\u00A0s hold", face_lead = "3\u00D720\u201340\u00A0s hold", calis = rungs.copy(load_capable = false),
    )

    /** The logger on [item]; [resting] after a set of the row that brought the notice up. */
    private fun show(item: PrescriptionView, resting: Boolean = true) {
        val set = LiftResultView(exercise = row.exercise, weight_kg = 60.0, reps = 8, rpe = 8.0, rpe_recorded = true, observed_at = now / 1000 - 5, entry_id = 1)
        if (resting) RestAlarm.schedule(ctx, 180, row.exercise)
        val run = RestRun(now - 5_000L, now + 175_000L, row.exercise).takeIf { resting }
        rule.setContent {
            LolloTheme(AppTheme.Rose, DarkMode.Light, dynamicColor = false) {
                CompositionLocalProvider(LocalEditorPinnedActions provides true, LocalRestRunning provides MutableStateFlow(run)) {
                    // The status bar of a phone with a camera hole, and the gesture bar.
                    Column(Modifier.fillMaxSize().background(BgSunken).padding(top = 56.dp, bottom = 24.dp).sheetPadding()) {
                        LogSetEditor(
                            inputs = SetEditorInputs(
                                holdExercises = setOf(hang.exercise),
                                bodyweightExercises = setOf(hang.exercise),
                            ),
                            prescription = item,
                            planSession = SessionPlanView(items = listOf(row, item)),
                            recentLifts = listOf(set),
                            onSave = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        if (resting) {
            rule.onNodeWithTag("rest-readout").assertExists()
            rule.onNodeWithTag("exact-alarm-notice").assertExists()
        }
    }

    private fun assertWhole(what: String, node: SemanticsMatcher) {
        val n = rule.onNode(node).fetchSemanticsNode()
        assertEquals("$what is on screen whole", n.size.height.toFloat(), n.boundsInRoot.height, 1f)
    }

    private fun figure(field: Int) = hasClickAction() and hasContentDescription(str(field) + ", ", substring = true)
    private fun disc(by: String, unit: String) = hasContentDescription(str(R.string.ui_cd_adjust_add, by, unit))

    @Test
    fun barbellWarmUpsLeaveTheWeightAndRepsInReach() {
        show(squat)
        rule.onNodeWithTag("warmup-row").assertExists()
        assertWhole("the weight", figure(R.string.log_field_weight))
        assertWhole("the reps", figure(R.string.log_field_reps))
        assertWhole("the rep step", disc("1", plural(R.plurals.log_unit_reps, 4)))
    }

    @Test
    fun otherVersionsLeaveTheRepsAndTheAddedWeightInReach() {
        show(pullUp)
        rule.onNode(hasContentDescription(str(R.string.plan_calis_harder), substring = true)).assertExists()
        assertWhole("the reps", figure(R.string.log_field_reps))
        assertWhole("the added weight", figure(R.string.log_field_added_load))
        assertWhole("the weight step", disc("2.5", "kg"))
    }

    @Test
    fun otherVersionsLeaveTheTimerInReach() {
        show(hang)
        assertWhole("the hold", figure(R.string.log_field_hold))
        assertWhole("Start timer", hasText(str(R.string.log_hold_start)) and hasClickAction())
    }

    @Test
    fun atTheLargestFontTheValueOfTheNextSetIsInSight() {
        RuntimeEnvironment.setFontScale(2f)
        show(squat)
        assertWhole("the weight", figure(R.string.log_field_weight))
    }

    @Test
    fun atTheLargestFontTheHoldIsInSight() {
        RuntimeEnvironment.setFontScale(2f)
        show(hang)
        assertWhole("the hold", figure(R.string.log_field_hold))
    }

    @Test
    fun thePlatesFollowTheWeight() {
        show(squat, resting = false)
        fun per(plates: String) = hasText(str(R.string.log_plates_per_side, plates, "kg"))
        rule.onNode(per("20 · 20 · 10")).assertExists()
        rule.onNode(disc("2.5", "kg")).performClick()
        rule.onNode(per("20 · 20 · 10 · 1.25")).assertExists()
        // No pair of plates makes 121 kg: nothing rather than the plates of another weight.
        rule.typeWeight("121")
        assertEquals(0, rule.countOf(hasText(str(R.string.log_plates_per_side, "", "").trim().removeSuffix(" "), substring = true)))
    }

    @Test
    fun aTimedHoldSaysWhenItsTargetIsReached() {
        show(hang, resting = false)
        rule.onNode(hasText(str(R.string.log_hold_start))).performClick()
        timePasses(29)
        rule.onNodeWithTag("hold-readout").assert(hasContentDescription(str(R.string.log_field_hold), substring = true))
        timePasses(2)
        rule.onNodeWithTag("hold-readout").assert(
            hasContentDescription(str(R.string.log_hold_reached)) and
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
    }

    /** A hold given up early is what the next set opens on, but not what its timer aims at. */
    @Test
    fun aShortHoldLeavesTheTargetInThePlansRange() {
        assertEquals(20, holdTarget(12, hang))
        assertEquals(60, holdTarget(60, hang))
        assertEquals(12, holdTarget(12, null))
    }

    private fun timePasses(sec: Int) {
        TestClock.frozenAtMillis = TestClock.frozenAtMillis!! + sec * 1000L
        rule.mainClock.advanceTimeBy(1_000)
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        rule.waitForIdle()
    }
}
