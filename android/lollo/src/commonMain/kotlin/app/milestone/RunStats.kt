package app.milestone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.milestone.resources.Res
import app.milestone.resources.run_figure_average
import app.milestone.resources.run_figure_bpm_cd
import app.milestone.resources.run_figure_moving
import app.milestone.resources.run_figure_time
import app.milestone.resources.run_stat_avg_pace
import app.milestone.resources.run_stat_cd
import app.milestone.resources.run_stat_distance
import app.milestone.resources.run_stat_time
import app.milestone.resources.track_log_hr_bpm
import org.jetbrains.compose.resources.stringResource

/** One stat column: its [label], tabular [value], its [unit] (may be
 *  blank) and the merged [spoken] form ("Distance, 3.18 miles"); a value not [known] yet
 *  is a faint placeholder. */
internal data class RunStat(val label: String, val value: String, val unit: String, val spoken: String, val known: Boolean = true)

/** Distance, moving time and average pace of [run] in [unit], each only when measured. */
@Composable
internal fun runStats(run: RunResultView, unit: DistanceUnit): List<RunStat> {
    val stats = ArrayList<RunStat>(3)
    val res = currentResources()
    if (run.distance_km > 0.0) {
        val dist = distanceFigure(run.distance_km, unit)
        val label = stringResource(Res.string.run_stat_distance)
        val spoken = spokenDistance(res, dist, unit)
        stats += RunStat(label, dist, unit.distanceLabel, stringResource(Res.string.run_stat_cd, label, spoken))
    }
    if (run.duration_min > 0.0) {
        val time = formatElapsed((run.duration_min * 60.0).roundOrZero())
        val label = stringResource(Res.string.run_stat_time)
        stats += RunStat(label, time, "", stringResource(Res.string.run_stat_cd, label, time))
    }
    if (run.distance_km > 0.0 && run.duration_min > 0.0) {
        val paceMinPerKm = run.duration_min / run.distance_km
        val pace = formatPaceMinutes(paceInUnit(paceMinPerKm, unit))
        val label = stringResource(Res.string.run_stat_avg_pace)
        val spoken = spokenPace(res, paceMinPerKm, unit)
        stats += RunStat(label, pace, unit.paceSuffix, stringResource(Res.string.run_stat_cd, label, spoken))
    }
    return stats
}

/**
 * What a run comes to: its distance as the largest figure, then moving time, average
 * pace and, when measured, average heart rate. The finish screen before the save and
 * the run detail after it show the same block. A run without a route has no moving
 * time, so [routed] false calls it the run's time.
 */
@Composable
internal fun RunHeadline(km: Double, sec: Long, bpm: Double?, routed: Boolean, unit: DistanceUnit, modifier: Modifier = Modifier) {
    val res = currentResources()
    val average = stringResource(Res.string.run_figure_average)
    val rest = buildList {
        if (sec > 0L) {
            val label = stringResource(if (routed) Res.string.run_figure_moving else Res.string.run_figure_time)
            add(RunStat(label, formatElapsed(sec), "", stringResource(Res.string.run_stat_cd, label, spokenDuration(res, sec))))
        }
        val pace = averagePaceMinPerKm(sec, km)
        if (pace.isFinite()) {
            add(RunStat(average, paceFigure(pace, unit), unit.paceSuffix, stringResource(Res.string.run_stat_cd, average, spokenPace(res, pace, unit))))
        }
        if (bpm != null && bpm > 0.0) {
            val figure = "${bpm.roundOrZero()}"
            add(RunStat(average, figure, stringResource(Res.string.track_log_hr_bpm), stringResource(Res.string.run_figure_bpm_cd, figure)))
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.Screen.dp)) {
        FigureText(distanceFigure(km, unit), if (LocalWindowLayout.current.shortHeight) Type.FigureMd else Type.FigureLg, unit = unit.distanceLabel)
        if (rest.isNotEmpty()) RunStatColumns(rest, RunStatLook.Summary)
    }
}

/** Smallest a stat value auto-sizes to before its columns stack (spec §2.2). */
private const val StatValueMinSp = 24f

private const val StatValueStepSp = 1f

