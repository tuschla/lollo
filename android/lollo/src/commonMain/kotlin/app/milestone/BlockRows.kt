package app.milestone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.milestone.resources.Res
import app.milestone.resources.trace_block_caption
import app.milestone.resources.trace_block_caption_done
import app.milestone.resources.trace_kind_lift
import app.milestone.resources.trace_kind_run
import app.milestone.resources.trace_open_day
import kotlinx.datetime.DayOfWeek
import org.jetbrains.compose.resources.stringResource

/** One session of a [BlockWeek]. [size] is how long it is beside the block's longest,
 *  0 to 1. */
@Immutable
data class BlockSession(val kind: TraceKind, val size: Float, val done: Boolean)

/** One week of a [BlockRows]: a [label] ("Wk 3"), its [total] ("28.2 km", or the date
 *  of a week ahead), what TalkBack says for the row ([spoken]) and the sessions of its
 *  seven [days], Monday first. [current] is the week today is in. */
@Immutable
data class BlockWeek(
    val label: String,
    val total: String,
    val spoken: String,
    val days: List<List<BlockSession>>,
    val current: Boolean = false,
)

/** A week that opens nothing; one with days to tap is [ActionMinHeight] high. */
private val RowHeight = 34.dp
/** A narrower day would let the marks, or the weekday initials, touch: the week's label
 *  then takes its own line. */
private val LeastDayWidth = 20.dp
private const val SmallMark = 4.5f
/** The longest session's, where a day is wide enough for it. */
private const val LargeMark = 12f
/** Each of two marks that share a day, at most. */
private const val PairMark = 5.5f

