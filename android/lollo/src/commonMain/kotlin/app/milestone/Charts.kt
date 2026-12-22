package app.milestone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.history_bars_desc
import app.milestone.resources.history_bars_desc_empty
import app.milestone.resources.history_bars_total
import app.milestone.resources.history_days
import app.milestone.resources.history_exercise_chart_cd
import app.milestone.resources.history_exercise_period
import app.milestone.resources.history_exercise_point
import app.milestone.resources.history_weekly_bar_value
import app.milestone.resources.history_weekly_desc
import app.milestone.resources.history_weekly_desc_empty
import app.milestone.resources.history_weekly_desc_plan
import app.milestone.resources.history_weekly_plan_legend
import app.milestone.resources.history_weekly_this_week
import app.milestone.resources.main_today_axis
import app.milestone.resources.ui_sparkline_cd_down
import app.milestone.resources.ui_sparkline_cd_flat
import app.milestone.resources.ui_sparkline_cd_up
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A minimal accent line chart over an ordered numeric series with an end dot, no
 * axes, no labels. Plots the values as given. Renders nothing for a series shorter
 * than two points.
 */
@Composable
fun Sparkline(values: List<Float>, modifier: Modifier = Modifier) {
    if (values.size < 2) return
    // TalkBack can't see a Canvas: point count and the first→last direction.
    val first = values.first()
    val last = values.last()
    val trendRes = when {
        last > first -> Res.plurals.ui_sparkline_cd_up
        last < first -> Res.plurals.ui_sparkline_cd_down
        else -> Res.plurals.ui_sparkline_cd_flat
    }
    val desc = pluralStringResource(
        trendRes, values.size, values.size, trimDecimal(first.toDouble()), trimDecimal(last.toDouble()),
    )
    val color = Accent
    Canvas(modifier.semantics { contentDescription = desc }) {
        val minV = values.min()
        val maxV = values.max()
        val range = (maxV - minV).takeIf { it > 0f } ?: 1f
        // The end dot needs its own inset so it isn't clipped at the right/top edge.
        val dotR = stroke(3.2f)
        val stepX = (size.width - dotR) / (values.size - 1)
        // The inset also keeps the stroke's round cap inside the canvas on a new min/max.
        val inset = maxOf(stroke(2.4f) / 2f, dotR)
        val usableH = (size.height - inset * 2f).coerceAtLeast(1f)
        fun y(v: Float) = inset + (usableH - (v - minV) / range * usableH)
        var prev = Offset(0f, y(values[0]))
        for (i in 1 until values.size) {
            val cur = Offset(i * stepX, y(values[i]))
            drawLine(color, prev, cur, strokeWidth = stroke(2.4f), cap = StrokeCap.Round)
            prev = cur
        }
        drawCircle(color, radius = dotR, center = prev)
    }
}

private fun DrawScope.stroke(dp: Float): Float = dp * density

/**
 * Per-day running-distance bars: one accent bar per local day over the last [days]
 * days, height ∝ that day's summed distance ([kmByDay], km, keyed by local-day
 * index), every figure in the user's distance [unit]. Empty days read as the faint
 * baseline.
 */
@Composable
fun RunDistanceBars(
    kmByDay: Map<Long, Double>,
    todayLocalDay: Long,
    unit: DistanceUnit,
    days: Int,
    chartHeight: Dp,
) {
    val firstDay = todayLocalDay - (days - 1)
    val vals = (0 until days).map { metersToDisplay((kmByDay[firstDay + it] ?: 0.0) * 1000.0, unit) }
    val totalKm = vals.sum()
    val yMax = niceAxisCeiling(vals.max())

    val accent = Accent
    val dayFmt = remember { localizedDayFormatter("MMMd") }
    fun dayLabel(day: Long): String = dayFmt.formatEpochDay(day)

    // TalkBack summary of the canvas: window length, total distance, the longest day.
    val res = currentResources()
    val longestIdx = vals.indices.maxBy { vals[it] }
    val daysText = pluralStringResource(Res.plurals.history_days, days, days)
    val barsDesc = if (totalKm > 0.0) {
        stringResource(
            Res.string.history_bars_desc,
            daysText, spokenDistance(res, trimDecimal(totalKm), unit),
            spokenDistance(res, trimDecimal(vals[longestIdx]), unit), dayLabel(firstDay + longestIdx),
        )
    } else {
        stringResource(Res.string.history_bars_desc_empty, daysText)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Space.Sm.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisMaxLabel(yMax, unit)
            Text(
                stringResource(Res.string.history_bars_total, trimDecimal(totalKm), unit.distanceLabel),
                color = OnBgFaint,
                style = Type.Caption.merge(TabularFigures),
            )
        }
        val bars = rememberBarColors()
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .semantics { contentDescription = barsDesc },
        ) {
            drawDistanceBars(vals, yMax, bars) { accent }
        }
        AxisTicks(dayLabel(firstDay), stringResource(Res.string.main_today_axis))
    }
}

