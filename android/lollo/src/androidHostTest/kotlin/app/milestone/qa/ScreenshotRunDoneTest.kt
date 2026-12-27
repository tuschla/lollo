package app.milestone.qa

import android.Manifest
import android.app.Application
import android.content.Context
import android.location.LocationManager
import android.net.ConnectivityManager
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.milestone.AppClock
import app.milestone.AppSettings
import app.milestone.AppTheme
import app.milestone.DarkMode
import app.milestone.DistanceUnit
import app.milestone.Event
import app.milestone.GpsPoint
import app.milestone.M_PER_DEG
import app.milestone.PrescriptionView
import app.milestone.R
import app.milestone.ReadinessSignal
import app.milestone.RunSession
import app.milestone.RunTargetView
import app.milestone.WorkoutType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * A planned long run from the live screen over the finish screen to the saved run's
 * detail, on one 14.2 km loop: every theme in light and dark, then a large font, a
 * narrow phone, landscape, a tablet, right to left and a training hold. Route maps are
 * off (no tiles under Robolectric) but for the live screen's map look.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class ScreenshotRunDoneTest(private val look: Look) {

    data class Look(
        val name: String,
        val theme: AppTheme = AppTheme.Rose,
        val mode: DarkMode = DarkMode.Light,
        val font: Float = 1f,
        val qualifiers: String = "w412dp-h915dp-port-xhdpi",
        val hold: Boolean = false,
        val maps: Boolean = false,
    ) {
        override fun toString() = name
    }

    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
        shadowOf(ctx as Application).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.POST_NOTIFICATIONS,
        )
        shadowOf(ctx.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        // Offline: map tiles from the network land in a capture or not as it falls.
        shadowOf(ctx.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        AppSettings.setShowRouteMaps(ctx, look.maps)
        AppSettings.setTheme(ctx, look.theme)
        AppSettings.setDynamicAccent(ctx, false)
        useDarkMode(look.mode)
        QaHarness.legacyDistanceUnit(ctx, DistanceUnit.Km)
        RuntimeEnvironment.setQualifiers(look.qualifiers)
        RuntimeEnvironment.setFontScale(look.font)
    }

    @After
    fun tearDown() {
        QaHarness.teardown()
        RunSession.reset()
        QaHarness.freshProcess()
    }

    @Test
    fun capture() {
        val events = listOf(QaHarness.strengthProfile()) +
            if (look.hold) listOf(Event.SubmitReadiness(ReadinessSignal.Pain, 1.0, QaHarness.daysAgoAtMidday(0) - 4 * 3600)) else emptyList()
        QaHarness.seedLog(ctx, events)
        RunSession.followPlan(longRun)
        recordLoop()
        rule.launchOnTracker()
        rule.waitForIdle()
        rule.shot("rundone-live-$look")
        // The route on its way, as the finish screen draws it in.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithText(str(R.string.track_btn_stop)).performClick()
        rule.mainClock.advanceTimeBy(200)
        if (look.name == "rose-light") rule.shot("rundone-finish-drawing-$look")
        rule.mainClock.autoAdvance = true
        rule.waitForNode(finishScreen)
        rule.shot("rundone-finish-top-$look")
        rule.pickRating("effort-scale", 3)
        rule.shot("rundone-finish-$look")
        rule.saveRunAndAwait()
        rule.waitForNodeSettled(hasTestTag("run-trim"))
        rule.shot("rundone-detail-$look")
        rule.onNodeWithTag("run-log-type").scrollClearOfChrome()
        rule.shot("rundone-detail-more-$look")
    }

    companion object {
        private val longRun = PrescriptionView(
            exercise = "Long run", summary = "16 km · 5:30–6:00 /km (easy)", run_head = "16 km", face_lead = "16 km", run_head_km = 16.0,
            workout_type = WorkoutType.LongRun,
            run_target = RunTargetView(
                pace_fast_sec_per_km = 330, pace_slow_sec_per_km = 360, pace_label = "5:30–6:00 /km",
                hr_label = "≤ 146 bpm", effort_cue = "effort 3–4 of 10", effort_detail = "3–4 of 10",
            ),
        )

        /** 14.2 km out and back around a park, 5 s apart, each km a little faster than
         *  the one before it but the fifth. */
        private fun recordLoop() {
            val shape = List(400) { i ->
                val u = i / 399.0
                // East and north in units: a stem out, a loop, a stem back beside it.
                when {
                    u < 0.3 -> Pair(u / 0.3 * 3.0, u / 0.3 * 1.6 + 0.25 * sin(u / 0.3 * PI))
                    u < 0.75 -> ((u - 0.3) / 0.45 * 1.6 * PI).let { a -> Pair(3.0 + 0.9 * sin(a), 2.6 - 1.0 * cos(a)) }
                    else -> ((u - 0.75) / 0.25).let { v -> Pair(2.14 - v * 1.6, 2.3 - v * 1.5 + 0.2 * sin(v * PI)) }
                }
            }
            val length = shape.zipWithNext { a, b -> hypot(b.first - a.first, b.second - a.second) }.sum()
            val scale = 14_200.0 / length
            val pace = listOf(358, 354, 352, 350, 354, 348, 346, 350, 346, 344, 342, 340, 337, 331, 331)
            val t0 = AppClock.nowSec() - 6_000
            var at = 0.0
            var leg = 0
            var legStart = 0.0
            var t = 0L
            while (at < 14_200.0) {
                while (leg < shape.size - 2) {
                    val l = scale * hypot(shape[leg + 1].first - shape[leg].first, shape[leg + 1].second - shape[leg].second)
                    if (at <= legStart + l) break
                    legStart += l
                    leg++
                }
                val (a, b) = shape[leg] to shape[leg + 1]
                val f = (at - legStart) / (scale * hypot(b.first - a.first, b.second - a.second))
                val east = scale * (a.first + (b.first - a.first) * f)
                val north = scale * (a.second + (b.second - a.second) * f)
                val lon = 13.35 + east / (M_PER_DEG * cos(52.5 * PI / 180))
                RunSession.add(GpsPoint(52.5 + north / M_PER_DEG, lon, t0 + t, 5.0), (1_000L + t) * 1_000_000_000L)
                t += 5
                at += 5_000.0 / pace[(at / 1000).toInt()]
            }
            RunSession.recordingStarted()
        }

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = (
            AppTheme.entries.flatMap { t -> listOf(DarkMode.Light, DarkMode.Dark).map { Look("${t.name.lowercase()}-${it.suffix}", t, it) } } +
                listOf(
                    Look("map", maps = true),
                    Look("map-font200", font = 2f, maps = true),
                    Look("map-320dp", qualifiers = "w320dp-h640dp-port-xhdpi", maps = true),
                    Look("font200", font = 2f),
                    Look("320dp", qualifiers = "w320dp-h640dp-port-xhdpi"),
                    Look("320dp-font200", font = 2f, qualifiers = "w320dp-h640dp-port-xhdpi"),
                    Look("landscape", qualifiers = "w891dp-h411dp-land-xhdpi"),
                    Look("landscape-map", qualifiers = "w891dp-h411dp-land-xhdpi", maps = true),
                    Look("tablet", qualifiers = "w800dp-h1280dp-port-xhdpi"),
                    Look("rtl", qualifiers = "ar-w412dp-h915dp-port-xhdpi"),
                    Look("hold", hold = true),
                )
            ).map { arrayOf(it) }
    }
}
