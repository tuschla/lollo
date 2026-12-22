package app.milestone

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.finish_close
import app.milestone.resources.finish_held
import app.milestone.resources.finish_lifted
import app.milestone.resources.finish_minutes
import app.milestone.resources.finish_more_bests
import app.milestone.resources.finish_new_best
import app.milestone.resources.finish_review
import app.milestone.resources.finish_sets
import app.milestone.resources.ic_ui_close
import app.milestone.resources.log_unit_min
import app.milestone.resources.main_close
import app.milestone.resources.main_done_run_of
import app.milestone.resources.today_done_title
import app.milestone.resources.today_join
import app.milestone.resources.today_unit_reps
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What the finish screen states about today's lift session, all of it from the model. */
internal class FinishSummary(
    val title: String,
    val exercises: List<TraceExercise>,
    /** Every set is done or its exercise ended; false while "Done for now" left some open. */
    val complete: Boolean,
    val setsDone: Int,
    val setsPlanned: Int,
    val lifted: FigureView?,
    val minutes: Int?,
    /** Reps and hold seconds of the day, for a session without weights. */
    val reps: Int,
    val holdSec: Int,
    /** New bests, the largest first; none until the session is complete. */
    val bests: List<SessionBestView>,
)

/**
 * Today's lift session as the finish screen shows it, or null when it has none to show: a
 * run or a rest day, nothing logged, or a hold, under which nothing is celebrated.
 */
internal fun finishSummary(model: ViewModel): FinishSummary? {
    if (model.train_blocked || model.hold_resolutions.isNotEmpty()) return null
    val today = model.today()
    val logged = model.lift_sessions.lastOrNull { it.epoch_day == today }
    val sets = if (logged == null) emptyList() else model.lifts.filter { it.observed_at in logged.first_at..logged.last_at }
    val done = model.session_done?.takeIf { it.epoch_day == today && it.sets_done > 0 }
    if (done != null) {
        return FinishSummary(
            title = done.title,
            exercises = doneExercises(done),
            complete = true,
            setsDone = done.sets_done,
            setsPlanned = done.sets_planned,
            lifted = done.lifted,
            minutes = done.minutes,
            reps = sets.sumOf { if (it.hold_sec == null) it.reps else 0 },
            holdSec = sets.sumOf { it.hold_sec ?: 0 },
            bests = done.bests,
        )
    }
    val row = model.week_plan.firstOrNull { it.epoch_day == today && it.session_type.discipline == SessionDiscipline.Lift } ?: return null
    val exercises = traceExercises(row.items)
    val setsDone = exercises.sumOf { it.done }
    if (setsDone == 0 || row.isDone) return null
    return FinishSummary(
        title = row.title,
        exercises = exercises,
        complete = false,
        setsDone = setsDone,
        setsPlanned = exercises.sumOf { it.sets },
        lifted = logged?.lifted,
        minutes = logged?.minutes,
        reps = sets.sumOf { if (it.hold_sec == null) it.reps else 0 },
        holdSec = sets.sumOf { it.hold_sec ?: 0 },
        bests = emptyList(),
    )
}

private fun shownKey(complete: Boolean) = if (complete) "finish_shown_day" else "finish_paused_day"

/** The finish screen shows once per session, and once for a session left open. Kept in
 *  the setup store, so a restart does not show it again. */
internal fun finishShown(store: KeyValueStore, day: Long, complete: Boolean): Boolean = store.getLong(shownKey(complete), -1L) == day

internal fun markFinishShown(store: KeyValueStore, day: Long, complete: Boolean) = store.edit { putLong(shownKey(complete), day) }

/** How long the session's line stands flat before it bends. */
private const val FlatMillis = 250

/** The three parts of the finish, each 0 to 1: the line bending into the mark, its disc
 *  filling, the new best counting up. */
private class FinishMotion(start: Float) {
    val bend = Animatable(start)
    val arrival = Animatable(start)
    val count = Animatable(start)
}

