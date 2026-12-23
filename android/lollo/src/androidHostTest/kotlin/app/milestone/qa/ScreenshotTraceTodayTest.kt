package app.milestone.qa

import android.content.Context
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.milestone.AppProcess
import app.milestone.AppSettings
import app.milestone.AppTheme
import app.milestone.DarkMode
import app.milestone.Event
import app.milestone.EventDispatcher
import app.milestone.ItemKind
import app.milestone.PrescriptionView
import app.milestone.R
import app.milestone.ReadinessSignal
import app.milestone.ResistanceModality
import app.milestone.TestClock
import app.milestone.setupStore
import app.milestone.straightTrack
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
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

/**
 * Today and the finish screen in the states a week goes through, from the real app over
 * the real core: `trace-…` images, and the behaviour no other test covers: the primary
 * action in view, one finish screen per session, Back, rotation and restart.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h915dp-xhdpi")
class ScreenshotTraceTodayTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() = QaHarness.reset(ctx)

    @After
    fun tearDown() = QaHarness.teardown()

    private fun look(theme: AppTheme = AppTheme.Rose, mode: DarkMode = DarkMode.Light) {
        AppSettings.setTheme(ctx, theme)
        AppSettings.setDynamicAccent(ctx, false)
        useDarkMode(mode)
    }

    private fun set(name: String, kg: Double, reps: Int, daysAgo: Int, k: Int = 0, hold: Int? = null): Event {
        val at = QaHarness.daysAgoAtMidday(daysAgo) + k * 180L
        return Event.LogSet(name, kg, reps, 8.0, at, at * 1000 + k, holdSec = hold)
    }

    /** Six weeks of a full barbell session three days a week, and two runs. */
    private fun lifterLog(runs: Boolean = true): List<Event> {
        val profile = (if (runs) QaHarness.hybridFiveKProfile() else QaHarness.strengthProfile())
        val main = listOf("Back squat" to 105.0, "Deadlift" to 125.0, "Bench press" to 75.0, "Cable row" to 55.0)
        return listOf(profile, Event.GeneratePlan(app.milestone.todayEpochDay() - 14)) +
            (listOf(39, 35, 32, 28, 25, 21, 18, 14, 11, 7, 4)).flatMapIndexed { i, d ->
                main.flatMapIndexed { m, (name, kg) -> List(3) { k -> set(name, kg + i * 1.25, 4, d, m * 4 + k) } }
            } + (if (runs) listOf(12, 9, 5, 2).map { d -> QaHarness.loggedRun(QaHarness.daysAgoAtMidday(d) - 18_000) } else emptyList())
    }

    private fun calisLog(): List<Event> = listOf(
        QaHarness.hybridTenKProfile().copy(resistanceModality = ResistanceModality.Calisthenics, runningDaysPerWeek = 2, runningKmPerWeek = 16.0, bodyweightKg = 72.0),
        Event.SetCalisthenicsRung(app.milestone.LadderId.HorizontalPush, 4, QaHarness.daysAgoAtMidday(20)),
        Event.SetCalisthenicsRung(app.milestone.LadderId.VerticalPull, 3, QaHarness.daysAgoAtMidday(20)),
        Event.GeneratePlan(app.milestone.todayEpochDay() - 7),
    ) + listOf(6, 4).flatMap { d ->
        List(3) { k -> set("Knee push-up", 0.0, 6 + k % 2, d, k) } + List(3) { k -> set("Assisted squat", 0.0, 9, d, 3 + k) } +
            List(3) { k -> set("Front plank", 0.0, 1, d, 6 + k, hold = 30 + 2 * (6 - d)) }
    }

    private fun loopRun(daysAgo: Int): Event {
        val at = QaHarness.daysAgoAtMidday(daysAgo)
        val points = straightTrack(640, firstAt = at).mapIndexed { i, p ->
            val a = i / 639.0 * 2 * Math.PI
            p.copy(lat = 47.0 + 0.008 * Math.sin(a), lon = 8.0 + 0.012 * Math.cos(a) + 0.003 * Math.sin(3 * a))
        }
        return Event.LogRunTrack(points = points, hrPctMax = 0.0, observedAt = at, entryId = at * 1000)
    }

    private val model get() = EventDispatcher.model.value!!

    private fun launchWith(events: List<Event>) {
        QaHarness.seedLog(ctx, events)
        rule.launchApp()
    }

    /** Move the clock to the first day whose session has [kind] and relaunch. */
    private fun onDayOf(kind: ItemKind) {
        val today = app.milestone.todayEpochDay()
        val day = (model.week_plan + model.next_week_plan).first { d -> d.epoch_day >= today && d.items.any { it.kind == kind } }.epoch_day
        goTo(day)
    }

    private fun goTo(day: Long) {
        val today = app.milestone.todayEpochDay()
        if (day == today) return
        QaHarness.killProcess()
        TestClock.offsetMillis += (day - today) * 86_400_000L
        rule.launchApp()
    }

    /** The primary action is on the screen above the bar as the app opens. */
    private fun assertActionInView() {
        rule.waitForNode(hasTestTag("plan-action-filled"))
        val b = rule.onNodeWithTag("plan-action-filled").fetchSemanticsNode()
        val bottom = b.positionInRoot.y + b.size.height
        assertTrue("the action ends at $bottom, the bar starts at ${rule.floatingBarTop()}", bottom <= rule.floatingBarTop())
    }

    private fun logAll(items: List<PrescriptionView>, plusKg: Double = 0.0) {
        val now = app.milestone.AppClock.nowSec()
        var id = now * 1_000
        val events = items.filter { it.kind == ItemKind.Lift }.flatMapIndexed { i, item ->
            val kg = item.load_kg ?: item.suggested_load_kg ?: item.added_kg ?: 40.0
            List(item.sets) { k ->
                Event.LogSet(
                    item.exercise, if (kg > 0) kg + plusKg else 0.0, item.reps_high.coerceAtLeast(1), 8.0, now - 6_600 + i * 900L + k * 170L, ++id,
                    holdSec = item.hold_high_sec.takeIf { item.timed_hold },
                )
            }
        }
        EventDispatcher.sendAll(events)
    }

    /** Log all but the last set outside the app, that one in the set loop, and finish. */
    private fun finishInLoop(plusKg: Double = 5.0) {
        lastSetInLoop(plusKg)
        rule.tapEditorPrimary()
        rule.waitForNode(hasTestTag("finish-screen"))
        rule.waitForIdle()
    }

    private fun lastSetInLoop(plusKg: Double) {
        val items = model.next_session!!.items
        val lastItem = items.last { it.kind == ItemKind.Lift }
        logAll(items.map { if (it === lastItem) it.copy(sets = it.sets - 1) else it }, plusKg)
        rule.waitForState { model.next_session?.items?.last { it.kind == ItemKind.Lift }?.sets_done == lastItem.sets - 1 }
        rule.openLoopFor(lastItem.exercise, set = lastItem.sets)
        rule.tapEditorPrimary()
        rule.waitForNode(hasText(str(R.string.log_primary_finish_session)))
        // A tap within the loop's repeat guard would be dropped as a double tap.
        TestClock.offsetMillis += app.milestone.LoopRepeatGuardMs
    }

    /** From the logger to the finish screen, frame by frame: Today is never what shows. */
    @Test
    fun finish_comesUpUnderTheLoggerWithoutTodayBetween() {
        look()
        launchWith(lifterLog())
        onDayOf(ItemKind.Lift)
        lastSetInLoop(5.0)
        // The core is still busy as the lifter taps.
        val busy = CompletableDeferred<Unit>()
        AppProcess.scope.launch { EventDispatcher.exclusive { busy.await(); null } }
        rule.mainClock.autoAdvance = false
        rule.tapEditorPrimary()
        var frames = 0
        while (rule.countOf(hasTestTag("editor-primary")) > 0) {
            assertTrue("the logger closes", ++frames < 2_000)
            if (frames == 60) busy.complete(Unit)
            rule.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(2)
        }
        assertEquals("the finish screen, the moment the logger is gone", 1, rule.countOf(hasTestTag("finish-screen")))
        assertEquals("Today under it", 0, rule.countOf(hasTestTag("nav-pill")))
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    private fun today(name: String, theme: AppTheme, mode: DarkMode) {
        look(theme, mode)
        launchWith(lifterLog())
        onDayOf(ItemKind.Lift)
        assertActionInView()
        rule.shot("trace-today-$name")
    }

    @Test fun lift_roseLight() = today("lift-rose-light", AppTheme.Rose, DarkMode.Light)
    @Test fun lift_roseDark() = today("lift-rose-dark", AppTheme.Rose, DarkMode.Dark)
    @Test fun lift_meadowLight() = today("lift-meadow-light", AppTheme.Meadow, DarkMode.Light)
    @Test fun lift_meadowDark() = today("lift-meadow-dark", AppTheme.Meadow, DarkMode.Dark)
    @Test fun lift_irisLight() = today("lift-iris-light", AppTheme.Iris, DarkMode.Light)
    @Test fun lift_irisDark() = today("lift-iris-dark", AppTheme.Iris, DarkMode.Dark)
    @Test fun lift_paperLight() = today("lift-paper-light", AppTheme.Paper, DarkMode.Light)
    @Test fun lift_paperDark() = today("lift-paper-dark", AppTheme.Paper, DarkMode.Dark)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun lift_small() = today("lift-small", AppTheme.Rose, DarkMode.Light)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun newcomer_small() {
        look()
        launchWith(listOf(QaHarness.strengthProfile()))
        assertActionInView()
        rule.shot("trace-today-newcomer-small")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun lift_narrow() {
        look()
        launchWith(lifterLog())
        onDayOf(ItemKind.Lift)
        rule.shot("trace-today-lift-320")
    }

    @Test
    fun lift_font200() {
        look()
        RuntimeEnvironment.setFontScale(2f)
        launchWith(lifterLog())
        onDayOf(ItemKind.Lift)
        rule.shot("trace-today-lift-font200")
    }

    @Test
    @Config(qualifiers = "w915dp-h411dp-land-xhdpi")
    fun lift_landscape() {
        look()
        launchWith(lifterLog())
        onDayOf(ItemKind.Lift)
        rule.shot("trace-today-lift-landscape")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-hdpi")
    fun lift_tablet() {
        look()
        launchWith(lifterLog())
        onDayOf(ItemKind.Lift)
        rule.shot("trace-today-lift-tablet")
    }

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h915dp-xhdpi")
    fun lift_rtl() {
        look()
        launchWith(lifterLog())
        onDayOf(ItemKind.Lift)
        rule.shot("trace-today-lift-rtl")
    }

    private fun calis(mode: DarkMode) {
        look(mode = mode)
        launchWith(calisLog())
        onDayOf(ItemKind.Lift)
        assertActionInView()
        rule.shot("trace-today-calis-${mode.suffix}")
    }

    @Test fun calis_light() = calis(DarkMode.Light)
    @Test fun calis_dark() = calis(DarkMode.Dark)

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun calis_small() {
        look()
        launchWith(calisLog())
        onDayOf(ItemKind.Lift)
        assertActionInView()
        rule.shot("trace-today-calis-small")
    }

    private fun run(mode: DarkMode) {
        look(mode = mode)
        launchWith(calisLog() + loopRun(3))
        onDayOf(ItemKind.Run)
        assertActionInView()
        rule.shot("trace-today-run-${mode.suffix}")
    }

    @Test fun run_light() = run(DarkMode.Light)
    @Test fun run_dark() = run(DarkMode.Dark)

    @Test
    fun run_quality() {
        look()
        val plan = app.milestone.todayEpochDay() - 21
        launchWith(
            listOf(QaHarness.tenKRunnerProfile(), Event.GeneratePlan(plan)) +
                (1..21).filter { it % 7 in listOf(0, 2, 4, 6) }.map { QaHarness.loggedRun(QaHarness.daysAgoAtMidday(it)) },
        )
        val days = model.week_plan + model.next_week_plan
        val day = days.firstOrNull { d -> d.items.any { (it.run_structure?.warmup_min ?: 0) > 0 } }
            ?: error(days.flatMap { d -> d.items.map { "${d.title} ${it.summary} ${it.run_structure}" } }.joinToString("\n"))
        goTo(day.epoch_day)
        assertActionInView()
        rule.shot("trace-today-run-tempo")
    }

    @Test
    fun rest_day() {
        look()
        launchWith(lifterLog(runs = false))
        val rest = model.week_plan.first { it.epoch_day > app.milestone.todayEpochDay() && it.items.isEmpty() }
        goTo(rest.epoch_day)
        rule.waitForNode(restDay)
        rule.shot("trace-today-rest")
    }

    @Test
    fun missed_session_offersItsMove() {
        look()
        launchWith(listOf(QaHarness.strengthProfile().copy(liftDaysPerWeek = 2), Event.GeneratePlan(app.milestone.todayEpochDay())))
        val rest = model.week_plan.first { it.epoch_day > app.milestone.todayEpochDay() && it.items.isEmpty() }
        goTo(rest.epoch_day)
        rule.waitForNode(restDay)
        rule.shot("trace-today-missed")
        assertEquals(1, rule.countOf(hasTestTag("missed-session")))
    }

    @Test
    fun hold_banner() {
        look()
        launchWith(lifterLog() + Event.SubmitReadiness(ReadinessSignal.Pain, 1.0, QaHarness.daysAgoAtMidday(0) - 4 * 3_600L))
        rule.shot("trace-today-hold")
    }

    @Test
    fun adjusted_note() {
        look()
        launchWith(lifterLog(runs = false) + Event.SubmitReadiness(ReadinessSignal.Illness, 1.0, QaHarness.daysAgoAtMidday(0) - 4 * 3_600L))
        rule.shot("trace-today-headcold")
    }

    @Test
    fun youth() {
        look()
        val monday = app.milestone.todayEpochDay()
        launchWith(
            listOf(
                QaHarness.youthProfile(),
                Event.LogActivity(app.milestone.ActivityKind.Sport, 45.0, vigorous = true, strengthening = false, observedAt = monday * 86_400L + 50_000L),
                Event.LogActivity(app.milestone.ActivityKind.Strength, 30.0, vigorous = false, strengthening = true, observedAt = (monday + 1) * 86_400L + 50_000L),
                QaHarness.loggedRun((monday + 2) * 86_400L + 30_000L),
            ),
        )
        goTo(monday + 3)
        rule.shot("trace-today-youth")
    }

    @Test
    fun setup_prompt() {
        look()
        QaHarness.seedLog(ctx, listOf(QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(0))))
        rule.launchApp()
        rule.shot("trace-today-setup")
    }

    @Test
    fun no_plan() {
        look()
        launchWith(listOf(QaHarness.strengthProfile(), Event.GeneratePlan(app.milestone.todayEpochDay()), Event.ClearPlan))
        rule.shot("trace-today-noplan")
    }

    private fun finish(name: String, theme: AppTheme = AppTheme.Rose, mode: DarkMode = DarkMode.Light, log: List<Event> = lifterLog()) {
        look(theme, mode)
        launchWith(log)
        onDayOf(ItemKind.Lift)
        finishInLoop()
        rule.shot("trace-finish-$name")
    }

    @Test
    fun finish_best_shownOnceAndClosedByBack() {
        finish("best-rose-light")
        assertTrue("scenario: a new best", model.session_done!!.bests.isNotEmpty())
        // It survives a recreated activity, on its saved state.
        lastScenario!!.recreate()
        rule.waitForNode(hasTestTag("finish-screen"))
        lastScenario!!.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForNode(hasTestTag("done-today"))
        assertEquals(0, rule.countOf(hasTestTag("finish-screen")))
        rule.shot("trace-today-done")
        // The mark on disk keeps a later "Done for now" or a restart from showing it again.
        assertTrue("the session's finish is marked shown", app.milestone.finishShown(ctx.setupStore(), app.milestone.todayEpochDay(), complete = true))
    }

    @Test fun finish_best_roseDark() = finish("best-rose-dark", mode = DarkMode.Dark)
    @Test fun finish_best_meadowLight() = finish("best-meadow-light", AppTheme.Meadow)
    @Test fun finish_best_meadowDark() = finish("best-meadow-dark", AppTheme.Meadow, DarkMode.Dark)
    @Test fun finish_best_irisLight() = finish("best-iris-light", AppTheme.Iris)
    @Test fun finish_best_irisDark() = finish("best-iris-dark", AppTheme.Iris, DarkMode.Dark)
    @Test fun finish_best_paperLight() = finish("best-paper-light", AppTheme.Paper)
    @Test fun finish_best_paperDark() = finish("best-paper-dark", AppTheme.Paper, DarkMode.Dark)
    @Test fun finish_calis() = finish("calis", log = calisLog())

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun finish_small() = finish("small")

    @Test
    @Config(qualifiers = "w915dp-h411dp-land-xhdpi")
    fun finish_landscape() = finish("landscape")

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land-hdpi")
    fun finish_tablet() = finish("tablet")

    @Test
    @Config(qualifiers = "ar-rEG-ldrtl-w411dp-h915dp-xhdpi")
    fun finish_rtl() = finish("rtl")

    @Test
    fun finish_font200() {
        RuntimeEnvironment.setFontScale(2f)
        finish("font200")
    }

    @Test
    fun newBest_isNamedAtTheSetThatMadeIt() {
        look()
        launchWith(lifterLog())
        onDayOf(ItemKind.Lift)
        rule.openLoopFor(model.next_session!!.items.first().exercise)
        rule.typeWeight("140")
        rule.tapEditorPrimary()
        rule.waitForState { model.lifts.last().observed_at > QaHarness.daysAgoAtMidday(1) }
        val best = checkNotNull(model.lifts.last().best) { "scenario: the planned set is a best" }
        rule.waitForNode(hasTestTag("new-best") and hasText("${best.measure} ${best.value.text}", substring = true))
        rule.shot("trace-log-best")
    }

    @Test
    fun finish_completesTheWeek() {
        look()
        launchWith(lifterLog(runs = false))
        val days = model.week_plan.filter { it.epoch_day >= app.milestone.todayEpochDay() && it.items.isNotEmpty() }.map { it.epoch_day }
        for (day in days) {
            goTo(day)
            if (day == days.last()) break
            logAll(model.next_session!!.items)
            rule.waitForState { model.session_done != null }
        }
        finishInLoop()
        val done = str(R.string.today_week_of_done, model.program!!.week, model.program!!.weeks_total)
        rule.waitForNode(hasText(done))
        rule.shot("trace-finish-week")
        rule.closeFinish()
        rule.waitForNode(hasText(done))
        rule.shot("trace-today-weekdone")
    }

    @Test
    fun finish_leftOpen_andReviewSetsOpensTheDay() {
        look()
        launchWith(lifterLog())
        onDayOf(ItemKind.Lift)
        val items = model.next_session!!.items.filter { it.kind == ItemKind.Lift }
        logAll(items.take(2))
        rule.waitForState { model.next_session!!.items.count { it.done } == 2 }
        rule.openLoopFor(items[2].exercise)
        rule.tapEditorPrimary()
        rule.waitForState { model.next_session!!.items.first { it.exercise == items[2].exercise }.sets_done == 1 }
        rule.waitForNode(hasText(str(R.string.log_set_done)))
        rule.onNode(hasText(str(R.string.log_set_done))).performClick()
        rule.waitForNode(hasTestTag("finish-screen"))
        rule.shot("trace-finish-open")
        rule.onNode(hasText(str(R.string.finish_review))).performClick()
        rule.waitForState { app.milestone.HistoryFocus.liftDay.value == null }
        rule.waitForIdle()
        assertTrue("the day's sheet lists the sets", rule.screenTexts().any { items[0].exercise in it })
        rule.shot("trace-finish-review")
    }
}
