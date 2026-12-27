package app.milestone.qa

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.milestone.AppRuntime
import app.milestone.AppSettings
import app.milestone.DarkMode
import app.milestone.EventDispatcher
import app.milestone.MainActivity
import app.milestone.R
import app.milestone.ViewModel
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.util.Timer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.schedule
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** The app's own copy for [id], so an assertion follows the string resource
 *  rather than pinning its English wording. Without [args] the resource is
 *  read verbatim (no format pass, so a literal `%` stays as is). */
fun str(@StringRes id: Int, vararg args: Any): String {
    val ctx = ApplicationProvider.getApplicationContext<Context>()
    return if (args.isEmpty()) ctx.getString(id) else ctx.getString(id, *args)
}

/** The leading text of [id] up to its first placeholder past [args], with [args]
 *  filled in: a stable substring when a later argument varies, e.g.
 *  `strPrefix(R.string.plan_log_set_n_of_n, 1)` is "Log set 1 of" for any N. */
fun strPrefix(@StringRes id: Int, vararg args: Any): String {
    val template = str(id)
    val next = template.indexOf("%${args.size + 1}\$")
    val head = if (next < 0) template else template.substring(0, next)
    return head.format(*args).trimEnd()
}

fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String =
    ApplicationProvider.getApplicationContext<Context>().resources.getQuantityString(id, count, *args)

// The most recently launched Activity, closed by [QaHarness.teardown] so boot
// effects + the process-scoped event consumer from a prior test don't accumulate
// and starve the single-threaded dispatcher.
internal var lastScenario: ActivityScenario<MainActivity>? = null

/** How long a launch may hold the splash before the watchdog gives up on boot:
 *  far past [LongHistoryUiTest]'s boot budget, so only a stuck boot reaches it. */
private const val SPLASH_WATCHDOG_MS = 120_000L

/** The running test's effect clock, when its rule is [createAppComposeRule]'s. */
private var effectScheduler: TestCoroutineScheduler? = null

/**
 * The rule for a test that launches the real Activity and opens a tracked run or the
 * interrupted-run offer: an effect that waited on another thread resumes on the main
 * thread, as in the app. The v1 rule resumes it on the thread it waited for, which can
 * then compose the next frame, off the main thread.
 */
fun createAppComposeRule(): ComposeTestRule = AppComposeRule(createEmptyComposeRule())

private class AppComposeRule(private val rule: ComposeTestRule) : ComposeTestRule by rule {
    override fun apply(base: Statement, description: Description): Statement = rule.apply(
        object : Statement() {
            override fun evaluate() {
                effectScheduler = rule.mainClock.scheduler
                try {
                    base.evaluate()
                } finally {
                    effectScheduler = null
                }
            }
        },
        description,
    )
}

/** From an Activity's creation until boot ends, runs [scheduler]'s queued work on every
 *  frame. Not sooner: a launch first waits for an idle main looper. */
private class BootEffects(private val scheduler: TestCoroutineScheduler) : Application.ActivityLifecycleCallbacks, Choreographer.FrameCallback {
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Choreographer.getInstance().postFrameCallback(this)