/**
 * The end of a lift session: its line bent into the lollo mark, the new bests with the
 * figures they beat, sets, weight or reps, time, and the week with today in it. A session
 * left open is the same screen without motion or haptic: it says "9 of 14 sets" and keeps
 * the open ones as outlines. The motion runs once; after a rotation or a restart the
 * screen stands in its end state, as it does from the start with animations off.
 */
@Composable
internal fun FinishScreen(summary: FinishSummary, model: ViewModel, onReviewSets: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var played by rememberSaveable { mutableStateOf(false) }
    val reduced = LocalReducedMotion.current
    val haptics = LocalHapticFeedback.current
    val motion = remember { FinishMotion(if (played || reduced || !summary.complete) 1f else 0f) }
    LaunchedEffect(summary.complete) {
        if (!summary.complete || played) return@LaunchedEffect
        played = true
        if (reduced) {
            haptics.play(Haptic.Finished)
            return@LaunchedEffect
        }
        motion.bend.snapTo(0f)
        motion.arrival.snapTo(0f)
        motion.count.snapTo(0f)
        motion.bend.animateTo(1f, tween(Motion.Bend, delayMillis = FlatMillis, easing = Motion.EaseOut))
        haptics.play(Haptic.Finished)
        motion.arrival.animateTo(1f, tween(Motion.Node, easing = Motion.EaseOut))
        motion.count.animateTo(1f, tween(Motion.CountUp, easing = Motion.EaseOut))
        if (summary.bests.isNotEmpty()) haptics.play(Haptic.Finished)
    }
    val title = if (summary.complete) stringResource(Res.string.today_done_title, summary.title) else summary.title
    val hero: @Composable () -> Unit = { FinishHero(title, summary, model.today(), motion, onClose) }
    val facts: @Composable ColumnScope.() -> Unit = {
        summary.bests.firstOrNull()?.let { BestCard(it) { motion.count.value } }
        FinishFigures(summary)
        model.this_week?.let { week ->
            Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
                WeekHeader(week, model.consistency, model.program)
                WeekRidge(ridgeDays(week, model.week_plan, model.today()))
            }
        }
        if (summary.bests.size > 1) OtherBests(summary.bests.drop(1))
    }
    val actions: @Composable () -> Unit = {
        // The screen stands in for the scaffold and its snackbars.
        UiMessageHost(Modifier.fillMaxWidth())
        FinishActions(onReviewSets, onClose)
    }
    val spacing = Arrangement.spacedBy(Space.Lg.dp)
    Box(
        Modifier
            .fillMaxSize()
            .background(BgTop)
            .statusBarsPadding()
            .navigationBarsPadding()
            .displayCutoutPadding()
            .testTag("finish-screen")
            .semantics { paneTitle = title },
    ) {
        if (LocalWindowLayout.current.sideControls) {
            TwoPaneRow(
                first = {
                    Column(Modifier.weight(1f).padding(horizontal = Space.Screen.dp)) {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { hero() }
                        actions()
                    }
                },
                second = {
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.Screen.dp, vertical = Space.Screen.dp),
                        verticalArrangement = spacing,
                        content = facts,
                    )
                },
            )
        } else {
            ReadableWidth { gutter ->
                Column(Modifier.fillMaxSize().padding(horizontal = gutter)) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = Space.Lg.dp), verticalArrangement = spacing) {
                        hero()
                        facts()
                    }
                    actions()
                }
            }
        }
    }
}

/** The mark's height on a phone, and where the window or the font leaves it less. */
private val HeroHeight = 288.dp
private val SmallHeroHeight = 190.dp

/** The share of the width the headline has above the bent line. */
private const val HeadlineShare = 0.58f

/** Where the line lies before it bends: under a headline of two lines and its date. */
private const val FlatUnderHeadline = 0.66f

/** The headline over the start of the line, the mark's disc at the other end. Where the
 *  headline is too long or too large for that corner, the mark stands under it. */