/** A round y-axis ceiling at or above [peak] (e.g. 8 / 10 / 15), 0 for none, so a
 *  chart's axis label reads cleanly. */
private fun niceAxisCeiling(peak: Double): Double = when {
    peak <= 0.0 -> 0.0
    peak <= 5.0 -> ceil(peak)
    peak <= 20.0 -> ceil(peak / 2.0) * 2.0
    else -> ceil(peak / 5.0) * 5.0
}

@Composable
private fun AxisMaxLabel(yMax: Double, unit: DistanceUnit, modifier: Modifier = Modifier) {
    Text(
        if (yMax > 0.0) "${trimDecimal(yMax)} ${unit.distanceLabel}" else EmptyValuePlaceholder,
        color = OnBgFaint,
        style = Type.Caption.merge(TabularFigures),
        modifier = modifier,
    )
}

/** Date ticks under a bar canvas: [start] under the oldest bar, [end] under the
 *  newest. The canvas draws oldest-left in every layout direction, so the ticks do too. */
@Composable
private fun AxisTicks(start: String, end: String) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(start, color = OnBgFaint, style = Type.Caption.merge(TabularFigures))
            Text(end, color = OnBgFaint, style = Type.Caption)
        }
    }
}

private class BarColors(val baseline: Color, val gridline: Color)

@Composable
private fun rememberBarColors(): BarColors {
    val baseline = OnBgBody.copy(alpha = HairlineAlpha.Card)
    val gridline = HairlineStrong
    return remember(baseline, gridline) { BarColors(baseline, gridline) }
}

/** A distance bar's width in its slot, and the radius of its top. */
private const val BarShare = 0.68f
private const val BarRadius = 5f

private fun DrawScope.barPath(i: Int, slots: Int, share: Float): Path {
    val slot = size.width / slots
    val w = slot * BarShare
    val left = slot * i + (slot - w) / 2f
    val r = CornerRadius(minOf(stroke(BarRadius), w / 2))
    return Path().apply { addRoundRect(RoundRect(left, size.height * (1 - share), left + w, size.height, r, r)) }
}

/** One bar per value from the plot's bottom edge, round at the top; an empty period is
 *  a short baseline. */
private fun DrawScope.drawDistanceBars(vals: List<Double>, yMax: Double, colors: BarColors, colorAt: (Int) -> Color) {
    if (yMax > 0.0) drawAxisCeiling(colors.gridline)
    vals.forEachIndexed { i, v ->
        if (v > 0.0) {
            drawPath(barPath(i, vals.size, (v / yMax).toFloat().coerceIn(0f, 1f)), colorAt(i))
        } else {
            val slot = size.width / vals.size
            drawRect(colors.baseline, Offset(slot * (i + (1 - BarShare) / 2), size.height - stroke(2f)), Size(slot * BarShare, stroke(2f)))
        }
    }
}

/** The y-max gridline of a bar chart: a dashed hairline across the top of the
 *  plot (where a full-scale bar ends), so the y-max label reads as the scale
 *  ceiling, not a value. Drawn before the bars so they sit over it. */
private fun DrawScope.drawAxisCeiling(color: Color) {
    val y = stroke(0.5f)
    drawLine(
        color = color,
        start = Offset(0f, y),
        end = Offset(size.width, y),
        strokeWidth = stroke(1f),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(stroke(2f), stroke(3f))),
    )
}

/** Line width of the planned week's outline, dp. */
private const val PlanOutline = 2f

/**
 * Weekly running distance: one accent bar per Monday-start local week of
 * [kmByWeek] (km keyed by the week's Monday epoch day; oldest left, this week
 * right), every figure in the user's distance [unit]. When the plan prescribes
 * running this week ([plannedKm], canonical km, 0 = none) an outlined bar around this
 * week's shows it. Tapping a bar reads out its week and distance ("Week of
 * Sep 21 · 16 mi"); tapping it again clears it. TalkBack reads a summary (total,
 * busiest week, this week, plan), then each week's figure from a node over its
 * bar, so no week needs the tap readout.
 */
