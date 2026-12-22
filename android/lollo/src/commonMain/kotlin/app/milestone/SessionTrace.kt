package app.milestone

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.milestone.resources.Res
import app.milestone.resources.trace_exercise_cd
import app.milestone.resources.trace_session_cd
import app.milestone.resources.trace_short_hold_cd
import app.milestone.resources.trace_short_reps_cd
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** A done set that fell short of the plan: its place among the exercise's sets, from 0,
 *  and the [count] it reached, in reps or in [seconds] of a hold. */
@Immutable
data class ShortSet(val index: Int, val count: Int, val seconds: Boolean = false)

/** One exercise of a drawn session: its [name] as shown under the line, and how many
 *  of its [sets] are [done], of these the [short] ones. Sets past the plan count as sets. */
@Immutable
data class TraceExercise(val name: String, val sets: Int, val done: Int, val short: List<ShortSet> = emptyList()) {
    internal val total: Int get() = maxOf(sets, done)
}

/** Above this many sets the nodes would touch, so each exercise is one bar that fills. */
internal const val MaxTraceNodes = 20

/**
 * Where a session's sets stand along a line of [width], in dp from its start:
 * [nodes] per set (index = the set's place in the session), or, when they would
 * touch, one of [bars] per exercise. Everything lies between [first] and [last].
 */
internal class SessionTraceLayout(exercises: List<TraceExercise>, first: Float, last: Float) {
    val count = exercises.sumOf { it.total }
    /** Distance between two sets of one exercise. */
    val pitch: Float
    val nodes: FloatArray
    /** Start and end of each exercise's bar. */
    val bars: List<ClosedFloatingPointRange<Float>>
    val segmented: Boolean

    init {
        val groups = exercises.count { it.total > 0 }
        val steps = (count - 1).coerceAtLeast(0) + GroupGap * (groups - 1).coerceAtLeast(0)
        pitch = if (steps > 0f) (last - first) / steps else last - first
        segmented = count > MaxTraceNodes || pitch < MinPitch
        nodes = FloatArray(count)
        var at = first
        var i = 0
        for (e in exercises) {
            repeat(e.total) {
                nodes[i++] = at
                at += pitch
            }
            if (e.total > 0) at += pitch * GroupGap
        }
        val gaps = BarGap * (exercises.size - 1).coerceAtLeast(0)
        val perSet = (last - first - gaps).coerceAtLeast(0f) / count.coerceAtLeast(1)
        var x = first
        bars = exercises.map { e ->
            val end = x + perSet * e.total
            (x..end).also { x = end + BarGap }
        }
    }

    /** Where set [set] of exercise [e] stands: its node, or its place in the bar. */
    fun at(exercises: List<TraceExercise>, e: Int, set: Int): Float =
        if (segmented) {
            bars[e].start + (bars[e].endInclusive - bars[e].start) * (set + 0.5f) / exercises[e].total
        } else {
            nodes[exercises.take(e).sumOf { it.total } + set]
        }

    private companion object {
        /** Extra distance between two exercises, in [pitch]es. */
        const val GroupGap = 0.9f
        /** Two done nodes closer than this (dp) would touch. */
        const val MinPitch = 13f
        const val BarGap = 6f
    }
}

private val TraceHeight = 48.dp

/** The room over the nodes; a taller figure of a short set moves the line down. */
private const val RoomOverNodes = 26f

/**
 * A lifting session as one line with a node per set, running to the ring that is the
 * end of the session. Done sets are filled, the next one is a larger ring in [Lift],
 * the rest are outlined; a set that is logged fills over [Motion.Node]. Over a set that
 * fell short of the plan stand the reps, or the seconds, it reached. Above
 * [MaxTraceNodes] sets each exercise is a bar that fills.
 *
 * [current] is the exercise the next set belongs to (the first unfinished one unless
 * given). With [labels] each exercise's name stands under its sets, on two lines where
 * one is too narrow; when the names don't fit side by side (a long name, a large font)
 * only the current one is drawn. Spoken as the sets done of the session and of each
 * exercise. Runs right to left under RTL.
 *
 * With [kind] Run the same line stands for a run and its nodes for the run's parts:
 * warm-up, repeats, whole kilometers. The caller silences it: its words count sets.
 */
