package app.milestone.qa

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import app.milestone.ActiveRunStore
import app.milestone.InterruptedRun
import app.milestone.R
import app.milestone.ResumeOffer
import app.milestone.RunSession
import app.milestone.TestClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The offers of an interrupted run and the discard's confirmation at 200 % font on a
 * 320 dp phone, upright and in landscape: every button is whole and at least 48 dp
 * each way, the text is whole or scrolls, and no word is broken.
 */
@RunWith(RobolectricTestRunner::class)
class InterruptedRunDialogLayoutTest {

    @get:Rule
    val rule = createAppComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
        QaHarness.clearSidecar(ctx)
        QaHarness.seedLog(ctx, listOf(QaHarness.fiveKRunnerProfile()))
        RuntimeEnvironment.setFontScale(2f)
    }

    @After
    fun tearDown() {
        QaHarness.teardown()
        RunSession.reset()
        QaHarness.clearSidecar(ctx)
        QaHarness.freshProcess()
    }

    private fun startAfter(hours: Long) {
        QaHarness.seedRecordingRun()
        ActiveRunStore.begin()
        RunSession.points.value.forEach { ActiveRunStore.append(it, RunSession.isSegmentStart(it)) }
        QaHarness.killProcess()
        TestClock.offsetMillis += hours * 3_600_000L
        rule.launchApp()
    }

    /** The offer to save, the same asked on Start, the discard's confirmation, and the
     *  offer of an unreadable run, and the offer to resume. */
    private fun assertDialogsFit() {
        startAfter(hours = 12)
        assertFits(R.string.main_old_run_title, R.string.main_discard, R.string.main_old_run_later, R.string.main_old_run_review)
        tap(R.string.main_old_run_later)
        ResumeOffer.askBeforeNewRun()
        rule.waitForNode(hasText(str(R.string.main_old_run_first_message)))
        assertFits(R.string.main_old_run_title, R.string.main_discard, R.string.main_old_run_later, R.string.main_old_run_review)
        tap(R.string.main_discard)
        assertFits(R.string.track_discard_title, R.string.main_cancel, R.string.log_discard_confirm)
        for (beforeNewRun in listOf(false, true)) {
            ResumeOffer.raise(InterruptedRun(track = null, beforeNewRun))
            rule.waitForNode(hasText(str(if (beforeNewRun) R.string.main_unreadable_run_first_message else R.string.main_unreadable_run_message)))
            assertFits(R.string.main_unreadable_run_title, R.string.main_discard, R.string.main_old_run_later, R.string.track_btn_try_again)
        }
        QaHarness.killProcess()
        QaHarness.clearSidecar(ctx)
        startAfter(hours = 0)
        assertFits(R.string.main_resume_run_title, R.string.main_discard, R.string.track_action_resume)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun upright() = assertDialogsFit()

    @Test
    @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun landscape() = assertDialogsFit()

    private val inDialog get() = hasAnyAncestor(isDialog())

    private fun tap(label: Int) = rule.onNode(hasText(str(label)) and hasClickAction() and inDialog).performClick()

    private fun assertFits(title: Int, vararg buttons: Int) {
        rule.waitForNode(hasText(str(title)))
        rule.waitForIdle()
        val problems = ArrayList<String>()
        val least = with(rule.density) { UxInvariants.MIN_TOUCH.toPx() } - 1f
        val placed = buttons.map { label ->
            val node = rule.onNode(hasText(str(label)) and hasClickAction() and inDialog).fetchSemanticsNode()
            val seen = node.boundsInRoot
            val touch = node.touchBoundsInRoot
            // boundsInRoot is what the window shows of the button, size what it laid out.
            if (seen.width < node.size.width - 1f || seen.height < node.size.height - 1f) problems += "\"${str(label)}\" is cut: $seen of ${node.size}"
            if (touch.width < least || touch.height < least) problems += "\"${str(label)}\" takes touches on ${touch.size} px"
            seen
        }
        for (i in placed.indices) for (j in i + 1 until placed.size) {
            if (placed[i].overlaps(placed[j])) problems += "\"${str(buttons[i])}\" lies on \"${str(buttons[j])}\""
        }
        rule.onAllNodes(hasScrollAction() and inDialog, useUnmergedTree = true).fetchSemanticsNodes().forEach {
            if (it.boundsInRoot.height < least) problems += "the text scrolls in ${it.boundsInRoot.height} px"
        }
        rule.onAllNodes(isDialog(), useUnmergedTree = true).fetchSemanticsNodes().flatMap(::flatten).forEach { node ->
            val layouts = ArrayList<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.forEach { if (it.cutsOffText) problems += "cut off: ${text(node)}" else if (it.splitsAWord) problems += "a word is split: ${text(node)}" }
        }
        assertEquals("\"${str(title)}\"", emptyList<String>(), problems)
    }

    private fun text(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString { "\"${it.text}\"" }
}
