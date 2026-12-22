package app.milestone.qa

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.milestone.AppSettings
import app.milestone.AppTheme
import app.milestone.DarkMode
import app.milestone.DistanceUnit
import app.milestone.Event
import app.milestone.EventDispatcher
import app.milestone.GoalDistance
import app.milestone.R
import app.milestone.runDistLabel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Every form, settings page and reading sheet from the real app, in each [Look]:
 * `forms-<screen>-<look>`, and `-end` for the foot of one that scrolls. Recorded like
 * [ScreenshotTest].
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class ScreenshotFormsTest(private val look: Look) {

    data class Look(
        val name: String,
        val theme: AppTheme = AppTheme.Meadow,
        val mode: DarkMode = DarkMode.Light,
        val font: Float = 1f,
        val qualifiers: String = "w411dp-h915dp-port-xhdpi",
    ) {
        override fun toString() = name
    }

    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
        AppSettings.setTheme(ctx, look.theme)
        AppSettings.setDynamicAccent(ctx, false)
        useDarkMode(look.mode)
        QaHarness.legacyDistanceUnit(ctx, DistanceUnit.Km)
        RuntimeEnvironment.setQualifiers(look.qualifiers)
        RuntimeEnvironment.setFontScale(look.font)
    }

    @After
    fun tearDown() = QaHarness.teardown()

    private fun byId(id: Int) = SemanticsMatcher("semantics id $id") { it.id == id }

    /** Capture the screen, then its foot when its topmost window scrolls. */
    private fun page(name: String) {
        rule.shot("forms-$name-$look")
        val scroller = rule.onAllNodes(
            SemanticsMatcher("vertical scroller") {
                SemanticsActions.ScrollBy in it.config && SemanticsProperties.VerticalScrollAxisRange in it.config
            },
        ).fetchSemanticsNodes().lastOrNull() ?: return
        val range = scroller.config[SemanticsProperties.VerticalScrollAxisRange]
        if (range.maxValue() <= range.value()) return
        repeat(6) {
            rule.onNode(byId(scroller.id), useUnmergedTree = true).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 20_000f) }
            rule.waitForIdle()
        }
        rule.shot("forms-$name-end-$look")
    }

    private fun launch(vararg more: Event, profile: Event = QaHarness.hybridFiveKProfile().copy(ageYears = 34.0)) {
        QaHarness.seedLog(
            ctx,
            listOf(profile, QaHarness.loggedSquat(QaHarness.daysAgoAtMidday(3)), QaHarness.loggedRun(QaHarness.daysAgoAtMidday(2))) + more,
        )
        rule.launchApp()
    }

    private fun openFromChooser(titleRes: Int) {
        rule.openLogChooser()
        val row = hasText(str(titleRes)) and hasClickAction()
        if (rule.countOf(row) == 0) {
            rule.onNodeWithText(str(R.string.log_chooser_more)).scrollClearOfChrome().performClick()
            rule.waitForIdle()
        }
        // Under 18 Today's card has an action of the same name under the sheet.
        rule.onAllNodes(row).onLast().scrollClearOfChrome().performClick()
        rule.waitForNodeSettled(hasTestTag("editor-primary"))
    }

    private fun tap(matcher: SemanticsMatcher) {
        rule.onAllNodes(matcher and hasClickAction()).onFirst().scrollClearOfChrome().performClick()
        rule.waitForIdle()
    }

    private fun openProfile() {
        rule.selectTab(str(R.string.main_dest_profile))
        rule.waitForIdle()
    }

    private fun scrollProfileTo(text: String) {
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText(text))
        rule.waitForIdle()
    }

    @Test
    fun chooser() {
        launch()
        rule.openLogChooser()
        rule.shot("forms-chooser-$look")
        tap(hasText(str(R.string.log_chooser_more)))
        page("chooser-more")
    }

    @Test
    fun checkins() {
        launch()
        openFromChooser(R.string.main_morning_checkin_title)
        rule.pickRating("checkin-sleep", 4)
        rule.pickRating("checkin-soreness", 2)
        scrollToTop()
        page("morning")
        rule.tapEditorPrimary()
        rule.waitForIdle()
        openFromChooser(R.string.main_weekly_checkin_title)
        rule.pickRating("weekly-failed", 1)
        scrollToTop()
        page("weekly")
    }

    private fun scrollToTop() {
        val scroller = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).fetchSemanticsNodes().last()
        val from = scroller.config[SemanticsProperties.VerticalScrollAxisRange].value()
        rule.onNode(byId(scroller.id), useUnmergedTree = true).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -from) }
        rule.waitForIdle()
    }

    @Test
    fun pain() {
        launch()
        openFromChooser(R.string.main_report_pain)
        tap(hasText(str(R.string.log_pain_area_left_knee)))
        rule.pickRating("pain-severity", 4)
        scrollToTop()
        page("pain")
    }

    @Test
    fun runEditor() {
        launch()
        openFromChooser(R.string.main_log_run_title)
        for (key in "8.5") {
            val name = if (key == '.') hasContentDescription(str(R.string.ui_cd_decimal_point)) else hasText("$key")
            rule.onAllNodes(name and hasClickAction()).onFirst().performClick()
        }
        rule.shot("forms-run-keypad-$look")
        scrollToTop()
        page("run")
        rule.onAllNodes(hasContentDescription(str(R.string.main_close)) and hasClickAction()).onLast().performClick()
        rule.waitForNodeSettled(isDialog() and hasAnyDescendant(hasText(str(R.string.log_discard_title))))
        rule.shot("forms-dialog-discard-$look")
    }

    @Test
    fun reviewAndSignal() {
        launch()
        openFromChooser(R.string.main_session_review_title)
        tap(hasText(str(R.string.log_switch_off_day)))
        page("review")
        rule.tapEditorPrimary()
        rule.waitForIdle()
        openFromChooser(R.string.main_advanced_signal_title)
        page("signal")
    }

    @Test
    fun freeSet() {
        launch()
        openFromChooser(R.string.main_log_set_title)
        page("set")
        val dialogs = rule.countOf(isDialog())
        rule.onAllNodes(hasText(str(R.string.log_today), substring = true) and hasClickAction()).onLast().scrollClearOfChrome().performClick()
        rule.waitUntil(15_000) { rule.countOf(isDialog()) > dialogs }
        rule.waitForIdle()
        rule.shot("forms-dialog-date-$look")
    }

    @Test
    fun activity() {
        launch(profile = QaHarness.youthProfile())
        openFromChooser(R.string.activity_editor_title)
        page("activity")
    }

    @Test
    fun profile() {
        launch()
        openProfile()
        page("profile")
        scrollProfileTo(str(R.string.main_overline_during_training))
        rule.shot("forms-profile-mid-$look")
        scrollProfileTo(str(R.string.main_clear_all_data))
        tap(hasText(str(R.string.main_clear_all_data)))
        rule.waitForNodeSettled(isDialog())
        rule.shot("forms-dialog-clear-$look")
    }

    @Test
    fun planAnswers() {
        launch()
        openProfile()
        rule.openPlanAnswers()
        rule.shot("forms-answers-$look")
        scrollProfileTo(str(R.string.setup_section_health))
        rule.shot("forms-answers-mid-$look")
    }

    private fun calculator(titleRes: Int, name: String) {
        openProfile()
        scrollProfileTo(str(titleRes))
        tap(hasText(str(titleRes)))
        rule.waitForNodeSettled(hasTestTag("calc-result"))
        page("calc-$name")
    }

    private val queries = arrayOf<Event>(
        Event.ComputeHrZones(34.0, 52.0),
        Event.PlanHypertrophyMeso("chest", 5, notGrowing = false, recoveringEasily = true),
        Event.ComputeProtein(80.0, masters = false, deficit = true),
        Event.PredictRace(5000.0, 22 * 60.0, 10000.0, 40.0, 6),
    )

    @Test fun race() { launch(*queries); calculator(R.string.main_tool_race_title, "race") }
    @Test fun volume() { launch(*queries); calculator(R.string.main_tool_volume_title, "volume") }
    @Test fun protein() { launch(*queries); calculator(R.string.main_tool_protein_title, "protein") }
    @Test fun hrZones() { launch(*queries); calculator(R.string.main_tool_hr_title, "hr") }

    private fun openReferences() {
        launch(*queries)
        openProfile()
        val row = str(R.string.main_evidence_references_title)
        scrollProfileTo(row)
        tap(hasText(row))
    }

    /** The first group open and its first card explained. */
    private fun explainFirstCard() {
        tap(hasText(EventDispatcher.model.value!!.guidance.first().section))
        tap(hasContentDescription(str(R.string.main_details), substring = true))
    }

    @Test
    fun evidence() {
        openReferences()
        page("references")
        explainFirstCard()
        rule.shot("forms-references-open-$look")
        tap(hasContentDescription(str(R.string.main_evidence_legend_title)))
        page("legend")
    }

    @Test
    fun glossary() {
        openReferences()
        explainFirstCard()
        tap(hasText(str(R.string.main_glossary_1rm_term)))
        page("glossary")
    }

    @Test
    fun setup() {
        rule.launchAppExpectingSetup()
        GuidedSetupWalk.walk(rule) { screen ->
            if (screen.name in listOf("train", "days", "run-now", "about", "health", "review")) page("setup-${screen.name}")
        }
    }

    @Test
    fun runWithoutHistory() {
        QaHarness.seedLog(
            ctx,
            listOf(
                QaHarness.strengthProfile().copy(goalDistance = GoalDistance.FiveK, runningDaysPerWeek = 3, runningKmPerWeek = 20.0),
                QaHarness.gpsTenK(QaHarness.daysAgoAtMidday(1)),
            ),
        )
        rule.launchApp()
        rule.selectTab(str(R.string.main_dest_history))
        rule.waitForIdle()
        val row = hasText(runDistLabel(10.1, DistanceUnit.Km), substring = true) and hasClickAction()
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(row)
        rule.onAllNodes(row).onLast().scrollClearOfChrome().performClick()
        rule.waitForNodeSettled(hasTestTag("run-trim"))
        page("run-detail-first")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks(): List<Array<Any>> = (
            listOf(AppTheme.Meadow, AppTheme.Paper).flatMap { t ->
                listOf(DarkMode.Light, DarkMode.Dark).map { Look("${t.name.lowercase()}-${it.suffix}", t, it) }
            } + listOf(
                Look("font200", font = 2f),
                Look("320dp", qualifiers = "w320dp-h640dp-port-xhdpi"),
                Look("320dp-font200", font = 2f, qualifiers = "w320dp-h640dp-port-xhdpi"),
                Look("landscape", qualifiers = "w891dp-h411dp-land-xhdpi"),
                Look("rtl", qualifiers = "ar-w411dp-h915dp-port-xhdpi"),
            )
            ).map { arrayOf(it) }
    }
}