@Composable
internal fun SessionTrace(
    exercises: List<TraceExercise>,
    modifier: Modifier = Modifier,
    current: Int = exercises.indexOfFirst { it.done < it.total },
    labels: Boolean = true,
    ground: Color = BgTop,
    kind: TraceKind = TraceKind.Lift,
) {
    val ink = rememberTraceInk(ground).let { if (kind == TraceKind.Lift) it else it.copy(lift = it.of(kind)) }
    val desc = sessionDescription(exercises)
    val fills = exercises.mapIndexed { i, e ->
        key(i) { animateFloatAsState(e.done.toFloat(), Motion.spec(Motion.Node)) }
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    BoxWithConstraints(modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = desc }) {
        val density = LocalDensity.current
        val width = maxWidth.value
        val layout = remember(exercises, width) { SessionTraceLayout(exercises, FirstNodeX, width - TailWidth) }
        val measurer = rememberTextMeasurer()
        val currentStyle = Type.Chip.copy(color = OnBgBody)
        val otherStyle = Type.ChipMedium.copy(color = OnBgMuted)
        val widthPx = constraints.maxWidth
        // (label, its left edge in px from the line's start)
        val placed: List<Pair<TextLayoutResult, Float>> = remember(exercises, current, labels, layout, density, measurer, currentStyle, otherStyle) {
            if (!labels) return@remember emptyList()
            fun left(text: TextLayoutResult, i: Int): Float {
                val center = (layout.bars[i].takeIf { layout.segmented }?.let { it.start + it.endInclusive } ?: layout.span(exercises, i)) / 2
                return (center * density.density - text.size.width / 2f).coerceIn(0f, (widthPx - text.size.width).coerceAtLeast(0).toFloat())
            }
            val gap = Space.Md * density.density
            fun fits(row: List<Pair<TextLayoutResult, Float>>) =
                row.zipWithNext().all { (a, b) -> a.second + a.first.size.width + gap <= b.second } && row.all { it.first.size.width <= widthPx }
            val shown = exercises.indices.filter { exercises[it].total > 0 }
            fun style(i: Int) = if (i == current) currentStyle else otherStyle
            val oneLine = shown.map { i ->
                val text = measurer.measure(exercises[i].name, style(i), maxLines = 1, softWrap = false)
                text to left(text, i)
            }
            val twoLines = if (fits(oneLine)) null else shown.map { i ->
                val sets = exercises[i].total
                val slot = (layout.pitch * density.density * (sets + 0.9f) - gap).toInt()
                val text = measurer.measure(
                    exercises[i].name, style(i).copy(textAlign = TextAlign.Center), maxLines = 2, constraints = Constraints(maxWidth = slot.coerceIn(1, widthPx.coerceAtLeast(1))),
                )
                if (text.hasVisualOverflow || text.multiParagraph.minIntrinsicWidth > slot) null else text to left(text, i)
            }.takeIf { null !in it }?.filterNotNull()?.takeIf { !layout.segmented && fits(it) }
            when {
                twoLines != null -> twoLines
                fits(oneLine) -> oneLine
                current !in exercises.indices -> emptyList()
                else -> {
                    val text = measurer.measure(
                        exercises[current].name, currentStyle, TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = widthPx),
                    )
                    listOf(text to left(text, current))
                }
            }
        }
        val short: List<Pair<TextLayoutResult, Float>> = remember(exercises, layout, density, measurer, otherStyle) {
            val row = ArrayList<Pair<TextLayoutResult, Float>>()
            exercises.forEachIndexed { e, exercise ->
                exercise.short.forEach { set ->
                    val text = measurer.measure("${set.count}", otherStyle, maxLines = 1, softWrap = false)
                    val left = layout.at(exercises, e, set.index) * density.density - text.size.width / 2f
                    // Two that would run into each other cannot both be read.
                    if (row.lastOrNull()?.let { (t, x) -> x + t.size.width <= left } != false) row += text to left
                }
            }
            row
        }
        val labelHeight = with(density) { (placed.maxOfOrNull { it.first.size.height } ?: 0).toDp() }
        val shortHeight = with(density) { (short.maxOfOrNull { it.first.size.height } ?: 0).toDp() }
        val down = (shortHeight - RoomOverNodes.dp).coerceAtLeast(0.dp)
        Canvas(Modifier.fillMaxWidth().height(down + TraceHeight + labelHeight)) {
            fun draw(text: TextLayoutResult, left: Float, top: Float) =
                drawText(text, topLeft = Offset(if (rtl) size.width - left - text.size.width else left, top))
            translate(top = down.toPx()) {
                withTransform({ if (rtl) scale(-1f, 1f) }) { drawSession(exercises, layout, fills, current, ink, rtl) }
            }
            for ((text, left) in placed) draw(text, left, (down + TraceHeight).toPx())
            for ((text, left) in short) draw(text, left, (down + RoomOverNodes.dp).toPx() - text.size.height)
        }
    }
}