@Composable
private fun FinishHero(title: String, summary: FinishSummary, today: Long, motion: FinishMotion, onClose: () -> Unit) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val trace = @Composable { m: Modifier ->
        FinishTrace(summary.exercises, m, bend = { motion.bend.value }, arrival = { motion.arrival.value }, flatAt = FlatUnderHeadline)
    }
    val text = @Composable { style: TextStyle, m: Modifier ->
        Column(m) {
            Text(title, color = OnBgBody, style = style, modifier = Modifier.semantics { heading() })
            Text(planDateLabel(today), color = OnBgMuted, style = Type.Body)
        }
    }
    val close = @Composable {
        IconButton(onClick = onClose, modifier = Modifier.offset(x = -Space.Card.dp)) {
            Icon(painterResource(Res.drawable.ic_ui_close), contentDescription = stringResource(Res.string.main_close), tint = OnBgBody)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val corner = (width * HeadlineShare).roundToInt()
        val beside = remember(title, corner, density, measurer) {
            measurer.measure(title, Type.Headline, constraints = Constraints(maxWidth = corner)).let {
                it.lineCount <= 2 && it.multiParagraph.minIntrinsicWidth <= corner && density.fontScale <= BesideFontScale
            }
        }
        val short = LocalWindowLayout.current.shortHeight
        if (beside && !short) {
            Box(Modifier.height(HeroHeight)) {
                trace(Modifier.fillMaxSize().padding(top = Space.Md.dp))
                close()
                text(Type.Headline, Modifier.padding(top = ActionMinHeight).widthIn(max = with(density) { corner.toDp() }))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
                close()
                text(headlineStyle(title, width), Modifier)
                trace(Modifier.fillMaxWidth().padding(top = Space.Md.dp).height(SmallHeroHeight))
            }
        }
    }
}

/**
 * The largest new best, its figure counting up from the old one ([count] 0 to 1), and
 * the line of the days before it. TalkBack hears the final
 * figure at once. The "?" is there for an estimate, which needs one.
 */
@Composable
private fun BestCard(best: SessionBestView, count: () -> Float) {
    var why by rememberSaveable(best.entry_id) { mutableStateOf(false) }
    val evidence = best.evidence
    Box(Modifier.testTag("finish-best")) {
        PlainCard(contentPadding = PaddingValues(Space.Sheet.dp)) {
            Row {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.finish_new_best), color = Accent, style = Type.CaptionBold)
                    Text(stringResource(Res.string.today_join, best.exercise, best.measure), color = OnBgBody, style = Type.Title)
                }
                if (evidence != null) {
                    Box(Modifier.offset(x = DisclosureEdgeInset, y = -Space.Card.dp)) {
                        DisclosureButton(why, subject = best.exercise) { why = !why }
                    }
                }
            }
            val final = figureText(best.value)
            if (best.kind == BestKind.Variant) {
                Text(final, color = OnBgBody, style = Type.Headline)
            } else {
                val figure = @Composable { m: Modifier ->
                    FigureText(
                        countedFigure(best, count()),
                        Type.FigureLg,
                        m.clearAndSetSemantics { contentDescription = final },
                        unit = best.value.unit.ifEmpty { null },
                    )
                }
                val line = @Composable { m: Modifier -> if (best.series.size > 1) SeriesLine(best.series, m, count) }
                if (LocalDensity.current.fontScale > BesideFontScale) {
                    figure(Modifier.fillMaxWidth())
                    line(Modifier.fillMaxWidth())
                } else {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.Card.dp)) {
                        figure(Modifier.weight(1.2f))
                        line(Modifier.weight(1f))
                    }
                }
            }
            Text(bestGain(best), color = OnBgBody, style = Type.Body.copy(fontWeight = FontWeight.Medium))
            if (why && evidence != null) WhyDetail(why = best.why, evidence = evidence, showConfidence = true)
        }
    }
}

