package app.milestone.qa

import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.milestone.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The set logger (`setlog-<scene>-<look>`) on the sheet's ground, from written sessions:
 * a barbell lift, body-weight reps, a hold and a weighted rung, before the first set, in
 * the rest and after it, in every theme, at large fonts, in small and wide windows and
 * right to left.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h915dp-xhdpi")
class ScreenshotSetLoggerTest internal constructor(private val look: Look) {

    internal data class Look(
        val name: String,
        val theme: AppTheme = AppTheme.Rose,
        val mode: DarkMode = DarkMode.Light,
        val font: Float = 1f,
        val window: String = "w411dp-h915dp-xhdpi",
        val layout: WindowLayout = WindowLayout.Compact,
        val rtl: Boolean = false,
    ) {
        override fun toString() = name
    }

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val jvmDefaults = JvmDefaultsRule()

    private val now = QaHarness.PINNED_NOW_MILLIS

    @Before
    fun setUp() {
        QaHarness.reset(ApplicationProvider.getApplicationContext())
        RuntimeEnvironment.setQualifiers(look.window)
        RuntimeEnvironment.setFontScale(look.font)
        TestClock.frozenAtMillis = now
    }

    @After
    fun tearDown() = releaseClock()

    private val squat = PrescriptionView(
        exercise = "Back squat", sets = 4, reps_low = 3, reps_high = 3, load_kg = 120.0, rest_sec = 180, target_rpe = 8.0,
        plates_per_side = listOf(20.0, 20.0, 10.0), face_name = "Back squat", face_detail = "4\u00D73 @\u00A0120\u00A0kg \u00B7 ~2\u00A0reps left",
        face_lead = "4\u00D73 @\u00A0120\u00A0kg",
        last_set = ItemSetView(weight_kg = 117.5, reps = 3, summary = "117.5\u00A0kg \u00D7 3"),
    )
    private val pushUp = PrescriptionView(
        exercise = "Archer push-up", sets = 3, reps_low = 5, reps_high = 8, added_kg = 0.0, rest_sec = 120, target_rpe = 8.0,
        face_name = "Archer push-up", face_detail = "3\u00D75\u20138 reps per side \u00B7 ~2\u00A0reps left", face_lead = "3\u00D75\u20138 reps per side",
        calis = CalisItemView(
            rung = 4,
            easier = CalisRungView(3, "Diamond push-up", "8\u201312 reps", available = true),
            harder = CalisRungView(5, "Pseudo planche push-up", "5\u20138 reps", available = true),
        ),
    )
    private val hang = PrescriptionView(
        exercise = "Dead hang", sets = 3, timed_hold = true, hold_low_sec = 20, hold_high_sec = 40, added_kg = 0.0, rest_sec = 90,
        face_name = "Dead hang", face_detail = "3\u00D720\u201340\u00A0s hold \u00B7 ~2\u00A0reps left", face_lead = "3\u00D720\u201340\u00A0s hold",
        calis = CalisItemView(harder = CalisRungView(1, "Scapular pull-up", "5\u20138 reps", available = true)),
    )
    private val pullUp = PrescriptionView(
        exercise = "Pull-up", sets = 4, reps_low = 5, reps_high = 8, added_kg = 10.0, rest_sec = 180, target_rpe = 8.0,
        face_name = "Pull-up", face_detail = "4\u00D75\u20138 +10\u00A0kg \u00B7 ~2\u00A0reps left", face_lead = "4\u00D75\u20138 +10\u00A0kg",
        calis = CalisItemView(load_capable = true),
    )
    private val rest = listOf("Bench press" to 4, "Romanian deadlift" to 3, "Row" to 3).map { (n, s) ->
        PrescriptionView(exercise = n, sets = s, reps_low = 8, reps_high = 8, face_name = n)
    }

    private fun PrescriptionView.withSets(n: Int, kg: Double, count: Int) = copy(
        sets_done = n,
        done = n >= sets,
        logged_sets = List(n) {
            ItemSetView(entry_id = it + 1L, observed_at = now / 1000 - 300 + it, weight_kg = kg, reps = if (timed_hold) 1 else count,
                hold_sec = count.takeIf { timed_hold }, qualifies = true, rpe = 8.0)
        },
    )