/** The first and last node of exercise [i], added. */
private fun SessionTraceLayout.span(exercises: List<TraceExercise>, i: Int): Float {
    val from = exercises.take(i).sumOf { it.total }
    return nodes[from] + nodes[from + exercises[i].total - 1]
}

@Composable
private fun sessionDescription(exercises: List<TraceExercise>): String {
    val total = exercises.sumOf { it.total }
    val head = pluralStringResource(Res.plurals.trace_session_cd, total, exercises.sumOf { it.done }, total)
    return (listOf(head) + exercises.flatMap { exerciseDescription(it) }).joinToString(", ")
}

@Composable
private fun exerciseDescription(e: TraceExercise): List<String> =
    listOf(stringResource(Res.string.trace_exercise_cd, e.name, e.done, e.total)) + e.short.map {
        val text = if (it.seconds) Res.plurals.trace_short_hold_cd else Res.plurals.trace_short_reps_cd
        pluralStringResource(text, it.count, it.index + 1, it.count)
    }

// The flat line's geometry, in dp.
private const val StartX = 7f
private const val FirstNodeX = 30f
/** From the last set to the end of the line: the curve up to the end ring. */
private const val TailWidth = 62f
private const val LineY = 35f
private const val EndRadius = 10f

private fun DrawScope.drawSession(
    exercises: List<TraceExercise>,
    layout: SessionTraceLayout,
    fills: List<State<Float>>,
    current: Int,
    ink: TraceInk,
    flipped: Boolean,
) {
    val d = density
    val y = LineY * d
    val end = Offset(size.width - (EndRadius + 2) * d, (EndRadius + 2) * d)
    val bend = size.width - TailWidth * d + 10 * d
    val tail = Path().apply {
        moveTo(bend, y)
        cubicTo(bend + 22 * d, y, end.x - 18 * d, y - 2 * d, end.x, end.y)
    }
    val finished = exercises.isNotEmpty() && exercises.all { it.done >= it.total }
    val lineWidth = 4 * d
    drawLine(ink.line, Offset(StartX * d, y), Offset(bend, y), lineWidth, StrokeCap.Round)
    drawPath(tail, if (finished) ink.lift else ink.line, style = Stroke(if (finished) 5 * d else lineWidth, cap = StrokeCap.Round))
    if (finished) drawLine(ink.lift, Offset(StartX * d, y), Offset(bend, y), 5 * d, StrokeCap.Round)
    drawRing(end, EndRadius * d, 2.4f * d, if (finished) ink.lift else ink.node, ink.ground)
    if (finished) drawCircle(ink.run, 4 * d, end)

    if (layout.segmented) drawBars(exercises, layout, fills, current, y, ink) else drawNodes(exercises, layout, fills, current, y, ink, flipped)
    drawRing(Offset(StartX * d, y), 6.5f * d, 3.2f * d, ink.lift, ink.ground)
}

