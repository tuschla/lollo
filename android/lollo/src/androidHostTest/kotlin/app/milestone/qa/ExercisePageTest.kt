package app.milestone.qa

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.milestone.Event
import app.milestone.R
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The records of the Lifts side and the page of one exercise, in the real app over the
 *  real core: how it is reached, what it states and where closing it leads. */
@RunWith(RobolectricTestRunner::class)
class ExercisePageTest {

    @get:Rule
    val rule = createEmptyComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() = QaHarness.reset(ctx)

    @After
    fun tearDown() {
        QaHarness.teardown()
        QaHarness.freshProcess()
    }

    private fun openHistory(profile: Event.SetProfile) {
        fun day(daysAgo: Int, vararg sets: Triple<String, Double, Int>) = sets.mapIndexed { i, (name, kg, reps) ->
            val t = QaHarness.daysAgoAtMidday(daysAgo, i * 180L)
            Event.LogSet(name, kg, reps, 8.0, t, t * 1000)
        }
        QaHarness.seedLog(
            ctx,
            listOf(profile) + day(8, Triple("Back Squat", 100.0, 5), Triple("Pull-up", 0.0, 8)) +
                day(4, Triple("Back Squat", 110.0, 5), Triple("Pull-up", 0.0, 10)) + day(1, Triple("Back Squat", 105.0, 5)),
        )
        rule.launchApp()
        rule.selectTab(str(R.string.main_dest_history))
    }

    private val page = hasTestTag("exercise-page")
    private fun onPage(text: String) = rule.onAllNodes(hasText(text, substring = true) and hasAnyAncestor(page))

    /** History, then the record: the second tap is on the figure itself. */
    @Test
    fun aRecordIsOnHistoryAndOpensItsExercise() {
        openHistory(QaHarness.strengthProfile())
        rule.scrollToText("Back Squat")
        val cells = rule.onAllNodesWithTag("history-record")
        cells.assertCountEquals(2)
        val squat = rule.onAllNodes(hasTestTag("history-record") and hasText("Back Squat")).onFirst()
        squat.assert(hasText("135.7 kg"))
        rule.onAllNodes(hasTestTag("history-record") and hasText("Pull-up") and hasText("10 reps")).assertCountEquals(1)
        squat.scrollClearOfChrome().performClick()
        rule.waitForNode(page)
        onPage("110 kg × 5, 2 reps left").assertCountEquals(1)
        // One chart that says what it shows, the best and its day.
        rule.onAllNodes(hasContentDescription("Estimated max per training day, kg", substring = true) and hasContentDescription("best 135.7 kg on Sep 17", substring = true)).assertCountEquals(1)
        rule.onAllNodes(hasClickAction() and hasAnyAncestor(page) and hasText("1 × 5 @", substring = true)).assertCountEquals(3)
        onPage(str(R.string.history_new_best)).assertCountEquals(1)
    }

    /** A session opens its exercise and the exercise a session; closing the later one
     *  shows the other again. */
    @Test
    fun sessionAndExerciseOpenEachOther() {
        openHistory(QaHarness.strengthProfile())
        val row = hasText("Back Squat, Pull-up") and hasClickAction()
        rule.scrollToText("Back Squat, Pull-up")
        rule.onAllNodes(row).onFirst().scrollClearOfChrome().performClick()
        rule.waitForNode(hasTestTag("lift-exercise-open"))
        rule.onAllNodes(hasTestTag("lift-exercise-open") and hasText("Pull-up")).onFirst().performClick()
        rule.waitForNode(page)
        onPage(str(R.string.history_exercise_reps)).onFirst().assertExists()
        closeSheet()
        rule.waitForNode(hasTestTag("lift-session-delete"))
        rule.assertCountEventually(page, 0)
        closeSheet()
        rule.assertCountEventually(hasTestTag("lift-session-delete"), 0)
    }

    private fun closeSheet() {
        rule.onAllNodes(hasContentDescription(sheetScrimLabel) and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    /** Two everyday names of one exercise share its record, and its page has the sets of both. */
    @Test
    fun thePageOfARecordHasTheSetsOfEveryName() {
        fun day(daysAgo: Int, name: String, reps: Int) = QaHarness.daysAgoAtMidday(daysAgo).let { Event.LogSet(name, 0.0, reps, 8.0, it, it * 1000) }
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile(), day(4, "Push ups", 12), day(2, "Full push-up", 14)))
        rule.launchApp()
        rule.selectTab(str(R.string.main_dest_history))
        val record = hasTestTag("history-record") and hasText("14 reps")
        rule.scrollTodayTo(record)
        rule.onNode(record).scrollClearOfChrome().performClick()
        rule.waitForNode(page)
        onPage(plural(R.plurals.history_sessions, 2, 2)).assertCountEquals(1)
    }

    /** Today's Progress card is of one lift, and opens that lift's page over History. */
    @Test
    fun theProgressCardOpensItsLift() {
        openHistory(QaHarness.strengthProfile())
        rule.selectTab(str(R.string.main_dest_today))
        val card = hasClickAction() and hasText(str(R.string.main_e1rm_title, "Back Squat"))
        rule.scrollTodayTo(card)
        rule.onNode(card).scrollClearOfChrome().performClick()
        rule.waitForNode(page)
        onPage("110 kg × 5, 2 reps left").assertCountEquals(1)
    }

    /** Under 18 there is no record and no chart to chase, only the sessions. */
    @Test
    fun under18_theExerciseHasItsSessionsAlone() {
        openHistory(QaHarness.youthProfile())
        rule.scrollToText("Back Squat, Pull-up")
        rule.onAllNodesWithTag("history-record").assertCountEquals(0)
        rule.onAllNodes(hasText("Back Squat, Pull-up") and hasClickAction()).onFirst().scrollClearOfChrome().performClick()
        rule.waitForNode(hasTestTag("lift-exercise-open"))
        rule.onAllNodesWithTag("lift-exercise-open").onFirst().performClick()
        rule.waitForNode(page)
        onPage(str(R.string.history_exercise_max)).assertCountEquals(0)
        rule.onAllNodes(hasClickAction() and hasAnyAncestor(page) and hasText("1 × 5 @", substring = true)).assertCountEquals(3)
    }
}
