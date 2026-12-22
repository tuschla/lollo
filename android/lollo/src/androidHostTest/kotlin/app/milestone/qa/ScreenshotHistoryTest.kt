package app.milestone.qa

import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.milestone.AppSettings
import app.milestone.AppTheme
import app.milestone.DarkMode
import app.milestone.DistanceUnit
import app.milestone.Event
import app.milestone.GpsPoint
import app.milestone.HistoryFocus
import app.milestone.R
import app.milestone.ReadinessSignal
import app.milestone.TestClock
import app.milestone.WorkoutType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * History in the real app over the real core, once per [Look]: `history-<look>-…`
 * shows the top with the block, the lift and the run records, both lists, and the page
 * of the back squat. The log is a hybrid athlete's third block week, on its Sunday.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-xhdpi")
class ScreenshotHistoryTest(private val look: Look) {

    data class Look(
        val name: String,
        val theme: AppTheme = AppTheme.Rose,
        val mode: DarkMode = DarkMode.Light,
        val font: Float = 1f,
        val qualifiers: String? = null,
        val held: Boolean = false,
        val age: Double = 30.0,
        val plan: Boolean = true,
        val systemAccent: Boolean = true,
    ) {
        override fun toString() = name
    }

    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
        look.qualifiers?.let { RuntimeEnvironment.setQualifiers(it) }
        RuntimeEnvironment.setFontScale(look.font)
        AppSettings.setTheme(ctx, look.theme)
        if (!look.systemAccent) AppSettings.setDynamicAccent(ctx, false)
        useDarkMode(look.mode)
        AppSettings.setShowRouteMaps(ctx, false)
        TestClock.frozenAtMillis = QaHarness.PINNED_NOW_MILLIS + 6 * 86_400_000L
        QaHarness.legacyDistanceUnit(ctx, DistanceUnit.Km)
    }

    @After
    fun tearDown() {
        releaseClock()
        QaHarness.teardown()
        QaHarness.freshProcess()
    }

    /** A loop with a tail, [km] long, first fix at [at], [pace] seconds per km. */
    private fun loop(km: Double, at: Long, pace: Int, wobble: Double): List<GpsPoint> {
        val n = 160
        val shape = (0 until n).map { i ->
            val a = i / (n - 1.0) * 1.75 * PI
            val r = 1 + 0.28 * sin(3 * a + wobble) + 0.12 * cos(5 * a)
            Pair(r * sin(a), 1.5 * r * cos(a))
        }
        val length = shape.zipWithNext().sumOf { (p, q) -> kotlin.math.hypot(q.first - p.first, q.second - p.second) }
        val m = km * 1000 / length
        return shape.mapIndexed { i, (y, x) ->
            GpsPoint(48.0 + y * m / 111_195, 11.0 + x * m / (111_195 * cos(48.0 * PI / 180)), at + (km * pace * i / (n - 1)).toLong(), 5.0)
        }
    }

    private fun events(): List<Event> {
        val out = ArrayList<Pair<Long, Event>>()
        fun lift(daysAgo: Int, vararg sets: Triple<String, Double, Int>) {
            var t = QaHarness.daysAgoAtMidday(daysAgo, 6 * 3600)
            for ((name, kg, n) in sets) repeat(n) {
                t += 170
                out += t to Event.LogSet(name, kg, if (kg == 0.0) 8 else 5, 8.0, t, t * 1000)
            }
        }
        fun run(daysAgo: Int, km: Double, pace: Int, type: WorkoutType? = null, wobble: Double = 0.0) {
            val t = QaHarness.daysAgoAtMidday(daysAgo, -4 * 3600L)
            val track = loop(km, t, pace, wobble)
            out += t to Event.LogRunTrack(track, 0.0, track.last().observedAt, t * 1000, workoutType = type)
        }
        for (w in 9 downTo 0) {
            val up = 9 - w
            val monday = w * 7 + 6
            run(monday, 5.0 + up * 0.2, 350 - up, wobble = up * 0.7)
            lift(monday - 1, Triple("Back squat", 107.5 + up * 2.5, 4), Triple("Bench press", 75.0 + up * 1.25, 4), Triple("Deadlift", 130.0 + up * 2.5, 3), Triple("Row", 60.0, 3))
            run(monday - 3, 6.5 + up * 0.15, 358 - up, WorkoutType.Easy, wobble = 2 + up * 0.5)
            lift(monday - 4, Triple("Bench press", 70.0 + up, 4), Triple("Overhead press", 45.0 + up * 0.5, 4), Triple("Pull-up", 0.0, 4), Triple("Lateral raise", 10.0, 2))
            run(monday - 6, 10.0 + up * 0.46, 350 - up, WorkoutType.LongRun, wobble = 4 + up * 0.3)
        }
        val profile = QaHarness.hybridTenKProfile().copy(ageYears = look.age, liftGoal = app.milestone.LiftGoal.MaxStrength)
        return buildList {
            add(profile)
            if (look.plan) add(Event.GeneratePlan(app.milestone.todayEpochDay() - 20)) else add(Event.ClearPlan)
            addAll(out.sortedBy { it.first }.map { it.second })
            if (look.held) add(Event.SubmitReadiness(ReadinessSignal.Illness, 2.0, TestClock.nowMillis() / 1000 - 3600))
        }
    }

    /** Scroll the pane that holds [text] to it. */
    private fun scrollTo(text: String) {
        val panes = rule.onAllNodes(hasScrollToNodeAction())
        val found = panes.fetchSemanticsNodes().indices.any { i ->
            runCatching { panes[i].performScrollToNode(hasText(text, substring = true)) }.isSuccess
        }
        check(found) { "\"$text\" is in no list" }
        rule.waitForIdle()
    }

    @Test
    fun history() {
        QaHarness.seedLog(ctx, events())
        rule.launchApp()
        rule.selectTab(str(R.string.main_dest_history))
        val s = "history-$look"
        rule.shot("$s-top")
        scrollTo(str(R.string.history_progress_overline))
        rule.shot("$s-runs-distance")
        scrollTo(str(R.string.history_run_easy))
        rule.shot("$s-runs-list")
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToIndex(0)
        rule.waitForIdle()
        scrollTo(str(R.string.main_segment_lifts))
        rule.onNode(hasText(str(R.string.main_segment_lifts)) and hasClickAction()).scrollClearOfChrome().performClick()
        rule.waitForIdle()
        scrollTo("Bench press")
        rule.shot("$s-lifts")
        scrollTo("Bench press, Overhead press")
        rule.shot("$s-lifts-list")
        scrollTo("Back squat, Bench press")
        rule.onAllNodes(hasText("Back squat, Bench press", substring = true) and hasClickAction()).onFirst().scrollClearOfChrome().performClick()
        rule.waitForNodeSettled(hasTestTag("lift-exercise-open"))
        rule.shot("$s-session")
        rule.onAllNodes(hasTestTag("lift-exercise-open")).onFirst().performClick()
        rule.waitForNodeSettled(hasTestTag("exercise-page"))
        rule.shot("$s-exercise")
        HistoryFocus.consume()
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = (
            AppTheme.entries.flatMap { t -> DarkMode.entries.filter { it != DarkMode.System }.map { Look("${t.name.lowercase()}-${it.suffix}", t, it) } } +
                listOf(
                    Look("ink-light", AppTheme.Paper, systemAccent = false),
                    Look("ink-dark", AppTheme.Paper, DarkMode.Dark, systemAccent = false),
                    Look("font200", font = 2f),
                    Look("small320", qualifiers = "w320dp-h568dp-xhdpi"),
                    Look("small320-font200", font = 2f, qualifiers = "w320dp-h568dp-xhdpi"),
                    Look("rtl", qualifiers = "+ar-rEG"),
                    Look("landscape", qualifiers = "w891dp-h411dp-land-xhdpi"),
                    Look("tablet", qualifiers = "w1280dp-h800dp-land-xhdpi"),
                    Look("held", held = true),
                    Look("under18", age = 16.0),
                    Look("noplan", plan = false),
                )
            ).map { arrayOf(it) }
    }
}