private fun DrawScope.drawNodes(
    exercises: List<TraceExercise>,
    layout: SessionTraceLayout,
    fills: List<State<Float>>,
    current: Int,
    y: Float,
    ink: TraceInk,
    flipped: Boolean,
) {
    val d = density
    val ahead = minOf(5.6f, layout.pitch * 0.34f) * d
    val done = minOf(7.5f, layout.pitch * 0.46f) * d
    var from = StartX * d
    var joined = true
    var i = 0
    exercises.forEachIndexed { e, exercise ->
        for (set in 0 until exercise.total) {
            val x = layout.nodes[i++] * d
            val next = e == current && set == exercise.done
            // The line is inked where it joins done sets, and up to the next one.
            if (joined && (set < exercise.done || next)) drawLine(ink.lift, Offset(from, y), Offset(x, y), 5 * d, StrokeCap.Round)
            joined = set < exercise.done
            from = x
        }
    }
    i = 0
    exercises.forEachIndexed { e, exercise ->
        val filled = fills[e].value
        for (set in 0 until exercise.total) {
            val center = Offset(layout.nodes[i++] * d, y)
            val fill = (filled - set).coerceIn(0f, 1f)
            when {
                fill > 0f -> {
                    if (fill < 1f) drawRing(center, done, 2.6f * d, ink.lift, ink.ground)
                    drawCircle(ink.lift, done * fill, center)
                    drawCheck(center, done, ink.ground, fill, flipped)
                }
                e == current && set == exercise.done -> drawRing(center, done + 2 * d, 3.2f * d, ink.lift, ink.ground)
                else -> drawRing(center, ahead, 2 * d, ink.node, ink.ground)
            }
        }
    }
}

private fun DrawScope.drawBars(
    exercises: List<TraceExercise>,
    layout: SessionTraceLayout,
    fills: List<State<Float>>,
    current: Int,
    y: Float,
    ink: TraceInk,
) {
    val d = density
    val height = 11 * d
    val corner = CornerRadius(height / 2)
    val outline = 2 * d
    exercises.forEachIndexed { e, exercise ->
        if (exercise.total == 0) return@forEachIndexed
        val bar = layout.bars[e]
        val left = bar.start * d
        val width = (bar.endInclusive - bar.start) * d
        val top = y - height / 2
        drawRoundRect(ink.ground, Offset(left, top), Size(width, height), corner)
        val color = if (e == current) ink.lift else ink.node
        drawRoundRect(color, Offset(left + outline / 2, top + outline / 2), Size(width - outline, height - outline), corner, Stroke(outline))
        val fill = width * (fills[e].value / exercise.total).coerceIn(0f, 1f)
        if (fill > 0f) drawRoundRect(ink.lift, Offset(left, top), Size(maxOf(fill, height), height), corner)
    }
}

// The lollo mark's trace (ic_brand_mark): the control points of its curve, as
// fractions of the way from the start ring to the goal disc.
private const val C1X = 0.238f
private const val C1Y = 0.609f
private const val C2X = 0.81f
private const val C2Y = 0.304f

private const val FlatStartRadius = 6.5f
private const val MarkStartRadius = 17f
private const val MarkEndRadius = 40f

/**
 * A finished session: its line bent into the lollo mark, a dot in it for every set.
 * Fills the size of its [modifier]; about 250dp high suits a phone.
 *
 * [bend] is 0 for the flat line and 1 for the mark, [arrival] fills the goal disc and
 * draws its check: the caller animates them ([Motion.Bend], then [Motion.Node]) and
 * passes 1 for both when [LocalReducedMotion] is set. The flat line lies [flatAt] of the
 * way down, which a caller sets to keep it clear of text. A session cut short keeps the
 * sets that were not done as outlines and its goal as a ring. Above [MaxTraceNodes]
 * sets the line has a gap between exercises in place of the dots. Spoken as
 * [SessionTrace], or not at all when [silent] (an illustration); mirrored under RTL.
 */
@Composable
internal fun FinishTrace(
    exercises: List<TraceExercise>,
    modifier: Modifier = Modifier,
    bend: () -> Float = { 1f },
    arrival: () -> Float = { 1f },
    ground: Color = BgTop,
    silent: Boolean = false,
    flatAt: Float = 0.4f,
) {
    val ink = rememberTraceInk(ground)
    val onAccent = OnAccent
    val desc = if (silent) null else sessionDescription(exercises)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.clearAndSetSemantics { if (desc != null) contentDescription = desc }) {
        withTransform({ if (rtl) scale(-1f, 1f) }) { drawFinish(exercises, bend(), arrival(), ink, onAccent, rtl, flatAt) }
    }
}