    override fun doFrame(frameTimeNanos: Long) {
        scheduler.runCurrent()
        if (EventDispatcher.model.value == null && !EventDispatcher.coreUnavailable.value) Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

/**
 * Run [launch] (an Activity start, which idles the main looper until no frame is
 * pending) under a watchdog. The splash cancels every frame while boot has
 * published no model, so a boot that never publishes would keep that idle
 * spinning forever; after [SPLASH_WATCHDOG_MS] the watchdog stands an empty model
 * in to release the splash, and the launch fails with the reason instead.
 *
 * Under [createAppComposeRule] the boot effect waits on the test clock, which nothing
 * advances during a launch, so [BootEffects] runs its queued work.
 */
internal fun <T> launchWithSplashWatchdog(launch: () -> T): T {
    val stalled = AtomicBoolean(false)
    val watchdog = Timer("splash-watchdog", true)
    watchdog.schedule(SPLASH_WATCHDOG_MS) {
        if (EventDispatcher.model.compareAndSet(null, ViewModel())) stalled.set(true)
    }
    val app = ApplicationProvider.getApplicationContext<Application>()
    val bootEffects = effectScheduler?.let(::BootEffects)
    val launched = try {
        bootEffects?.let(app::registerActivityLifecycleCallbacks)
        launch()
    } finally {
        bootEffects?.let(app::unregisterActivityLifecycleCallbacks)
        watchdog.cancel()
    }
    if (stalled.get()) {
        throw AssertionError(
            "boot published no model within ${SPLASH_WATCHDOG_MS / 1000} s, so the splash held every " +
                "frame and the launch could not go idle (is the EventDispatcher consumer stuck?)",
        )
    }
    return launched
}

internal fun launchMain(intent: Intent? = null): ActivityScenario<MainActivity> = launchWithSplashWatchdog {
    if (intent == null) ActivityScenario.launch(MainActivity::class.java) else ActivityScenario.launch(intent)
}

/** Launch the real Activity and wait until boot hydration finished: the restored
 *  (and, for a set-up profile, freshly planned) model is published and the main
 *  scaffold replaced the loading spinner. The semantics fetch comes FIRST: under
 *  Robolectric it is what idles the main looper, so the boot coroutine (which
 *  resumes on Main) can only progress while the condition keeps fetching. */
fun ComposeTestRule.launchApp() {
    lastScenario = launchMain()
    waitUntil(30_000) {
        onAllNodesWithText(str(R.string.main_dest_history)).fetchSemanticsNodes().isNotEmpty() &&
            AppRuntime.bootHandled
    }
    waitForIdle()
}

/** Launch the real Activity on a FRESH install and wait for the guided-setup
 *  screen (which replaces the scaffold) to appear. */
fun ComposeTestRule.launchAppExpectingSetup() {
    lastScenario = launchMain()
    waitUntil(30_000) {
        onAllNodesWithText(str(R.string.setup_step_train_q)).fetchSemanticsNodes().isNotEmpty()
    }
}

/**
 * Assert that exactly [count] nodes match [matcher] once the UI settles. A user
 * action reaches the core on its own JNI thread and the new model arrives on a
 * later main-looper turn, which Compose's idling cannot see; so wait (polling
 * the semantics tree, which also idles the looper) for the expected count, then
 * assert. On timeout the assertion reports the real count.
 */
fun ComposeTestRule.assertCountEventually(matcher: SemanticsMatcher, count: Int, timeoutMs: Long = 10_000) {
    try {
        waitUntil(timeoutMs) { onAllNodes(matcher).fetchSemanticsNodes().size == count }
    } catch (_: ComposeTimeoutException) {
    }
    onAllNodes(matcher).assertCountEquals(count)
}

fun ComposeTestRule.selectTab(label: String) {
    onNodeWithText(label).performClick()
    waitForIdle()
}

/** On Profile: scroll to the folded "Your plan answers" tile and unfold it, so
 *  the training-profile rows (Plan … Training context) are composed. */
fun ComposeTestRule.openPlanAnswers() {
    val tile = hasText(str(R.string.main_plan_answers_title)) and androidx.compose.ui.test.hasClickAction()
    onAllNodes(hasScrollToNodeAction())[0].performScrollToNode(tile)
    onNode(tile).scrollClearOfChrome().performClick()
    waitForIdle()
}

/** Type [figures] ("60", "137.5") into the set editor's weight field on its
 *  in-form keypad (the ± steps only step from a value already there), then fold
 *  the keypad with its Done key so the effort row is back. */
fun ComposeTestRule.typeWeight(figures: String) = typeFigure(str(R.string.log_field_weight), figures)

/** [typeWeight] for the set editor's reps. */
fun ComposeTestRule.typeReps(reps: Int) = typeFigure(str(R.string.log_field_reps), "$reps")

private fun ComposeTestRule.typeFigure(field: String, figures: String) {
    // "Reps", or "Reps, 5 reps" once there is a value.
    val figure = hasContentDescription(field) or hasContentDescription("$field, ", substring = true)
    onAllNodes(androidx.compose.ui.test.hasClickAction() and figure)[0].scrollClearOfChrome().performClick()
    figures.forEach { c ->
        val key = if (c == '.') {
            androidx.compose.ui.test.hasContentDescription(str(R.string.ui_cd_decimal_point))
        } else {
            hasText("$c")
        }
        onNode(
            androidx.compose.ui.test.hasClickAction() and
                (key or androidx.compose.ui.test.hasAnyDescendant(key)) and
                androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("numeric-keypad")),
        ).scrollClearOfChrome().performClick()
    }
    onNode(
        androidx.compose.ui.test.hasClickAction() and hasText(str(R.string.log_keypad_done)) and
            androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("numeric-keypad")),
    ).scrollClearOfChrome().performClick()
    waitForIdle()
}