@Composable
fun WeeklyDistanceChart(
    kmByWeek: Map<Long, Double>,
    plannedKm: Double,
    unit: DistanceUnit,
    chartHeight: Dp,
) {
    if (kmByWeek.isEmpty()) return
    val weekStarts = remember(kmByWeek) { kmByWeek.keys.sorted() }
    val vals = weekStarts.map { metersToDisplay(kmByWeek.getValue(it) * 1000.0, unit) }
    val n = weekStarts.size
    val planned = if (plannedKm > 0.0) metersToDisplay(plannedKm * 1000.0, unit) else 0.0
    val yMax = niceAxisCeiling(maxOf(vals.max(), planned))
    val total = vals.sum()
    var selected by remember(kmByWeek) { mutableStateOf<Int?>(null) }

    val accent = Accent
    val accentDimmed = Accent.copy(alpha = 0.45f)
    val planColor = NodeLine

    val weekFmt = remember { localizedDayFormatter("MMMd") }
    fun weekLabel(day: Long): String = weekFmt.formatEpochDay(day)
    val busiest = vals.indices.maxBy { vals[it] }
    val res = currentResources()
    fun spoken(v: Double) = spokenDistance(res, trimDecimal(v), unit)
    val planDesc = if (planned > 0.0) stringResource(Res.string.history_weekly_desc_plan, spoken(planned)) else ""
    val chartDesc = if (total > 0.0) {
        stringResource(
            Res.string.history_weekly_desc,
            n, spoken(total), spoken(vals[busiest]), weekLabel(weekStarts[busiest]), spoken(vals.last()),
        ) + planDesc
    } else {
        stringResource(Res.string.history_weekly_desc_empty, n) + planDesc
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Space.Sm.dp),
    ) {
        // The header speaks the chart's summary, so TalkBack reads it before the per-week
        // nodes below (a node under those full-size nodes would count as covered).
        Row(
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = chartDesc },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
        ) {
            AxisMaxLabel(yMax, unit)
            if (planned > 0.0) {
                // The rest of the line, wrapping there: the axis label is measured first
                // and stays whole.
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.Md.dp, Alignment.End),
                ) {
                    Canvas(Modifier.size(12.dp)) {
                        val w = stroke(PlanOutline)
                        drawRoundRect(planColor, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(stroke(3f)), Stroke(w))
                    }
                    Text(
                        stringResource(Res.string.history_weekly_plan_legend, trimDecimal(planned), unit.distanceLabel),
                        color = OnBgFaint,
                        style = Type.Caption.merge(TabularFigures),
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
            }
        }
        val bars = rememberBarColors()
        val weekDescs = weekStarts.mapIndexed { i, day ->
            stringResource(Res.string.history_weekly_bar_value, weekLabel(day), spoken(vals[i]))
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(chartHeight)
                .traversalGroup()
                .pointerInput(kmByWeek) {
                    detectTapGestures { tap ->
                        val i = (tap.x / (size.width.toFloat() / n)).toInt().coerceIn(0, n - 1)
                        selected = if (selected == i) null else i
                    }
                },
        ) {
            Canvas(Modifier.matchParentSize()) {
                val picked = selected
                drawDistanceBars(vals, yMax, bars) { i -> if (picked == null || picked == i) accent else accentDimmed }
                // Around this week's bar only: earlier plan weeks had their own targets.
                if (planned > 0.0) {
                    drawPath(barPath(n - 1, n, (planned / yMax).toFloat().coerceIn(0f, 1f)), planColor, style = Stroke(stroke(PlanOutline)))
                }
            }
            // One node per week over its bar; the bars run oldest-left in every
            // layout direction, so the slots do too.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(Modifier.matchParentSize()) {
                    weekDescs.forEach { desc ->
                        Box(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = desc })
                    }
                }
            }
        }
        AxisTicks(weekLabel(weekStarts.first()), stringResource(Res.string.history_weekly_this_week))
        selected?.let { i ->
            Text(
                stringResource(
                    Res.string.history_weekly_bar_value,
                    weekLabel(weekStarts[i]), "${trimDecimal(vals[i])} ${unit.distanceLabel}",
                ),
                color = OnBgBody,
                style = Type.Caption.merge(TabularFigures),
            )
        }
    }
}

/** Bounds of a value axis around [lo]..[hi], on a step of 1, 2 or 5 of a power of ten,
 *  and that step: two to four grid lines apart. */
internal fun valueAxis(lo: Double, hi: Double): Triple<Double, Double, Double> {
    val span = (hi - lo).takeIf { it > 0.0 } ?: maxOf(hi * 0.1, 1.0)
    val power = 10.0.pow(floor(log10(span / 2)))
    val step = listOf(1.0, 2.0, 5.0, 10.0).map { it * power }.first { span / it <= 3.0 }
    val from = (floor(lo / step) * step).coerceAtLeast(0.0)
    val to = ceil(hi / step - 1e-9) * step
    return Triple(from, if (to > from) to else from + step, step)
}

/** Points closer than this have no dots of their own, only the line. */
private const val LeastDotGap = 9f
private val RecordPlotHeight = 150.dp