private fun DrawScope.drawFinish(exercises: List<TraceExercise>, bend: Float, arrival: Float, ink: TraceInk, onAccent: Color, flipped: Boolean, flatAt: Float) {
    val d = density
    val total = exercises.sumOf { it.total }
    if (total == 0) return
    val complete = exercises.all { it.done >= it.total }
    val startR = lerp(FlatStartRadius, MarkStartRadius, bend) * d
    val endR = lerp(EndRadius, MarkEndRadius, bend) * d
    val width = lerp(5f, 17f, bend) * d
    val flatY = size.height * flatAt
    val start = Offset(maxOf(size.width * 0.1f, MarkStartRadius * d), lerp(flatY, size.height - MarkStartRadius * d, bend))
    val end = Offset(size.width - MarkEndRadius * d, lerp(flatY, MarkEndRadius * d, bend))
    val run = end - start
    val path = Path().apply {
        moveTo(start.x, start.y)
        cubicTo(
            start.x + run.x * C1X, start.y + run.y * C1Y,
            start.x + run.x * C2X, start.y + run.y * C2Y,
            end.x, end.y,
        )
    }
    val measure = PathMeasure().apply { setPath(path, false) }
    val from = startR + 11 * d
    val to = measure.length - endR - 9 * d
    val layout = SessionTraceLayout(exercises, from / d, to / d)

    drawPath(path, if (complete) ink.lift else ink.line, style = Stroke(width, cap = StrokeCap.Round))
    fun ink(a: Float, b: Float) {
        val part = Path()
        if (b > a && measure.getSegment(a, b, part, true)) drawPath(part, ink.lift, style = Stroke(width, cap = StrokeCap.Butt))
    }
    if (total > MaxTraceNodes) {
        exercises.forEachIndexed { e, exercise ->
            val bar = layout.bars[e]
            if (!complete && exercise.total > 0) {
                val a = if (e == 0) 0f else bar.start * d
                ink(a, a + (bar.endInclusive * d - a) * exercise.done / exercise.total)
            }
            if (e > 0) {
                val gap = Path()
                measure.getSegment(bar.start * d - 5 * d, bar.start * d - d, gap, true)
                drawPath(gap, ink.ground, style = Stroke(width + 2 * d, cap = StrokeCap.Butt))
            }
        }
    } else {
        val done = exercises.flatMap { e -> List(e.total) { it < e.done } }
        if (!complete) {
            var i = 0
            while (i < total) {
                if (!done[i]) { i++; continue }
                var last = i
                while (last + 1 < total && done[last + 1]) last++
                val a = if (i == 0) 0f else (layout.nodes[i - 1] + layout.nodes[i]) / 2 * d
                val b = if (last == total - 1) measure.length else (layout.nodes[last] + layout.nodes[last + 1]) / 2 * d
                ink(a, b)
                i = last + 1
            }
        }
        val dot = minOf(4.6f, layout.pitch * 0.3f) * d
        for (i in 0 until total) {
            val at = measure.getPosition(layout.nodes[i] * d)
            when {
                !done[i] -> drawRing(at, dot + 1.5f * d, 2 * d, ink.node, ink.ground)
                // The flat line's filled nodes sink into the widening line as the dots open.
                else -> {
                    drawCircle(ink.lift, 6 * d, at)
                    drawCircle(ink.ground, dot * bend, at)
                }
            }
        }
    }
    drawRing(start, startR, lerp(3.2f, 9f, bend) * d, ink.lift, ink.ground)
    drawRing(end, endR, lerp(2.4f, 5f, bend) * d, if (complete) ink.lift else ink.node, ink.ground)
    if (complete && arrival > 0f) {
        drawCircle(ink.run, endR * arrival, end)
        drawCheck(end, endR, onAccent, arrival, flipped)
    }
}