/**
 * A training block as a row per week and a mark per session: filled when done, an
 * outline while planned, larger for a longer session. A caption under the rows names
 * the marks.
 *
 * [onDayClick] gets the week and weekday of a tapped day with a done session; the
 * whole grid is one tap surface divided by day, and TalkBack offers the same as
 * actions of each week's row. At a large font the label and the total stand over
 * their week. Runs right to left under RTL.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BlockRows(
    weeks: List<BlockWeek>,
    modifier: Modifier = Modifier,
    ground: Color = BgTop,
    onDayClick: ((week: Int, day: Int) -> Unit)? = null,
) {
    if (weeks.isEmpty()) return
    val ink = rememberTraceInk(ground)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val locale = currentAppLocale()
    val initials = remember(locale) { DayOfWeek.entries.map { weekdayName(it, WeekdayWidth.Narrow, locale) } }
    val openLabels = remember(locale) { DayOfWeek.entries.map { weekdayName(it, WeekdayWidth.Full, locale) } }
        .map { stringResource(Res.string.trace_open_day, it) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            fun widest(texts: List<String>) = with(density) {
                texts.maxOf { measurer.measure(it, Type.CaptionBold, maxLines = 1, softWrap = false).size.width }.toDp()
            }
            val labelWidth = remember(weeks, density, measurer) { widest(weeks.map { it.label }) }
            val totalWidth = remember(weeks, density, measurer) { widest(weeks.map { it.total }) }
            val besideWidth = maxWidth - labelWidth - totalWidth - Space.Md.dp * 2
            val dayWidth = remember(initials, density, measurer) { maxOf(LeastDayWidth, widest(initials) + Space.Md.dp) }
            val beside = besideWidth / 7 >= dayWidth
            val gridWidth = if (beside) besideWidth else maxWidth
            Column(verticalArrangement = Arrangement.spacedBy(if (beside) 0.dp else Space.Sm.dp)) {
                // Decorative for TalkBack: each week's row speaks its days.
                Row(
                    Modifier
                        .padding(start = if (beside) labelWidth + Space.Md.dp else 0.dp)
                        .width(gridWidth)
                        .clearAndSetSemantics { },
                ) {
                    initials.forEach {
                        Text(it, color = OnBgMuted, style = Type.Chip, textAlign = TextAlign.Center, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
                    }
                }
                weeks.forEachIndexed { w, week ->
                    val labelStyle = if (week.current) Type.CaptionBold else Type.Caption
                    val labelColor = if (week.current) OnBgBody else OnBgMuted
                    val rowSemantics = Modifier.clearAndSetSemantics {
                        contentDescription = week.spoken
                        if (onDayClick != null) {
                            customActions = week.days.indices.filter { day -> week.days[day].any { it.done } }.map { day ->
                                CustomAccessibilityAction(openLabels[day]) { onDayClick(w, day); true }
                            }
                        }
                    }
                    val grid = @Composable {
                        WeekMarks(week, ink, Modifier.width(gridWidth), onDayClick?.let { open -> { day -> open(w, day) } })
                    }
                    if (beside) {
                        Row(rowSemantics, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
                            Text(week.label, color = labelColor, style = labelStyle, maxLines = 1, softWrap = false, modifier = Modifier.width(labelWidth))
                            grid()
                            Text(
                                week.total, color = labelColor, style = labelStyle, textAlign = TextAlign.End,
                                maxLines = 1, softWrap = false, modifier = Modifier.width(totalWidth),
                            )
                        }
                    } else {
                        Column(rowSemantics) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
                                Text(week.label, color = labelColor, style = labelStyle, modifier = Modifier.weight(1f))
                                Text(week.total, color = labelColor, style = labelStyle, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                            }
                            grid()
                        }
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.Card.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            val kinds = remember(weeks) { weeks.flatMap { w -> w.days.flatten().map { it.kind } }.toSet() }
            if (TraceKind.Lift in kinds) LegendMark(TraceKind.Lift, stringResource(Res.string.trace_kind_lift), ink)
            if (TraceKind.Run in kinds) LegendMark(TraceKind.Run, stringResource(Res.string.trace_kind_run), ink)
            val planned = remember(weeks) { weeks.any { w -> w.days.any { day -> day.any { !it.done } } } }
            Text(stringResource(if (planned) Res.string.trace_block_caption else Res.string.trace_block_caption_done), color = OnBgMuted, style = Type.Caption)
        }
    }
}

@Composable
private fun LegendMark(kind: TraceKind, label: String, ink: TraceInk) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
        Canvas(Modifier.size(IconSize.Inline)) { drawDisc(center, 6 * density, 0f, ink.of(kind), ink.ground, ink.square(kind)) }
        Text(label, color = OnBgBody, style = Type.CaptionBold)
    }
}

@Composable
private fun WeekMarks(week: BlockWeek, ink: TraceInk, modifier: Modifier, onDay: ((Int) -> Unit)?) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val open by rememberUpdatedState(onDay)
    val tap = if (onDay == null) {
        Modifier
    } else {
        Modifier.pointerInput(week, rtl) {
            detectTapGestures { at ->
                val slot = (at.x * week.days.size / size.width).toInt().coerceIn(0, week.days.lastIndex)
                val day = if (rtl) week.days.lastIndex - slot else slot
                if (week.days[day].any { it.done }) open?.invoke(day)
            }
        }
    }
    Canvas(modifier.height(if (onDay == null) RowHeight else ActionMinHeight).then(tap)) { drawWeek(week, ink, rtl) }
}

private fun DrawScope.drawWeek(week: BlockWeek, ink: TraceInk, rtl: Boolean) {
    val d = density
    val n = week.days.size
    val slot = size.width / n
    val y = size.height / 2
    drawLine(ink.line, Offset(slot / 2, y), Offset(size.width - slot / 2, y), 3 * d)
    week.days.forEachIndexed { i, sessions ->
        val large = minOf(LargeMark * d, slot / 2 - d)
        val center = Offset(((if (rtl) n - 1 - i else i) + 0.5f) * slot, y)
        if (sessions.isEmpty()) {
            drawCircle(ink.node, 2.2f * d, center)
            return@forEachIndexed
        }
        val shown = sessions.take(2)
        shown.forEachIndexed { k, s ->
            val single = shown.size == 1
            val r = lerp(SmallMark * d, if (single) large else PairMark * d, s.size.coerceIn(0f, 1f))
            val side = if (single) 0f else (k * 2 - 1) * PairMark * d * if (rtl) -1 else 1
            val at = center + Offset(side, 0f)
            if (s.done) {
                drawDisc(at, r, 1.5f * d, ink.of(s.kind), ink.ground, ink.square(s.kind))
            } else {
                drawRing(at, r, 2 * d, ink.of(s.kind), ink.ground, ink.square(s.kind))
            }
        }
    }
}