    private fun show(item: PrescriptionView?, restLeft: Int? = null, others: List<PrescriptionView> = rest, adjustments: List<AdjustmentView> = emptyList()) {
        val lifts = item?.logged_sets.orEmpty().map {
            LiftResultView(exercise = item!!.exercise, weight_kg = it.weight_kg, reps = it.reps, hold_sec = it.hold_sec, rpe = 8.0,
                rpe_recorded = true, observed_at = it.observed_at, entry_id = it.entry_id)
        }
        val total = (item?.rest_sec ?: 0) * 1000L
        val run = restLeft?.let { left -> RestRun(now - (total - left * 1000L), now + left * 1000L, item!!.exercise) }
        rule.setContent {
            LolloTheme(look.theme, look.mode, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides if (look.rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
                    LocalEditorPinnedActions provides true,
                    LocalWindowLayout provides look.layout,
                    LocalRestRunning provides MutableStateFlow(run),
                ) {
                    // The status and gesture bars the sheet keeps clear of.
                    Column(Modifier.fillMaxSize().background(BgSunken).padding(top = 32.dp, bottom = 24.dp).sheetPadding()) {
                        LogSetEditor(
                            inputs = SetEditorInputs(
                                recentExercises = listOf("Back squat", "Bench press", "Row"),
                                holdExercises = setOf(hang.exercise),
                                bodyweightExercises = setOf(pushUp.exercise, hang.exercise),
                            ),
                            prescription = item,
                            planSession = item?.let { SessionPlanView(items = listOf(it) + others) },
                            recentLifts = lifts,
                            adjustments = adjustments,
                            onSave = {},
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun shot(scene: String) = rule.shot("setlog-$scene-$look")

    /** Phones in the default look also get the scenes that differ only in content. */
    private val everyScene = look.name == "rose-light"

    @Test fun barbellFirst() { show(squat); shot("barbell-1-first") }

    @Test
    fun barbellRest() {
        show(squat.withSets(2, 120.0, 3), restLeft = 108)
        rule.onNode(hasContentDescription(str(R.string.log_effort_cd, "2")) and isSelectable()).performClick()
        rule.waitForIdle()
        shot("barbell-2-rest")
    }

    @Test fun repsFirst() { show(pushUp); shot("reps-1-first") }

    @Test fun repsRest() { show(pushUp.withSets(1, 0.0, 7), restLeft = 73); shot("reps-2-rest") }

    @Test fun holdFirst() { show(hang); shot("hold-1-first") }

    @Test
    fun holdTimed() {
        show(hang)
        rule.onNode(hasText(str(R.string.log_hold_start))).performClick()
        TestClock.frozenAtMillis = now + 17_200
        rule.mainClock.advanceTimeBy(1_000)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        rule.waitForIdle()
        shot("hold-2-timed")
    }

    @Test fun restOver() { if (everyScene) { show(squat.withSets(2, 120.0, 3), restLeft = -4); shot("barbell-3-over") } }

    @Test fun holdRest() { if (everyScene) { show(hang.withSets(1, 0.0, 30), restLeft = 41); shot("hold-3-rest") } }

    @Test fun weightedRest() { if (everyScene) { show(pullUp.withSets(2, 10.0, 6), restLeft = 95); shot("weighted-rest") } }

    @Test fun weightedAtBodyweight() { if (everyScene) { show(pullUp.copy(added_kg = 0.0)); shot("weighted-zero") } }

    @Test
    fun keypads() {
        if (look.rtl) return
        show(squat.withSets(2, 120.0, 3), restLeft = 108)
        rule.onNode(hasContentDescription("${str(R.string.log_field_weight)}, 120 kg")).scrollClearOfChrome().performClick()
        rule.waitForNode(hasTestTag("numeric-keypad"))
        shot("barbell-4-keypad")
    }

    @Test
    fun cue() {
        if (!everyScene) return
        show(
            squat.withSets(1, 120.0, 3), restLeft = 108,
            adjustments = listOf(AdjustmentView(summary = "That set was easier than planned: 2.5% more fits the target.", exercise = "Back squat", suggested_load_kg = 122.5)),
        )
        shot("barbell-5-cue")
    }

    @Test fun exerciseComplete() { if (everyScene) { show(squat.withSets(4, 120.0, 3), restLeft = 150); shot("barbell-6-complete") } }

    @Test fun sessionComplete() { if (everyScene) { show(squat.withSets(4, 120.0, 3), restLeft = 150, others = emptyList()); shot("barbell-7-last") } }

    @Test fun free() { if (everyScene) { show(null); shot("free") } }

    companion object {
        private val PhoneLand = WindowLayout(navRail = true, shortHeight = true, twoPane = true, sideControls = true)
        private val TabletLand = WindowLayout(navRail = true, shortHeight = false, twoPane = true, sideControls = true)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = (
            AppTheme.entries.flatMap { t ->
                listOf(Look("${t.name.lowercase()}-light", t), Look("${t.name.lowercase()}-dark", t, DarkMode.Dark))
            } + listOf(
                Look("font200", font = 2f),
                Look("w320", window = "w320dp-h640dp-xhdpi"),
                Look("w320-font200", font = 2f, window = "w320dp-h640dp-xhdpi"),
                Look("rtl", rtl = true),
                Look("land", window = "w914dp-h411dp-land-xhdpi", layout = PhoneLand),
                Look("tablet", window = "w1280dp-h800dp-land-xhdpi", layout = TabletLand),
            )
            ).map { arrayOf(it) }
    }
}