/** Open the set loop at [set] for [exercise] from Today: the current item's filled
 *  pill or another open item's compact row (both speak "Log set k of N, <exercise>"). */
fun ComposeTestRule.openLoopFor(exercise: String, set: Int = 1) {
    onNode(
        androidx.compose.ui.test.hasClickAction() and
            androidx.compose.ui.test.hasContentDescription(strPrefix(R.string.plan_log_set_n_of_n, set), substring = true) and
            androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("plan-item:$exercise")),
    ).scrollClearOfChrome().performClick()
    waitUntil(15_000) {
        onAllNodes(hasText(strPrefix(R.string.log_set_header_n_of_n, set), substring = true)).fetchSemanticsNodes().isNotEmpty()
    }
}

/** Close the finish screen "Finish session" or "Done for now" opened. */
fun ComposeTestRule.closeFinish() {
    waitForNode(hasTestTag("finish-done"))
    onNodeWithTag("finish-done").performClick()
    waitForNode(hasText(str(R.string.main_dest_history)))
}

fun setHeader(k: Int, n: Int) = str(R.string.log_set_header_n_of_n, k, n)

/** The head of Today while today's session is still to do, on a rest day, and the
 *  session of a later day. */
val todaysSession: SemanticsMatcher get() = hasTestTag("todays-session")
val restDay: SemanticsMatcher get() = hasTestTag("rest-day")
val nextSession: SemanticsMatcher get() = hasTestTag("next-session")

/** The plates under a barbell exercise's weight ("20 · 10 per side"). */
val platesPerSide: SemanticsMatcher get() = hasText(str(R.string.plan_face_per_side, "").trim(), substring = true)

/** The Log button (in the floating bar, or the rail's header), which opens the log
 *  chooser. */
val logFab: SemanticsMatcher get() = hasClickAction() and hasContentDescription(str(R.string.main_log))

/** What floats over the foot of a destination: the navigation pill and the Log
 *  button beside or above it. */
val floatingChrome: SemanticsMatcher get() = hasTestTag("nav-pill") or logFab

/** Bounds of every [floatingChrome] node. */
fun ComposeTestRule.floatingChromeBounds(): List<androidx.compose.ui.geometry.Rect> =
    onAllNodes(floatingChrome).fetchSemanticsNodes().map { it.boundsInRoot }

/** Top edge (px) of the floating bar: the highest of its pill and Log button. */
fun ComposeTestRule.floatingBarTop(): Float = floatingChromeBounds().minOf { it.top }

/** The run-in-progress chip, which stands above the floating bar while a run
 *  records: its clickable node, in the merged or the unmerged tree. */
private val runChip: SemanticsMatcher get() = str(R.string.main_run_in_progress).let { text ->
    hasClickAction() and (hasText(text) or hasAnyDescendant(hasText(text)))
}

/**
 * Scroll this node into view ([performScrollTo]) and then on until it clears the
 * chrome floating over the foot of the destination (the navigation pill, the Log
 * button and the run chip above them), so a tap lands on the node and not on the
 * bar. Compose's own scroll counts the part of the list under the bar as visible.
 * Each list ends with the bar's height as padding (`LocalBottomChromeInset`), so
 * every row can scroll clear; a node that stays under the bar fails here. A node
 * taller than the room above the bar keeps its top in view and needs its centre
 * (where `performClick` taps) clear. Changes nothing for a node in a sheet or a
 * dialog (another root) or beside the rail.
 */
