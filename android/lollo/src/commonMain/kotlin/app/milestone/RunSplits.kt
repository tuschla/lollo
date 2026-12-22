package app.milestone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.main_chip_safety
import app.milestone.resources.main_splits
import app.milestone.resources.run_pace_by_km
import app.milestone.resources.run_pace_by_mi
import app.milestone.resources.run_pace_chart_cd
import app.milestone.resources.run_pace_chart_range_cd
import app.milestone.resources.run_pace_fastest_km
import app.milestone.resources.run_pace_fastest_mi
import app.milestone.resources.run_split_cd
import app.milestone.resources.run_split_cd_fastest
import app.milestone.resources.run_split_cd_partial
import app.milestone.resources.run_split_cd_slowest
import app.milestone.resources.run_split_even
import app.milestone.resources.run_split_faster
import app.milestone.resources.run_split_fastest
import app.milestone.resources.run_split_slower
import app.milestone.resources.run_split_slowest
import app.milestone.resources.run_splits_hide
import app.milestone.resources.run_splits_show_all
import app.milestone.resources.track_cd_pace_km
import app.milestone.resources.track_cd_pace_mi
import kotlin.math.abs
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** A split bar's fill: the fastest full split, another full split, the partial one. */
internal enum class SplitTone { Accent, Faint, Partial }

/** The word beside the fastest / slowest split's delta. */
internal enum class SplitTag { Fastest, Slowest }

/** One split's derived figures: bar [fraction] of the chart, [tone], [deltaSec]
 *  versus the average full split (null for the partial one) and its [tag]. */
internal data class SplitBar(val fraction: Float, val tone: SplitTone, val deltaSec: Int?, val tag: SplitTag?)

/**
 * Bars for the pace chart: height is speed normalised on `[SplitBarBaseline × slowest speed, fastest speed]`, so the
 * fastest split fills the chart and one 5% slower reads about 75%. With 3 or more
 * full splits only the fastest is `Accent` (the rest `AccentFaint`, and all of them at
 * one even pace), else every full bar is; the partial split is its own tone. Fastest / Slowest tags only with 3+
 * full splits whose fastest and slowest paces read differently. A split without a
 * numeric pace gets an empty bar.
 */
