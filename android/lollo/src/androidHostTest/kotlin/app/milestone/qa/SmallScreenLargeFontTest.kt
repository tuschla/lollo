package app.milestone.qa

import android.content.Context
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.test.core.app.ApplicationProvider
import app.milestone.Event
import app.milestone.EventDispatcher
import app.milestone.R
import app.milestone.ReadinessSignal
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The owner journeys on the smallest common phone width at the largest system
 * font scale and the common enlarged one, over the REAL core. On every screen of
 * every journey: no action spills off either edge, no
 * text is cut off (ellipsis, height clip, an unwrapped line wider than its box),
 * no two actions overlap, every action keeps a 48dp target, every action of the
 * screen can be brought into view (and is not left under the floating bar or its
 * Log button), and the three tabs stay whole and switch destinations. The Log
 * button is the 56dp disc, and Today's last row always scrolls clear of the
 * bar.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h640dp-xhdpi")
class SmallScreenLargeFontTest {

    @get:Rule
    val rule = createAppComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        QaHarness.reset(ctx)
    }

    @After
    fun tearDown() = QaHarness.teardown()

    private fun dp(px: Float) = with(rule.density) { px.toDp().value }

    private fun layoutProblems(): List<String> {
        rule.waitForIdle()
        val out = mutableListOf<String>()
        UxInvariants.check(rule, rule.density)
            .filter { it.kind in UxInvariants.KINDS }
            .forEach { out += it.toString() }
        // Text cut-offs live on the unmerged text nodes.
        fun walkText(n: SemanticsNode) {
            val b = n.boundsInRoot
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { get ->
                val layouts = mutableListOf<TextLayoutResult>()
                if (b.width > 0f && b.height > 0f && get(layouts)) {
                    layouts.filter { it.cutsOffText || it.needsMoreLinesAt(n.size.width) }
                        .forEach { out += "[text-cut] \"${it.layoutInput.text.text}\"" }
                    layouts.filter { it.splitsAWord }.forEach { out += "[word-split] \"${it.layoutInput.text.text}\"" }
                }
            }
            n.children.forEach(::walkText)
        }
        rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach(::walkText)
        // Actions are what the user taps: the merged tree. The floating bar and its
        // Log button ride over the list by design (each list action can be scrolled
        // out from under them, [assertEveryActionReachable]); among themselves they
        // must not overlap.
        val floatingIds = rule.onAllNodes(hasClickAction() and (hasAnyAncestor(hasTestTag("nav-pill")) or logFab))
            .fetchSemanticsNodes().map { it.id }.toSet()
        for (root in rule.onAllNodes(isRoot()).fetchSemanticsNodes()) {
            val rootBounds = root.boundsInRoot
            val actions = mutableListOf<SemanticsNode>()
            fun walk(n: SemanticsNode) {
                val b = n.boundsInRoot
                val visible = b.width > 0f && b.height > 0f
                // A sheet's scrim ("Close sheet") spans its whole window by design.
                val scrim = b.width * b.height >= rootBounds.width * rootBounds.height * 0.9f
                if (visible && SemanticsActions.OnClick in n.config && !scrim) actions += n
                // Spills off the LEFT edge (the invariant checks the right one).
                if (visible && SemanticsActions.OnClick in n.config && b.left < rootBounds.left - 1f) {
                    out += "[clipped-left] ${label(n)} starts at ${dp(b.left)}dp"
                }
                n.children.forEach(::walk)
            }
            walk(root)
            for (i in actions.indices) for (j in i + 1 until actions.size) {
                val a = actions[i]
                val b = actions[j]
                if (a.isAncestorOf(b) || b.isAncestorOf(a)) continue
                if ((a.id in floatingIds) != (b.id in floatingIds)) continue
                // A small control laid wholly over a larger tappable surface (the "?" on
                // a tappable row, the map card's expand button) is a deliberate overlay.
                if (a.boundsInRoot.encloses(b.boundsInRoot) || b.boundsInRoot.encloses(a.boundsInRoot)) continue
                val inter = a.boundsInRoot.intersect(b.boundsInRoot)
                if (inter.width > 2f && inter.height > 2f) {
                    out += "[overlap] ${label(a)} ∩ ${label(b)} (${dp(inter.width)}x${dp(inter.height)}dp)"
                }
            }
        }
        return out.distinct()
    }

    private fun SemanticsNode.isAncestorOf(other: SemanticsNode): Boolean {
        var p = other.parent
        while (p != null) {
            if (p.id == id) return true
            p = p.parent
        }
        return false
    }

    private fun label(n: SemanticsNode): String =
        (n.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
            ?: n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text
            ?: n.config.getOrNull(SemanticsProperties.TestTag)
            ?: "node#${n.id}").let { "\"${it.take(40)}\"" }

    /** Lines this text needs at [widthPx] (the width its node really has: the
     *  semantics layout is re-run at the parent's max width, so it can't show a
     *  line cap that only bites at the real width). */
    private fun TextLayoutResult.linesAt(widthPx: Int): Int = androidx.compose.ui.text.Paragraph(
        text = layoutInput.text.text,
        style = layoutInput.style,
        constraints = androidx.compose.ui.unit.Constraints(maxWidth = widthPx.coerceAtLeast(1)),
        density = layoutInput.density,
        fontFamilyResolver = layoutInput.fontFamilyResolver,
    ).lineCount

    private fun TextLayoutResult.needsMoreLinesAt(widthPx: Int): Boolean =
        layoutInput.softWrap && layoutInput.maxLines != Int.MAX_VALUE && linesAt(widthPx) > layoutInput.maxLines

    /** A soft line break fell INSIDE a word ("DISTA / NCE"): the box is
     *  narrower than one of the text's words. */
    private val TextLayoutResult.splitsAWord: Boolean
        get() {
            val text = layoutInput.text.text
            return (0 until lineCount - 1).any { i ->
                val end = getLineEnd(i)
                end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()
            }
        }

    private fun Rect.encloses(o: Rect) =
        o.left >= left - 1f && o.top >= top - 1f && o.right <= right + 1f && o.bottom <= bottom + 1f

    private val problems = mutableListOf<String>()

    private fun record(where: String, found: List<String>) {
        problems += found.map { "[$where @ x$fontScale] $it" }
    }

    /** Record the current screen's layout problems under [where]. */
    private fun assertClean(where: String) = record(where, layoutProblems())

    /** Fail with every layout problem seen along the journey. */
    private fun assertJourneyClean() {
        val left = problems.distinct()
        assertTrue("layout problems at 320dp:\n" + left.joinToString("\n"), left.isEmpty())
    }

    private var fontScale = 1f

    private fun useFont(scale: Float) {
        fontScale = scale
        RuntimeEnvironment.setFontScale(scale)
    }

    /** Bring every action matching [actions] into view, one by one: each fully
     *  on screen (nothing cut by an edge) and, as a finger would scroll a little
     *  further, out from under the floating bar and its Log button. */
    private fun assertEveryActionReachable(where: String, actions: SemanticsMatcher) {
        // By label, not by place: a list composes and drops its rows as it scrolls.
        val lazy = rule.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty()
        val labels = linkedSetOf<String>()
        fun collect() = rule.onAllNodes(actions).fetchSemanticsNodes().forEach { labels += label(it) }
        collect()
        if (lazy) {
            val list = rule.onAllNodes(hasScrollToIndexAction())[0]
            val rows = list.fetchSemanticsNode().config.getOrNull(SemanticsProperties.CollectionInfo)?.rowCount ?: 0
            for (row in 0 until rows) {
                list.performScrollToIndex(row)
                collect()
            }
        }
        assertTrue("[$where] has actions", labels.isNotEmpty())
        for (name in labels) {
            val named = actions and SemanticsMatcher("labelled $name") { label(it) == name }
            if (rule.countOf(named) == 0) rule.onAllNodes(hasScrollToIndexAction())[0].performScrollToNode(named)
            val node = rule.onAllNodes(named)[0]
            // An action outside any scroller (the pinned primary, a tab) is where it is.
            val inScroller = generateSequence(node.fetchSemanticsNode().parent) { it.parent }.any { SemanticsActions.ScrollBy in it.config }
            if (inScroller) node.performScrollTo()
            rule.waitForIdle()
            // Twice: clear of the pill, it can still lie under the Log button above it.
            repeat(2) {
                val cover = underBar(node.fetchSemanticsNode()) ?: return@repeat
                // performScrollTo stops at the list's edge, which runs on under the
                // floating bar: scroll on by the part of the bar over the action.
                rule.onAllNodes(hasScrollToIndexAction())[0]
                    .performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, node.fetchSemanticsNode().boundsInRoot.bottom - cover.top + with(rule.density) { 16.dp.toPx() }) }
                rule.waitForIdle()
            }
            val s = node.fetchSemanticsNode()
            val unclipped = Rect(s.positionInRoot, s.size.toSize())
            assertTrue(
                "[$where] ${label(s)} can't be brought fully into view: shown ${s.boundsInRoot} of $unclipped",
                s.boundsInRoot.height >= unclipped.height - 1f && s.boundsInRoot.width >= unclipped.width - 1f,
            )
            assertTrue("[$where] ${label(s)} stays under the floating bar however the list scrolls", underBar(s) == null)
        }
    }

    /** The floating bar part (the pill or the Log button) of [s]'s OWN window that
     *  covers [s], or null (a sheet's rows sit in a window above the bar, which can't
     *  cover them). */
    private fun underBar(s: SemanticsNode): Rect? = rule.onAllNodes(floatingChrome).fetchSemanticsNodes().firstOrNull { bar ->
        val cover = s.boundsInRoot.intersect(bar.boundsInRoot)
        s.rootId() == bar.rootId() && cover.width > 2f && cover.height > 2f
    }?.boundsInRoot

    private fun SemanticsNode.rootId(): Int {
        var r = this
        while (r.parent != null) r = r.parent!!
        return r.id
    }

    private fun assertTabsWholeAndWorking(where: String) {
        val tabs = listOf(R.string.main_dest_today, R.string.main_dest_history, R.string.main_dest_profile)
        val window = rule.onAllNodes(isRoot()).fetchSemanticsNodes()[0].boundsInRoot
        val minPx = with(rule.density) { UxInvariants.MIN_TOUCH.toPx() } - 0.5f
        for (t in tabs) {
            val node = rule.onNode(hasText(str(t)) and hasClickAction()).fetchSemanticsNode()
            val b = node.boundsInRoot
            assertTrue("[$where] tab ${str(t)} inside the window: $b of $window", b.left >= window.left - 1f && b.right <= window.right + 1f && b.bottom <= window.bottom + 1f)
            assertTrue("[$where] tab ${str(t)} ≥${UxInvariants.MIN_TOUCH}: ${dp(b.width)}x${dp(b.height)}", b.height >= minPx && b.width >= minPx)
        }
        val navCut = layoutProblems().filter { p -> tabs.any { p.contains("\"${str(it)}\"") } }
        assertTrue("[$where] tab labels: $navCut", navCut.isEmpty())
    }

    private fun goTo(tab: Int) {
        rule.onNode(hasText(str(tab)) and hasClickAction()).performClick()
        rule.waitForIdle()
        rule.waitUntil(10_000) { rule.onAllNodes(hasText(str(tab)) and isSelected()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun logWidthDp() = dp(rule.onNode(logFab).fetchSemanticsNode().boundsInRoot.width)

    private fun todayAndChooser(scale: Float) {
        useFont(scale)
        QaHarness.seedStrengthHistory(ctx)
        rule.launchApp()
        assertClean("today top")
        assertTabsWholeAndWorking("today")
        val window = rule.onAllNodes(isRoot()).fetchSemanticsNodes()[0].boundsInRoot
        val log = rule.onNode(logFab).fetchSemanticsNode().boundsInRoot
        assertTrue("the Log button fits the 320dp screen: $log", log.left >= window.left && log.right <= window.right + 1f)
        val pill = rule.onNode(hasTestTag("nav-pill")).fetchSemanticsNode().boundsInRoot
        assertTrue("the Log button $log stands clear of the pill $pill", log.intersect(pill).let { it.width <= 0f || it.height <= 0f })
        assertEveryActionReachable(
            "today",
            hasClickAction() and hasAnyAncestor(hasScrollToIndexAction()),
        )
        rule.scrollTodayToEnd()
        assertClean("today end")
        val disc = logWidthDp()
        assertEquals("the Log button is the 56dp disc (${disc}dp)", 56f, disc, 1.5f)
        val listNode = rule.onAllNodes(hasScrollToIndexAction())[0].fetchSemanticsNode()
        val lastBottom = listNode.children.map { it.boundsInRoot }.filter { it.height > 0f }.maxOf { it.bottom }
        val barTop = rule.floatingBarTop()
        assertTrue("the last row (${dp(lastBottom)}dp) clears the floating bar and Log (${dp(barTop)}dp)", lastBottom <= barTop + 1f)
        rule.openLogChooser()
        assertClean("chooser")
        assertEveryActionReachable("chooser", hasClickAction() and hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)) and !hasAnyAncestor(hasScrollToIndexAction()))
        assertClean("chooser scrolled")
        assertJourneyClean()
    }

    /** Also the hero session title split mid-word ("Heav/y day") beside Move. */
    @Test fun todayAndChooser_font200() = todayAndChooser(2.0f)

    /** Also the week strip's day-type label "Rest" cut to "Res". */
    @Test fun todayAndChooser_font130() = todayAndChooser(1.3f)

    private fun setLoop(scale: Float) {
        useFont(scale)
        QaHarness.seedStrengthHistory(ctx)
        rule.launchApp()
        val first = EventDispatcher.model.value!!.next_session!!.items.first { it.exercise.isNotEmpty() }
        rule.onNode(
            hasClickAction() and hasContentDescription(strPrefix(R.string.plan_log_set_n_of_n, 1), substring = true) and
                hasAnyAncestor(hasTestTag("plan-item:${first.exercise}")),
        ).scrollClearOfChrome().performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("editor-primary")).fetchSemanticsNodes().isNotEmpty() }
        assertClean("set loop")
        val primary = rule.onNode(hasTestTag("editor-primary")).fetchSemanticsNode()
        assertEquals("the loop's primary is whole", primary.size.height.toFloat(), primary.boundsInRoot.height, 1f)
        assertEveryActionReachable("set loop", hasClickAction() and hasAnyAncestor(hasTestTag("effort-scale")))
        // Log the set: the next header shows and the screen stays clean, also once
        // the rest countdown has joined the header's first row (its ticker shows
        // it within a second, so a check right after the tap would miss it).
        rule.onNode(hasTestTag("editor-primary")).performClick()
        rule.waitUntil(10_000) {
            rule.onAllNodes(hasText(str(R.string.log_set_header_n_of_n, 2, first.sets))).fetchSemanticsNodes().isNotEmpty() &&
                rule.onAllNodes(hasTestTag("rest-readout")).fetchSemanticsNodes().isNotEmpty()
        }
        assertClean("set loop after a set")
        assertJourneyClean()
    }

    @Test fun setLoop_font200() = setLoop(2.0f)

    /** Also field labels wrapped letter by letter beside their hint ("W/ar/m/-u/p"). */
    @Test fun setLoop_font130() = setLoop(1.3f)

    /** The line of the set just logged keeps the whole set (its reps), at most 2 lines. */
    @Test
    fun setLoopUndoRow_font200_showsTheWholeSet() {
        useFont(2.0f)
        QaHarness.seedStrengthHistory(ctx)
        rule.launchApp()
        val first = EventDispatcher.model.value!!.next_session!!.items.first { it.exercise.isNotEmpty() }
        rule.onNode(
            hasClickAction() and hasContentDescription(strPrefix(R.string.plan_log_set_n_of_n, 1), substring = true) and
                hasAnyAncestor(hasTestTag("plan-item:${first.exercise}")),
        ).scrollClearOfChrome().performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("editor-primary")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasTestTag("editor-primary")).performClick()
        val logged = hasTestTag("logged-set")
        rule.waitUntil(10_000) { rule.onAllNodes(logged, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        rule.waitForIdle()
        val node = rule.onAllNodes(logged, useUnmergedTree = true).fetchSemanticsNodes().first()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts)
        val l = layouts.single()
        // The semantics layout is re-run at the parent's max width, so measure the
        // text again at the width the row actually gives it.
        val needed = l.linesAt(node.size.width)
        assertTrue("the undo row shows \"${l.layoutInput.text.text}\" whole: needs $needed lines, shows at most 2", needed <= 2)
    }

    private fun runDetail(scale: Float) {
        useFont(scale)
        val end = QaHarness.daysAgoAtMidday(1)
        val points = app.milestone.straightTrack(600, firstAt = end - 599 * 3L)
        QaHarness.seedLog(
            ctx,
            listOf(
                QaHarness.hybridFiveKProfile(),
                Event.LogRunTrack(points = points, hrPctMax = 0.0, observedAt = end, entryId = end * 1000),
            ),
        )
        rule.launchApp()
        val title = str(R.string.history_run_weekday, "Sunday")
        goTo(R.string.main_dest_history)
        // The records card: "LONGEST RUN" broke inside a word in a half-width cell
        // at 200 %; checked whether or not the card sits under the bar.
        rule.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(hasTestTag("history-record"))
        rule.onAllNodes(hasTestTag("history-record"))[0].performScrollTo()
        assertClean("history records")
        rule.scrollToText(title)
        assertClean("history")
        assertTabsWholeAndWorking("history")
        rule.onAllNodes(hasText(title))[0].scrollClearOfChrome().performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("run-trim")).fetchSemanticsNodes().isNotEmpty() }
        assertClean("run detail top")
        for (tag in listOf("run-log-effort", "run-log-type", "run-export", "run-trim", "run-delete")) {
            assertEveryActionReachable("run detail $tag", hasTestTag(tag))
        }
        assertClean("run detail bottom")
        rule.onNode(hasTestTag("run-log-effort")).scrollClearOfChrome().performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("run-rate-save")).fetchSemanticsNodes().isNotEmpty() }
        assertClean("rate sheet")
        assertEveryActionReachable("rate sheet", hasTestTag("run-rate-save"))
        assertEveryActionReachable("rate sheet types", SemanticsMatcher("run type chip") {
            it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("run-type-") == true
        })
        assertJourneyClean()
    }

    /** Also the 3-up stats cutting their numbers ("3.7", "29:5", "8:"). */
    @Test fun runDetail_font200() = runDetail(2.0f)

    @Test fun runDetail_font130() = runDetail(1.3f)

    /** The banner is pinned (never scrolls); on the small screen at a large font
     *  it must still show every one of its actions whole, and leave Today and
     *  the tabs usable under it. */
    private fun painHold(scale: Float) {
        useFont(scale)
        val morning = app.milestone.todayEpochDay() * 86_400L + 8 * 3_600L
        QaHarness.seedLog(
            ctx,
            listOf(QaHarness.strengthProfile(), Event.SubmitReadiness(ReadinessSignal.Pain, 1.0, morning)),
        )
        rule.launchApp()
        rule.waitUntil(10_000) { rule.onAllNodes(hasText(str(R.string.main_do_not_train))).fetchSemanticsNodes().isNotEmpty() }
        assertClean("pain hold")
        val bannerActions = resolveLabels().map { hasText(it) and hasClickAction() } +
            listOf(hasText(str(R.string.main_remove_report)) and hasClickAction(), hasText(str(R.string.main_add_details)) and hasClickAction())
        for (a in bannerActions) {
            val s = rule.onNode(a).fetchSemanticsNode()
            val unclipped = Rect(s.positionInRoot, s.size.toSize())
            assertTrue("banner action ${label(s)} is whole on screen: ${s.boundsInRoot} of $unclipped", s.boundsInRoot.height >= unclipped.height - 1f && s.boundsInRoot.height > 0f)
        }
        // The banner never scrolls: nothing may float over any of it.
        val banner = rule.onNode(hasText(str(R.string.main_do_not_train))).fetchSemanticsNode()
        var card = banner
        while (card.parent != null && card.parent!!.boundsInRoot.width < banner.rootBounds().width - 1f) card = card.parent!!
        rule.onAllNodes(floatingChrome).fetchSemanticsNodes().forEach { bar ->
            val cover = card.boundsInRoot.intersect(bar.boundsInRoot)
            if (cover.width > 2f && cover.height > 2f) record("pain hold", listOf("[bar-over-banner] the floating bar covers ${dp(cover.width)}x${dp(cover.height)}dp of the banner"))
        }
        assertTabsWholeAndWorking("pain hold")
        // Today under the banner keeps at least one whole touch row, so it stays
        // reachable. The banner's hold statement (headline, reason, actions) always
        // shows whole first (HARD RULE 3, INVARIANT 3), so this is all Today is owed.
        val list = rule.onAllNodes(hasScrollToIndexAction())[0].fetchSemanticsNode().boundsInRoot
        if (dp(list.height) < app.milestone.ActionMinHeight.value) record("pain hold", listOf("[no-room] Today gets ${dp(list.height)}dp under the pinned banner"))
        goTo(R.string.main_dest_profile)
        assertEquals("the banner stays pinned on Profile", 1, rule.onAllNodes(hasText(str(R.string.main_do_not_train))).fetchSemanticsNodes().size)
        assertJourneyClean()
    }

    private fun SemanticsNode.rootBounds(): Rect {
        var r = this
        while (r.parent != null) r = r.parent!!
        return r.boundsInRoot
    }

    /** Also the pinned banner taking the whole screen with the Log button over it. */
    @Test fun painHold_font200() = painHold(2.0f)

    @Test fun painHold_font130() = painHold(1.3f)

    private fun checkins(scale: Float) {
        useFont(scale)
        QaHarness.seedLog(ctx, listOf(QaHarness.strengthProfile()))
        rule.launchApp()
        for (title in listOf(R.string.main_morning_checkin_title, R.string.main_weekly_checkin_title)) {
            rule.openLogChooser()
            rule.onNode(hasText(str(title)) and hasClickAction()).scrollClearOfChrome().performClick()
            rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("editor-primary")).fetchSemanticsNodes().isNotEmpty() }
            assertClean(str(title))
            // Every rating (track or its large-font fallback) is reachable, whole.
            val tags = if (title == R.string.main_morning_checkin_title) {
                listOf("checkin-sleep", "checkin-soreness", "checkin-mood")
            } else {
                listOf("weekly-failed", "weekly-rpe-gap")
            }
            tags.forEach { assertEveryActionReachable("${str(title)} $it", hasTestTag(it) or (hasClickAction() and hasAnyAncestor(hasTestTag(it)))) }
            if (title == R.string.main_weekly_checkin_title) {
                rule.onAllNodes(hasText(str(R.string.log_yes)) and hasClickAction())[3].scrollClearOfChrome().performClick()
                rule.waitForIdle()
                assertEveryActionReachable("${str(title)} decline", hasText(str(R.string.log_yes)) and hasClickAction())
                for (label in listOf(R.string.log_clinical_decline_tired, R.string.log_clinical_decline_lighter_week)) {
                    assertEveryActionReachable("${str(title)} ${str(label)}", hasText(str(label)) and hasClickAction())
                }
            }
            assertClean("${str(title)} scrolled")
            val primary = rule.onNode(hasTestTag("editor-primary")).fetchSemanticsNode()
            assertEquals("${str(title)}: Save is whole", primary.size.height.toFloat(), primary.boundsInRoot.height, 1f)
            rule.onNode(hasContentDescription(str(R.string.main_close)) and hasClickAction()).performClick()
            if (title == R.string.main_weekly_checkin_title) {
                rule.onNode(hasText(str(R.string.log_discard_confirm)) and hasClickAction()).performClick()
            }
            rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("editor-primary")).fetchSemanticsNodes().isEmpty() }
        }
        assertJourneyClean()
    }

    @Test fun checkins_font200() = checkins(2.0f)

    @Test fun checkins_font130() = checkins(1.3f)

    private fun profileCalculator(scale: Float) {
        useFont(scale)
        QaHarness.seedLog(ctx, listOf(QaHarness.hybridFiveKProfile(), Event.ComputeHrZones(30.0, null)))
        rule.launchApp()
        val calcRow = hasText(str(R.string.main_tool_hr_title)) and hasClickAction()
        goTo(R.string.main_dest_profile)
        assertClean("profile")
        assertTabsWholeAndWorking("profile")
        rule.onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(calcRow)
        rule.onAllNodes(calcRow)[0].scrollClearOfChrome().performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("calc-result")).fetchSemanticsNodes().isNotEmpty() }
        assertClean("hr zones")
        assertEveryActionReachable("hr zones", hasText(str(R.string.log_btn_compute_hr)) and hasClickAction())
        assertEveryActionReachable("hr zones clear", hasText(str(R.string.main_calc_clear)) and hasClickAction())
        assertClean("hr zones scrolled")
        assertJourneyClean()
    }

    @Test fun profileCalculator_font200() = profileCalculator(2.0f)

    /** Also the HR zones table splitting names and ranges mid-word ("Maratho/n", "122–14/8"). */
    @Test fun profileCalculator_font130() = profileCalculator(1.3f)
}