fun SemanticsNodeInteraction.scrollClearOfChrome(): SemanticsNodeInteraction {
    performScrollTo()
    var barTop = Float.POSITIVE_INFINITY
    repeat(3) {
        val node = fetchSemanticsNode()
        val box = node.boundsInRoot
        val root = generateSequence(node) { it.parent }.last()
        barTop = flatten(root).filter { (floatingChrome or runChip).matches(it) }.map { it.boundsInRoot }
            .filter { it.left < box.right && it.right > box.left }
            .minOfOrNull { it.top } ?: return this
        if (box.bottom <= barTop) return this
        val list = generateSequence(node.parent) { it.parent }.firstOrNull {
            SemanticsActions.ScrollBy in it.config && SemanticsProperties.VerticalScrollAxisRange in it.config
        } ?: error("$box lies under the floating bar (top $barTop) outside any vertical scroll container")
        val dy = minOf(box.bottom - barTop, box.top - list.boundsInRoot.top)
        if (dy <= 0f) return@repeat
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            list.config[SemanticsActions.ScrollBy].action?.invoke(0f, dy)
        }
    }
    val box = fetchSemanticsNode().boundsInRoot
    check(box.center.y < barTop) { "$box stays under the floating bar (top $barTop): the list cannot scroll it clear" }
    return this
}

/** Wait until a node shows [text] and the UI is idle. */
fun ComposeTestRule.waitForText(text: String, substring: Boolean = false) {
    waitForNode(hasText(text, substring = substring))
    waitForIdle()
}

/** Tap [logFab] and wait for the chooser (its morning check-in row is always offered). */
fun ComposeTestRule.openLogChooser() {
    onNode(logFab).performClick()
    waitForText(str(R.string.main_morning_checkin_title))
}

/** From Today: open the morning check-in from the log chooser and wait for its first scale. */
fun ComposeTestRule.openMorningCheckin() {
    openLogChooser()
    onNodeWithText(str(R.string.main_morning_checkin_title)).scrollClearOfChrome().performClick()
    waitForNode(hasTestTag("checkin-sleep"))
}

/** Tap the open editor's primary action (Log set, Save, Next). */
fun ComposeTestRule.tapEditorPrimary() = onNodeWithTag("editor-primary").performClick()

/** Scroll Today's list to its last row. */
fun ComposeTestRule.scrollTodayToEnd() {
    val list = onAllNodes(hasScrollToIndexAction())[0]
    val info = list.fetchSemanticsNode().config.getOrNull(SemanticsProperties.CollectionInfo)
    if (info != null && info.rowCount > 0) list.performScrollToIndex(info.rowCount - 1)
    waitForIdle()
}

/** Scroll Today's list until a node matching [matcher] is composed. */
fun ComposeTestRule.scrollTodayTo(matcher: SemanticsMatcher) {
    onNode(hasScrollToNodeAction()).performScrollToNode(matcher)
    waitForIdle()
}

/** Every text and content description on screen, across all windows. */
fun ComposeTestRule.screenTexts(): List<String> =
    onAllNodes(isRoot()).fetchSemanticsNodes().flatMap { flatten(it) }.flatMap { n ->
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    }.filter { it.isNotBlank() }

/** [node] and every node under it, depth first. */
fun flatten(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::flatten)

/** Pick [value] on the [app.milestone.RatingScale] tagged [tag] (`effort-scale`,
 *  `pain-severity`, `checkin-sleep` …). The track is ONE adjustable node, so the
 *  segment "$tag-$value" lives in the unmerged tree; clicking it taps the track
 *  over that segment, as a finger would. When the digits do not fit (large font
 *  in a narrow column) the scale is the [app.milestone.ChoiceScaleRow] fallback
 *  instead: no segments, one selectable cell per value, and the cell is tapped.
 *  Either is scrolled into view first when it sits in a scroll container. */