/** How [RunStatColumns] sets its figures. */
internal enum class RunStatLook(val value: TextStyle, val unit: TextStyle, val labelAbove: Boolean) {
    /** A finished run's figures over their labels. */
    Summary(Type.FigureSm, Type.Body, labelAbove = false),
    /** The full-screen map's stat sheet, read as one. */
    Map(Type.Title, Type.Caption, labelAbove = true),
    /** The live tracker's figures. */
    Live(Type.FigureMd, Type.Body, labelAbove = true),
    /** The live tracker's figures where a step's countdown or a short window leaves less room. */
    LiveSmall(Type.FigureSm, Type.Body, labelAbove = true),
}

/**
 * A run's figures in equal columns, all at one size: [look]'s, stepped down as far as
 * [StatValueMinSp] when one of them is too wide for its column. When that (or a label
 * word) still can't fit (a large font on a narrow phone), the stats stack: each takes
 * the full width, one under the other, so a number is never cut and a label never
 * splits. The size is picked here, by measuring, so the value is laid out at the size
 * it shows.
 */
@Composable
internal fun RunStatColumns(stats: List<RunStat>, look: RunStatLook) {
    val base = look.value.merge(TabularFigures)
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .then(if (look == RunStatLook.Map) Modifier.semantics(mergeDescendants = true) {} else Modifier),
    ) {
        val density = LocalDensity.current
        val gapPx = with(density) { Space.Md.dp.roundToPx() }
        val unitGapPx = with(density) { Space.Xs.dp.roundToPx() }
        val width = constraints.maxWidth
        val n = stats.size.coerceAtLeast(1)
        val columnPx = ((width - gapPx * (n - 1)) / n).coerceAtLeast(0)
        fun lineWidth(text: String, style: TextStyle) =
            measurer.measure(text, style, maxLines = 1, softWrap = false).size.width
        val largest = cappedFigureSp(base, density)
        val sizes = generateSequence(largest) { it - StatValueStepSp }.takeWhile { it >= minOf(StatValueMinSp, largest) }
        fun fittingStyle(roomPx: Int): TextStyle? = sizes.map { base.copy(fontSize = it.sp) }.firstOrNull { style ->
            stats.all { lineWidth(it.value, style) + (if (it.unit.isEmpty()) 0 else unitGapPx + lineWidth(it.unit, look.unit)) <= roomPx }
        }
        val labelStyle = if (look.labelAbove) Type.CaptionBold else Type.Body
        val labelsFit = stats.all { s -> s.label.split(' ').all { lineWidth(it, labelStyle) <= columnPx } }
        val columnStyle = if (labelsFit) fittingStyle(columnPx) else null
        if (columnStyle != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
                stats.forEach { RunStatColumn(it, look, columnStyle, Modifier.weight(1f)) }
            }
        } else {
            val style = fittingStyle(width) ?: base.copy(fontSize = minOf(StatValueMinSp, largest).sp)
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
                stats.forEach { RunStatColumn(it, look, style, Modifier.fillMaxWidth()) }
            }
        }
    }
}

@Composable
private fun RunStatColumn(stat: RunStat, look: RunStatLook, valueStyle: TextStyle, modifier: Modifier) {
    Column(
        modifier.clearAndSetSemantics { contentDescription = stat.spoken },
        verticalArrangement = Arrangement.spacedBy(if (look.labelAbove) Space.Sm.dp else Space.Xs.dp),
    ) {
        if (look.labelAbove) TileOverline(stat.label, color = OnBgMuted)
        // The unit follows its figure in every layout direction.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row {
                BasicText(
                    stat.value,
                    style = valueStyle.copy(color = if (stat.known) OnBgBody else OnBgFaint),
                    modifier = Modifier.alignByBaseline().weight(1f, fill = false),
                )
                if (stat.unit.isNotEmpty()) {
                    Spacer(Modifier.width(Space.Xs.dp))
                    Text(stat.unit, color = OnBgMuted, style = look.unit, maxLines = 1, modifier = Modifier.alignByBaseline())
                }
            }
        }
        if (!look.labelAbove) Text(stat.label, color = OnBgMuted, style = Type.Body)
    }
}