internal fun splitBars(splits: List<RunSplitView>): List<SplitBar> {
    val timed = splits.filter { it.seconds_per_unit > 0 }
    val full = timed.filter { !it.partial }
    val hi = timed.maxOfOrNull { 1.0 / it.seconds_per_unit } ?: 0.0
    val lo = SplitBarBaseline * (timed.minOfOrNull { 1.0 / it.seconds_per_unit } ?: 0.0)
    val avg = if (full.isEmpty()) 0.0 else full.sumOf { it.seconds_per_unit }.toDouble() / full.size
    val fastest = full.minByOrNull { it.seconds_per_unit }
    val slowest = full.maxByOrNull { it.seconds_per_unit }
    val tagged = full.size >= 3 && fastest != null && slowest != null && fastest.pace != slowest.pace
    return splits.map { s ->
        val sec = s.seconds_per_unit
        val fraction = when {
            sec <= 0 -> 0f
            hi - lo <= 0.0 -> 1f
            else -> ((1.0 / sec - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f)
        }
        val tone = when {
            s.partial -> SplitTone.Partial
            full.size < 3 || (tagged && s === fastest) -> SplitTone.Accent
            else -> SplitTone.Faint
        }
        val delta = if (s.partial || sec <= 0 || full.isEmpty()) null else (sec - avg).roundOrZero().toInt()
        val tag = when {
            !tagged -> null
            s === fastest -> SplitTag.Fastest
            s === slowest -> SplitTag.Slowest
            else -> null
        }
        SplitBar(fraction, tone, delta, tag)
    }
}

/** "−0:04" (faster), "+0:07" (slower), "±0:00": a split's pace versus the average. */
internal fun splitDeltaLabel(deltaSec: Int): String {
    val sign = when {
        deltaSec < 0 -> "\u2212"
        deltaSec > 0 -> "+"
        else -> "±"
    }
    val a = abs(deltaSec)
    return "$sign${a / 60}:${zeroPad(a % 60)}"
}

private fun partialLength(splits: List<RunSplitView>, i: Int, unit: DistanceUnit): Double {
    val prevKm = if (i > 0) splits[i - 1].distance_km else 0.0
    return metersToDisplay((splits[i].distance_km - prevKm) * 1000.0, unit)
}

/** The partial split's index: "¼", "½" or "¾" when it rounds to a quarter, else "0.18". */
internal fun partialIndexLabel(length: Double): String = when ((length * 4).roundOrZero().toInt()) {
    1 -> "¼"
    2 -> "½"
    3 -> "¾"
    else -> displayFigure(length)
}

private val SplitRowHeight = 40.dp

/** Minimum width of the split index column. */
private val SplitIndexWidth = 24.dp

/** Splits the pace chart needs before it says more than the run's average. */
internal const val MinChartSplits = 2

private val PaceBarsHeight = 64.dp
private val PaceBarMaxGap = 4.dp
private val PaceBarMaxWidth = 48.dp

/** Every timed split shows, however slow it was. */
private val PaceBarMinHeight = 6.dp

/** Past this many splits the axis numbers the first, every [PaceAxisStep]th and the last full one. */
private const val PaceAxisAll = 10
private const val PaceAxisStep = 5

/**
 * The run's pace per km or mile as bars, the fastest split the tallest ([splitBars]),
 * under its title and the fastest split in words. One spoken node: the splits in
 * figures are in the run detail's list.
 */
@Composable
internal fun PaceBySplit(splits: List<RunSplitView>, unit: DistanceUnit) {
    val res = currentResources()
    val mi = unit == DistanceUnit.Mi
    val bars = remember(splits) { splitBars(splits) }
    val fastest = splits.getOrNull(bars.indexOfFirst { it.tag == SplitTag.Fastest })
    val slowest = splits.getOrNull(bars.indexOfFirst { it.tag == SplitTag.Slowest })
    val count = pluralStringResource(Res.plurals.run_pace_chart_cd, splits.size, splits.size)
    val spoken = if (fastest != null && slowest != null) {
        stringResource(Res.string.run_pace_chart_range_cd, count, fastest.index, splitPaceSpoken(res, fastest, unit), slowest.index, splitPaceSpoken(res, slowest, unit))
    } else {
        count
    }
    val accent = Accent
    val faint = AccentFaint
    val partial = OnBgFaint.copy(alpha = PartialBarAlpha)
    val measurer = rememberTextMeasurer()
    val axis = Type.Chip.copy(color = OnBgMuted).merge(TabularFigures)
    val axisHeight = with(LocalDensity.current) { measurer.measure("0", axis).size.height.toDp() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        SectionTitle(
            stringResource(if (mi) Res.string.run_pace_by_mi else Res.string.run_pace_by_km),
            trailing = fastest?.let { stringResource(if (mi) Res.string.run_pace_fastest_mi else Res.string.run_pace_fastest_km, it.pace, it.index) },
        )
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(PaceBarsHeight + Space.Sm.dp + axisHeight)
                .clearAndSetSemantics { contentDescription = spoken },
        ) {
            val full = PaceBarsHeight.toPx()
            val slot = minOf(size.width / splits.size, (PaceBarMaxWidth + PaceBarMaxGap).toPx())
            val gap = minOf(PaceBarMaxGap.toPx(), slot * 0.25f)
            val corner = CornerRadius(minOf(Radius.Chip.toPx(), (slot - gap) / 2))
            val lastFull = splits.indexOfLast { !it.partial }
            var labelled = Float.NEGATIVE_INFINITY
            for ((i, bar) in bars.withIndex()) {
                val left = slot * i
                val h = if (bar.fraction > 0f) maxOf(full * bar.fraction, PaceBarMinHeight.toPx()) else 0f
                val color = when (bar.tone) {
                    SplitTone.Accent -> accent
                    SplitTone.Faint -> faint
                    SplitTone.Partial -> partial
                }
                val barWidth = slot - gap
                drawRoundRect(color, Offset(if (rtl) size.width - left - barWidth else left, full - h), Size(barWidth, h), corner)
                val n = splits[i].index
                if (splits[i].partial || !(n == 1 || i == lastFull || splits.size <= PaceAxisAll || n % PaceAxisStep == 0)) continue
                val label = measurer.measure("$n", axis)
                val center = left + barWidth / 2
                val x = (center - label.size.width / 2f).coerceIn(0f, size.width - label.size.width)
                if (x < labelled) continue
                labelled = x + label.size.width + PaceBarMaxGap.toPx()
                drawText(label, topLeft = Offset(if (rtl) size.width - x - label.size.width else x, full + Space.Sm.dp.toPx()))
            }
        }
    }
}

/**
 * The run detail's pace section (spec §2.5): the chart ([PaceBySplit]), the core's
 * pacing verdict with its "?", then on request one row per split: index, pace, the
 * delta versus the average full split (the partial split shows its distance), with
 * Fastest / Slowest beside their deltas. Each row is one spoken group.
 */
@Composable
internal fun RunSplitsSection(run: RunResultView, splits: List<RunSplitView>, unit: DistanceUnit) {
    var open by rememberSaveable(run.entry_id, run.observed_at) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        PaceBySplit(splits, unit)
        run.split?.let { SplitVerdictLine(it, run) }
        TextAction(
            if (open) stringResource(Res.string.run_splits_hide) else stringResource(Res.string.run_splits_show_all, splits.size),
            onClick = { open = !open },
            modifier = Modifier.offset(x = -TextActionInset),
        )
        if (open) SplitRows(splits, unit)
    }
}