fun ComposeTestRule.pickRating(tag: String, value: Int) {
    val segment = androidx.compose.ui.test.hasTestTag("$tag-$value")
    val cell = androidx.compose.ui.test.isSelectable() and hasText("$value") and
        androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(tag))
    val onTrack = onAllNodes(segment, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    val target = if (onTrack) segment else cell
    val inScroll = onAllNodes(
        target and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasScrollAction()),
        useUnmergedTree = onTrack,
    ).fetchSemanticsNodes().isNotEmpty()
    val node = onNode(target, useUnmergedTree = onTrack)
    if (inScroll) node.performScrollTo()
    node.performClick()
    waitForIdle()
}

/**
 * Scroll the (Lazy) list on the current screen until a row containing [text] is
 * composed, so an assertion on an initially-below-the-fold history entry is
 * reliable.
 */
fun ComposeTestRule.scrollToText(text: String) {
    onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))
    waitForIdle()
}

val DarkMode.suffix: String get() = if (this == DarkMode.Dark) "dark" else "light"

fun useDarkMode(mode: DarkMode) = AppSettings.setDarkMode(ApplicationProvider.getApplicationContext(), mode)

@OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
fun ComposeTestRule.shot(name: String) =
    captureWithoutRipples { withWindowsInAddOrder { captureScreenRoboImage("src/test/screenshots/$name.png") } }

/**
 * Run [capture] with every Compose ripple host hidden, so no tap ripple lands in a
 * screenshot.
 *
 * Compose draws its Android ripple as a platform RippleDrawable in a RippleHostView.
 * Under Robolectric that view is only ever drawn inside a capture (the hardware
 * PixelCopy), so a tap's pending ripple starts at the first capture after the tap
 * and then runs as RenderThread animators on the real wall clock: the next capture
 * showed it at whatever stage real elapsed time had reached, which neither Compose's
 * test clock nor the paused main looper controls. Every capture follows completed
 * taps, where the settled screen shows no ripple; hiding the hosts captures exactly
 * that and never starts the animation.
 */
private fun ComposeTestRule.captureWithoutRipples(capture: () -> Unit) {
    waitForIdle()
    val hosts = windowViews().flatMap { it.descendants() }
        .filter { rippleHostClass.isInstance(it) && it.visibility == View.VISIBLE }
    hosts.forEach { it.visibility = View.INVISIBLE }
    try {
        capture()
    } finally {
        hosts.forEach { it.visibility = View.VISIBLE }
    }
}

private val rippleHostClass by lazy { Class.forName("androidx.compose.material3.ripple.RippleHostView") }

/**
 * Roborazzi composites the window roots sorted by `LayoutParams.type`, and
 * Espresso lists same-type roots newest-first, so a dialog opened over a sheet
 * (both TYPE_APPLICATION dialogs) is painted UNDER the older sheet and never
 * shows in the capture. For the capture only, rank every window by the order it
 * was added (= its on-device z-order), then restore the real types.
 */
private fun <T> withWindowsInAddOrder(block: () -> T): T {
    val params = windowParams()
    val saved = params.map { it.type }
    params.forEachIndexed { i, p -> p.type = WindowManager.LayoutParams.FIRST_APPLICATION_WINDOW + i }
    try {
        return block()
    } finally {
        params.forEachIndexed { i, p -> p.type = saved[i] }
    }
}

private fun windowManagerGlobal(): Any = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)!!

/** Every window's root view, in the order the windows were added. */
@Suppress("UNCHECKED_CAST")
internal fun windowViews(): List<View> = windowManagerGlobal().let { g ->
    (g.javaClass.getMethod("getWindowViews").invoke(g) as List<View>).toList()
}

/** The layout params of [windowViews], index for index (the params themselves are live). */
@Suppress("UNCHECKED_CAST")
internal fun windowParams(): List<WindowManager.LayoutParams> = windowManagerGlobal().let { g ->
    (g.javaClass.getDeclaredField("mParams").apply { isAccessible = true }.get(g) as List<WindowManager.LayoutParams>).toList()
}

internal fun View.descendants(): Sequence<View> = sequence {
    yield(this@descendants)
    if (this@descendants is ViewGroup) {
        for (i in 0 until childCount) yieldAll(getChildAt(i).descendants())
    }
}