@Composable
private fun OtherBests(bests: List<SessionBestView>) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        SectionTitle(stringResource(Res.string.finish_more_bests))
        PlainCard(contentPadding = PaddingValues(Space.Sheet.dp)) {
            bests.forEachIndexed { i, best ->
                if (i > 0) HorizontalDivider(color = Hairline)
                BestRow(best, labelled = false)
            }
        }
    }
}

/** The figure [progress] of the way from the old best to the new one, with the decimals
 *  of the new one; the core's own text at the end. */
internal fun countedFigure(best: SessionBestView, progress: Float): String {
    if (progress >= 1f) return best.value.text
    val decimals = best.value.text.substringAfter('.', "").length
    return formatFixed(best.prior.value + (best.value.value - best.prior.value) * progress, decimals)
}

/** The best of each training day up to this one, with the first and the last date. */
@Composable
private fun SeriesLine(series: List<BestPointView>, modifier: Modifier, count: () -> Float) {
    val days = remember { localizedDayFormatter("MMMd") }
    Column(modifier.clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
        TrendLine(series.map { it.value.toFloat() }, Modifier.fillMaxWidth().height(64.dp), arrival = count)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(days.formatEpochDay(series.first().epoch_day), color = OnBgMuted, style = Type.ChipRegular)
            Text(days.formatEpochDay(series.last().epoch_day), color = OnBgMuted, style = Type.ChipRegular)
        }
    }
}

private class FinishFigure(val value: String, val unit: String?, val label: String)

/** What the session came to: its sets, then the weight lifted, or the reps and the time
 *  held of a session without weights, then how long it took. */
@Composable
private fun FinishFigures(s: FinishSummary) {
    val figures = buildList {
        val sets = if (s.complete) "${s.setsDone}" else stringResource(Res.string.main_done_run_of, "${s.setsDone}", "${s.setsPlanned}")
        add(FinishFigure(sets, null, pluralStringResource(Res.plurals.finish_sets, if (s.complete) s.setsDone else s.setsPlanned)))
        if (s.lifted != null) {
            add(FinishFigure(s.lifted.text, s.lifted.unit, stringResource(Res.string.finish_lifted)))
        } else {
            if (s.reps > 0) add(FinishFigure(groupedFigure(s.reps.toLong()), null, stringResource(Res.string.today_unit_reps)))
            if (s.holdSec > 0) add(FinishFigure(fmtClock(s.holdSec), null, stringResource(Res.string.finish_held)))
        }
        s.minutes?.let { add(FinishFigure("$it", stringResource(Res.string.log_unit_min), stringResource(Res.string.finish_minutes))) }
    }
    // Three stand side by side; four or a large font take two to a row.
    val perRow = if (figures.size > 3 || LocalDensity.current.fontScale > BesideFontScale) 2 else 3
    Column(verticalArrangement = Arrangement.spacedBy(Space.Card.dp)) {
        figures.chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(Space.Card.dp)) {
                row.forEach { f ->
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
                        FigureText(f.value, Type.FigureSm, unit = f.unit)
                        Text(f.label, color = OnBgMuted, style = Type.Caption)
                    }
                }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun FinishActions(onReviewSets: () -> Unit, onClose: () -> Unit) {
    val review = stringResource(Res.string.finish_review)
    val done = stringResource(Res.string.finish_close)
    val pad = Modifier.fillMaxWidth().padding(vertical = Space.Card.dp)
    if (LocalDensity.current.fontScale > BesideFontScale) {
        Column(pad, verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
            PrimaryButton(done, onClose, Modifier.fillMaxWidth().testTag("finish-done"), minHeight = LargeControlHeight)
            SecondaryButton(review, onReviewSets, Modifier.fillMaxWidth())
        }
    } else {
        Row(pad, horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
            SecondaryButton(review, onReviewSets, Modifier.weight(1f), minHeight = LargeControlHeight)
            PrimaryButton(done, onClose, Modifier.weight(1.3f).testTag("finish-done"), minHeight = LargeControlHeight)
        }
    }
}