/**
 * One exercise's figure per training day ([points], oldest first, at least two), on a
 * time axis with a labelled value axis. The first day with the highest value is the
 * large mark and carries its figure. Tapping reads out the nearest day; TalkBack reads
 * [title], the period, the first, the last and the best figure. Oldest left in every
 * layout direction, as every chart here.
 */
@Composable
internal fun RecordChart(title: String, points: List<BestPointView>, figure: (Double) -> String, today: Long) {
    if (points.size < 2) return
    val lift = Lift
    val best = Accent
    val ground = BgElevated
    val grid = Hairline
    val axisColor = OnBgMuted
    val top = remember(points) { points.maxBy { it.value } }
    val axis = remember(points) { valueAxis(points.minOf { it.value }, top.value) }
    val locale = currentAppLocale()
    val first = epochDayShortLabel(points.first().epoch_day, today, locale)
    val last = epochDayShortLabel(points.last().epoch_day, today, locale)
    val period = stringResource(Res.string.history_exercise_period, first, last)
    val spoken = stringResource(
        Res.string.history_exercise_chart_cd, title, period,
        figure(points.first().value), figure(points.last().value), figure(top.value), epochDayShortLabel(top.epoch_day, today, locale),
    )
    var picked by remember(points) { mutableStateOf<BestPointView?>(null) }
    val measurer = rememberTextMeasurer()
    val axisStyle = Type.ChipRegular.copy(color = axisColor)
    val bestStyle = Type.Chip.copy(color = OnBgBody)
    val density = LocalDensity.current
    val labels = remember(axis, axisStyle, density) {
        val (from, to, step) = axis
        generateSequence(from) { it + step }.takeWhile { it <= to + step / 2 }.map { it to measurer.measure(trimDecimal(it), axisStyle, maxLines = 1) }.toList()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        Text(title, color = OnBgBody, style = Type.BodyBold)
        val gutter = labels.maxOf { it.second.size.width } + with(density) { Space.Md.dp.roundToPx() }
        fun x(day: Long, width: Float): Float {
            val inset = gutter + BestRadius * density.density
            val span = (points.last().epoch_day - points.first().epoch_day).coerceAtLeast(1)
            return inset + (width - inset - BestRadius * density.density) * (day - points.first().epoch_day) / span
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(RecordPlotHeight)
                .semantics { contentDescription = spoken }
                .pointerInput(points) {
                    detectTapGestures { tap ->
                        val near = points.minBy { abs(x(it.epoch_day, size.width.toFloat()) - tap.x) }
                        picked = near.takeIf { it != picked }
                    }
                },
        ) {
            val bestLabel = measurer.measure(figure(top.value), bestStyle, maxLines = 1)
            // Room over the highest mark for its figure.
            val head = bestLabel.size.height + stroke(BestRadius + 4)
            val foot = labels.first().second.size.height / 2f
            val (from, to) = axis
            fun y(v: Double) = head + (size.height - head - foot) * (1 - ((v - from) / (to - from)).toFloat())
            // A large font leaves room for every second figure, or fewer.
            val every = ceil(labels.first().second.size.height * 1.1f / (y(from) - y(from + axis.third))).toInt().coerceAtLeast(1)
            labels.forEachIndexed { i, (v, text) ->
                drawLine(grid, Offset(gutter.toFloat(), y(v)), Offset(size.width, y(v)), stroke(1f))
                if (i % every == 0) drawText(text, topLeft = Offset(0f, y(v) - text.size.height / 2f))
            }
            val at = points.map { Offset(x(it.epoch_day, size.width), y(it.value)) }
            val line = Path().apply { at.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
            drawPath(line, lift, style = Stroke(stroke(2.5f), cap = StrokeCap.Round, join = StrokeJoin.Round))
            val dots = at.zipWithNext().all { (a, b) -> b.x - a.x >= stroke(LeastDotGap) }
            points.forEachIndexed { i, p ->
                if (dots || p == picked) drawDisc(at[i], stroke(if (p == picked) BestRadius else 4f), stroke(1.5f), lift, ground)
            }
            val mark = at[points.indexOf(top)]
            drawDisc(mark, stroke(BestRadius), stroke(2f), best, ground)
            val labelX = (mark.x - bestLabel.size.width / 2f).coerceIn(gutter.toFloat(), size.width - bestLabel.size.width)
            drawText(bestLabel, topLeft = Offset(labelX, mark.y - stroke(BestRadius + 2) - bestLabel.size.height))
        }
        AxisTicks(first, last)
        picked?.let {
            Text(
                stringResource(Res.string.history_exercise_point, epochDayShortLabel(it.epoch_day, today, locale), figure(it.value)),
                color = OnBgBody,
                style = Type.Caption,
            )
        }
    }
}

/** Radius of the best day's mark, dp. */
private const val BestRadius = 6f
