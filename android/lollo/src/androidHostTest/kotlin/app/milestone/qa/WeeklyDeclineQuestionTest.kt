package app.milestone.qa

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.milestone.AppClock
import app.milestone.CoreConstants
import app.milestone.Event
import app.milestone.EventDispatcher
import app.milestone.HoldReason
import app.milestone.R
import app.milestone.ReadinessSignal
import app.milestone.epochDayShortLabel
import app.milestone.todayEpochDay
import app.milestone.train_blocked
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The weekly check-in's question about an unexplained drop in performance, over the
 * real core: what each answer sends, the hold it raises on Today, and the two ways
 * that hold ends.
 */
@RunWith(RobolectricTestRunner::class)
class WeeklyDeclineQuestionTest {

    @get:Rule
    val rule = createAppComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        rule.launchApp()
    }

    @After
    fun tearDown() = QaHarness.teardown()

    private fun tap(matcher: SemanticsMatcher, index: Int = 0) {
        rule.onAllNodes(matcher and hasClickAction())[index].scrollClearOfChrome().performClick()
        rule.waitForIdle()
    }

    private fun tap(@StringRes label: Int) = tap(hasText(str(label)))

    private fun openWeekly() {
        rule.openLogChooser()
        tap(R.string.main_weekly_checkin_title)
        rule.waitForNode(hasTestTag("weekly-failed"))
    }

    private fun answer(@StringRes label: Int) = rule.onAllNodes(hasText(str(label)) and hasClickAction())[DECLINE]

    private fun answerDecline(@StringRes label: Int) = tap(hasText(str(label)), DECLINE)

    private fun checkins() = journeyLog().filter { it.variant == "SubmitWeeklyCheckin" }.map { it.payload }

    private fun save(): JsonObject {
        val before = checkins().size
        rule.tapEditorPrimary()
        rule.waitForState { checkins().size == before + 1 }
        rule.waitForIdle()
        return checkins().last()
    }

    private fun held() = EventDispatcher.model.value!!.hold_reason

    private fun raiseHold() {
        openWeekly()
        tap(R.string.log_weekly_sign_mood)
        answerDecline(R.string.log_yes)
        tap(R.string.log_clinical_decline_tired)
        val sent = save()
        assertEquals("${CoreConstants.NFOR_DECLINE_WEEKS}", sent["decline_weeks"].toString())
        assertEquals("2", sent["suppressed_wellness_domains"].toString())
        assertFalse("no lighter week reported: $sent", sent.containsKey("despite_deload"))
        rule.waitForState { held() == HoldReason.Overtraining }
    }

    @Test
    fun aDeclineWithTwoSignsPausesTraining_untilALaterCheckinSaysNo() {
        raiseHold()
        rule.waitForNode(hasText(str(R.string.main_hold_reason_overtraining)))
        rule.waitForNode(hasText(str(R.string.main_hold_paused_overtraining)))

        // Neither the all-clear nor a check-in that leaves the question blank ends it.
        openWeekly()
        rule.onNode(hasText(str(R.string.log_weekly_nothing)) and hasClickAction()).performClick()
        rule.waitForState { checkins().size == 2 }
        rule.waitForIdle()
        assertEquals(HoldReason.Overtraining, held())
        openWeekly()
        tap(R.string.log_weekly_sign_sleep)
        save()
        assertEquals(HoldReason.Overtraining, held())

        openWeekly()
        val today = todayEpochDay()
        rule.onNode(hasText(str(R.string.log_clinical_decline_paused, epochDayShortLabel(today, today)))).performScrollTo().assertIsDisplayed()
        answerDecline(R.string.log_no)
        save()
        rule.waitForState { !EventDispatcher.model.value!!.train_blocked }
    }

    @Test
    fun theBannerDeletesTheCheckinThatRaisedTheHold() {
        raiseHold()
        rule.waitForNode(hasText(str(R.string.log_weekly_clear)) and hasClickAction())
        rule.onNode(hasText(str(R.string.log_weekly_clear)) and hasClickAction()).performClick()
        rule.waitForNode(hasText(str(R.string.log_weekly_clear_body_pause)))
        rule.onNode(hasText(str(R.string.log_weekly_clear_confirm)) and hasClickAction()).performClick()
        rule.waitForState { !EventDispatcher.model.value!!.train_blocked }
        assertEquals("ClearWeeklyCheckin", journeyLog().last().variant)
    }

    private fun banner(@StringRes label: Int) = hasText(str(label)) and hasClickAction()

    /** The banner offers deleting the check-in, says what ends the pause, and the
     *  delete ends it. */
    private fun assertBannerDeletesTheCheckin(reason: HoldReason) {
        rule.waitForState { held() == reason }
        rule.waitForNode(banner(R.string.log_weekly_clear))
        rule.waitForNode(hasText(str(R.string.main_hold_paused_weekly)))
        assertEquals(0, rule.countOf(banner(R.string.main_logged_by_mistake)))
        assertEquals(0, rule.countOf(banner(R.string.main_hold_review_health)))
        rule.onNode(banner(R.string.log_weekly_clear)).performClick()
        rule.waitForNode(banner(R.string.log_weekly_clear_confirm))
        rule.onNode(banner(R.string.log_weekly_clear_confirm)).performClick()
        rule.waitForState { !EventDispatcher.model.value!!.train_blocked }
    }

    private fun reportWeekly(question: Int) {
        openWeekly()
        tap(hasText(str(R.string.log_yes)), question)
        save()
    }

    private fun reportBoneStressReading() {
        EventDispatcher.send(Event.SubmitReadiness(ReadinessSignal.BoneStress, 1.0, AppClock.nowSec()))
        rule.waitForNode(banner(R.string.main_logged_by_mistake))
    }

    private fun clearReadings() {
        rule.onNode(banner(R.string.main_logged_by_mistake)).performClick()
        rule.waitForNode(hasText(str(R.string.main_clear_readiness_title)))
        rule.onNode(banner(R.string.main_clear)).performClick()
        rule.waitForState { journeyLog().last().variant == "ClearReadiness" }
    }

    @Test
    fun theBannerDeletesTheCheckinThatReportedBonePain() {
        reportWeekly(BONE_PAIN)
        assertBannerDeletesTheCheckin(HoldReason.MedicalSignal)
    }

    @Test
    fun theBannerDeletesTheCheckinThatReportedLowEnergy() {
        reportWeekly(REDS)
        assertBannerDeletesTheCheckin(HoldReason.Reds)
    }

    @Test
    fun theBannerDeletesTheCheckinThatReportedCompulsiveExercise() {
        reportWeekly(COMPULSIVE)
        assertBannerDeletesTheCheckin(HoldReason.Reds)
    }

    @Test
    fun aReadingsPauseKeepsItsOwnButton() {
        reportBoneStressReading()
        assertEquals(0, rule.countOf(banner(R.string.log_weekly_clear)))
        clearReadings()
        rule.waitForState { !EventDispatcher.model.value!!.train_blocked }
    }

    /** The reading is named first; once it is cleared the banner turns to the
     *  check-in. */
    @Test
    fun withBothSources_theButtonActsOnTheOneTheBannerNames() {
        reportWeekly(BONE_PAIN)
        rule.waitForNode(banner(R.string.log_weekly_clear))
        reportBoneStressReading()
        assertEquals(0, rule.countOf(banner(R.string.log_weekly_clear)))
        clearReadings()
        assertBannerDeletesTheCheckin(HoldReason.MedicalSignal)
    }

    /** Deleting a later check-in that left the question blank ends the pause too, and
     *  the dialog says so. */
    @Test
    fun deletingALaterCheckinSaysThatThePauseEnds() {
        raiseHold()
        openWeekly()
        tap(R.string.log_weekly_sign_sleep)
        save()
        openWeekly()
        // The banner behind the sheet has the same action, before the sheet's.
        val delete = hasText(str(R.string.log_weekly_clear)) and hasClickAction()
        tap(delete, rule.countOf(delete) - 1)
        rule.waitForNode(hasText(str(R.string.log_weekly_clear_body_pause)))
    }

    @Test
    fun withoutAPause_theDeleteDialogNamesNone() {
        openWeekly()
        tap(R.string.log_weekly_sign_sleep)
        save()
        openWeekly()
        tap(R.string.log_weekly_clear)
        rule.waitForNode(hasText(str(R.string.log_weekly_clear_body)))
    }

    /** With bone pain reported as well, a no to the decline alone keeps training
     *  paused, and the bone question says why. */
    @Test
    fun aNoToTheDeclineKeepsThePauseForBonePain() {
        openWeekly()
        tap(R.string.log_weekly_sign_mood)
        tap(hasText(str(R.string.log_yes)), BONE_PAIN)
        answerDecline(R.string.log_yes)
        tap(R.string.log_clinical_decline_tired)
        save()
        rule.waitForState { held() == HoldReason.MedicalSignal }

        openWeekly()
        assertEquals(1, rule.countOf(hasText(str(R.string.log_clinical_screen_paused))))
        answerDecline(R.string.log_no)
        assertEquals("true", save()["bone_pain_red_flag"].toString())
        assertEquals(HoldReason.MedicalSignal, held())

        openWeekly()
        tap(hasText(str(R.string.log_no)), BONE_PAIN)
        save()
        rule.waitForState { !EventDispatcher.model.value!!.train_blocked }
    }

    @Test
    fun oneSignAfterALighterWeekPausesTraining() {
        openWeekly()
        tap(R.string.log_weekly_sign_sleep)
        answerDecline(R.string.log_yes)
        tap(R.string.log_clinical_decline_lighter_week)
        val sent = save()
        assertEquals("1", sent["suppressed_wellness_domains"].toString())
        assertEquals("true", sent["despite_deload"].toString())
        rule.waitForState { held() == HoldReason.Overtraining }
    }

    @Test
    fun leftUnanswered_theQuestionSendsNothing() {
        openWeekly()
        tap(R.string.log_weekly_sign_sleep)
        assertEquals("asked only under a yes", 0, rule.countOf(hasText(str(R.string.log_clinical_decline_tired))))
        val sent = save()
        for (field in listOf("decline_weeks", "suppressed_wellness_domains", "despite_deload")) {
            assertFalse("$field: $sent", sent.containsKey(field))
        }
        assertEquals(null, held())
    }

    /** What was switched on under a "Yes" is not sent once the answer is "No". */
    @Test
    fun aYesTakenBackSendsNo_andTheChosenAnswerIsSpoken() {
        openWeekly()
        assertEquals(
            1,
            rule.countOf(hasText(str(R.string.log_clinical_decline_q, CoreConstants.NFOR_DECLINE_WEEKS))),
        )
        val radio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        for (label in listOf(R.string.log_no, R.string.log_yes)) answer(label).assert(radio).assertIsNotSelected()
        answerDecline(R.string.log_yes)
        answer(R.string.log_yes).assertIsSelected()
        tap(R.string.log_clinical_decline_tired)
        tap(R.string.log_clinical_decline_lighter_week)
        answerDecline(R.string.log_no)
        answer(R.string.log_no).assertIsSelected()
        val sent = save()
        assertEquals("0", sent["decline_weeks"].toString())
        assertFalse("$sent", sent.containsKey("suppressed_wellness_domains") || sent.containsKey("despite_deload"))
        assertEquals(null, held())
    }

    private companion object {
        /** The question's place among the check-in's No / Yes questions. */
        const val DECLINE = 3
        const val COMPULSIVE = 0
        const val BONE_PAIN = 1
        const val REDS = 2
    }
}