@Composable
private fun SplitRows(splits: List<RunSplitView>, unit: DistanceUnit) {
    val res = currentResources()
    val bars = remember(splits) { splitBars(splits) }
    val fastestWord = stringResource(Res.string.run_split_fastest)
    val slowestWord = stringResource(Res.string.run_split_slowest)
    val indexLabels = splits.mapIndexed { i, s -> if (s.partial) partialIndexLabel(partialLength(splits, i, unit)) else "${s.index}" }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val indexStyle = Type.Chip.merge(TabularFigures)
    val indexW = maxOf(
        SplitIndexWidth,
        with(density) { (indexLabels.maxOfOrNull { measurer.measure(it, indexStyle, maxLines = 1, softWrap = false).size.width } ?: 0).toDp() },
    )
    Column {
        for ((i, s) in splits.withIndex()) {
            val bar = bars[i]
            val length = if (s.partial) displayFigure(partialLength(splits, i, unit)) else ""
            val spoken = splitSpoken(res, s, bar, if (s.partial) spokenDistance(res, length, unit) else "", unit)
            if (i > 0) HorizontalDivider(color = Hairline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = SplitRowHeight)
                    .clearAndSetSemantics { contentDescription = spoken },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.Card.dp),
            ) {
                Text(indexLabels[i], color = OnBgMuted, style = indexStyle, textAlign = TextAlign.End, maxLines = 1, modifier = Modifier.width(indexW))
                Text(s.pace, color = OnBgBody, style = Type.BodyBold.merge(TabularFigures), maxLines = 1)
                Text(
                    when (bar.tag) {
                        SplitTag.Fastest -> fastestWord
                        SplitTag.Slowest -> slowestWord
                        null -> ""
                    },
                    color = if (bar.tag == SplitTag.Fastest) Accent else OnBgMuted,
                    style = Type.CaptionBold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (s.partial) "$length ${unit.distanceLabel}" else bar.deltaSec?.let(::splitDeltaLabel).orEmpty(),
                    color = if ((bar.deltaSec ?: 0) < 0) OnBgBody else OnBgMuted,
                    style = Type.Caption.merge(TabularFigures),
                    maxLines = 1,
                )
            }
        }
    }
}

private const val PartialBarAlpha = 0.3f

private fun splitPaceSpoken(res: PlatformResources, s: RunSplitView, unit: DistanceUnit): String =
    if (s.seconds_per_unit > 0) {
        res.getString(
            if (unit == DistanceUnit.Mi) Res.string.track_cd_pace_mi else Res.string.track_cd_pace_km,
            spokenDuration(res, s.seconds_per_unit.toLong()),
        )
    } else {
        "${s.pace} ${unit.paceSuffix}"
    }

/** "Split 1, 8 minutes 22 seconds per mile, 1 second faster than average,
 *  fastest"; the partial split speaks its [distance]. */
private fun splitSpoken(res: PlatformResources, s: RunSplitView, bar: SplitBar, distance: String, unit: DistanceUnit): String {
    val pace = splitPaceSpoken(res, s, unit)
    if (s.partial) return res.getString(Res.string.run_split_cd_partial, pace, distance)
    val d = bar.deltaSec
    val delta = when {
        d == null -> ""
        d == 0 -> res.getString(Res.string.run_split_even)
        else -> res.getString(if (d < 0) Res.string.run_split_faster else Res.string.run_split_slower, spokenDuration(res, abs(d).toLong()))
    }
    val row = res.getString(Res.string.run_split_cd, "${s.index}", pace, delta).trimEnd(',', ' ')
    return when (bar.tag) {
        SplitTag.Fastest -> res.getString(Res.string.run_split_cd_fastest, row)
        SplitTag.Slowest -> res.getString(Res.string.run_split_cd_slowest, row)
        null -> row
    }
}

/**
 * The core's pacing verdict under the pace chart: its sentence in `Type.Body` (the verdict
 * label when the core sends none), a SAFETY chip when safety-critical (a hard rule),
 * and one "?" holding the grade, Contested marker and citation.
 */
@Composable
private fun SplitVerdictLine(split: SplitVerdictView, run: RunResultView) {
    val status = LocalStatusColors.current
    val hasWhy = split.grade != null || split.citation.isNotBlank() || split.contested
    var open by rememberSaveable(run.entry_id, run.observed_at) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
                if (split.safety_critical) Tag(stringResource(Res.string.main_chip_safety), TagTone.Danger)
                Text(split.message.ifBlank { split.label }, color = OnBgBody, style = Type.Body)
            }
            if (hasWhy) {
                DisclosureButton(open, subject = stringResource(Res.string.main_splits)) { open = !open }
            }
        }
        if (hasWhy && open) {
            ClaimMarkers(
                grades = listOfNotNull(split.grade),
                contested = split.contested,
                citations = listOfNotNull(split.citation.takeIf { it.isNotBlank() }),
            )
        }
    }
}

/** Floor of a split bar's domain, as a fraction of the slowest split's speed. */
const val SplitBarBaseline = 0.85f
