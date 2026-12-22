package app.milestone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.milestone.resources.Res
import app.milestone.resources.ic_safety_warning_triangle
import app.milestone.resources.ic_ui_check
import app.milestone.resources.run_stat_distance
import app.milestone.resources.track_cd_not_available
import app.milestone.resources.track_cd_pace_status_ease_off
import app.milestone.resources.track_cd_pace_status_on_target
import app.milestone.resources.track_cd_pace_status_speed_up
import app.milestone.resources.track_cd_stats
import app.milestone.resources.track_pace_status_ease_off
import app.milestone.resources.track_pace_status_on_target
import app.milestone.resources.track_pace_status_speed_up
import app.milestone.resources.track_stat_avg_pace
import app.milestone.resources.track_stat_elapsed
import app.milestone.resources.track_stat_elapsed_paused
import app.milestone.resources.track_stat_last_slice
import app.milestone.resources.track_stat_pace_now
import app.milestone.resources.track_stat_plan_done
import app.milestone.resources.track_stat_to_go
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val PAUSED_FIGURE_ALPHA = 0.6f

/**
 * The live readouts of a run. The distance leads in the largest figure, with what is
 * left of [planKm] on a line under it, then the moving time and the current pace. When
 * a guided step's countdown leads above ([distanceLeads] false) all three share a row.
 * Against [paceTarget] a line says what to do about the pace; it keeps its height
 * while there is no pace, so the sheet stands still. Last, the whole-run average and
 * the newest completed N-minute slice.
 *
 * A leaf, so per-fix updates recompose only these figures. Screen readers get ONE
 * node with units spelled out.
 */
@Composable
internal fun TrackerStats(
    unit: DistanceUnit,
    paceBucketN: Int,
    paused: Boolean,
    room: LiveRoom,
    distanceLeads: Boolean,
    paceTarget: RunTargetView?,
    planKm: Double?,
) {
    // Elapsed is the MONOTONIC recording span (immune to an NTP step); distance is the
    // incrementally-accumulated live haversine; average pace is over that span.
    val elapsedSec by RunSession.elapsedSec.collectAsStateWithLifecycle()
    val liveKm by RunSession.distanceKm.collectAsStateWithLifecycle()
    val paceBuckets by RunSession.paceBucketsFlow.collectAsStateWithLifecycle()
    val currentPace by RunSession.currentPaceMinPerKm.collectAsStateWithLifecycle()
    val avgPaceMinPerKm = averagePaceMinPerKm(elapsedSec, liveKm)
    // While paused nothing is moving "now": the window is stale until the next segment.
    val nowPace = if (paused) Double.NaN else currentPace
    val nowText = paceFigure(nowPace, unit)
    val avgText = paceFigure(avgPaceMinPerKm, unit)
    val distanceText = distanceFigure(liveKm, unit)
    val cue = paceTarget?.let { paceCue(nowPace, it.pace_fast_sec_per_km, it.pace_slow_sec_per_km) }
    val cueSpoken = when (cue) {
        PaceCue.SpeedUp -> stringResource(Res.string.track_cd_pace_status_speed_up)
        PaceCue.EaseOff -> stringResource(Res.string.track_cd_pace_status_ease_off)
        PaceCue.OnTarget -> stringResource(Res.string.track_cd_pace_status_on_target)
        null -> null
    }
    val toGoLeft = planKm?.let { it - liveKm }
    // The newest COMPLETED N-minute slice; the in-progress tail is not a finished split.
    val lastSlice = paceBuckets.lastOrNull { it.complete }
    val res = currentResources()
    val spokenFigures = stringResource(
        Res.string.track_cd_stats,
        spokenDuration(res, elapsedSec),
        if (liveKm > 0.0) {
            spokenDistance(res, distanceText, unit)
        } else {
            stringResource(Res.string.track_cd_not_available)
        },
        spokenPace(res, nowPace, unit),
        spokenPace(res, avgPaceMinPerKm, unit),
    )
    val toGoSpoken = toGoLeft?.let { left ->
        if (left > 0.0) stringResource(Res.string.track_stat_to_go, spokenRunDistance(res, left, unit)) else stringResource(Res.string.track_stat_plan_done)
    }
    val spoken = listOfNotNull(spokenFigures, cueSpoken, toGoSpoken).joinToString(" ")
    val averages = listOfNotNull(
        avgPaceMinPerKm.takeIf { it.isFinite() }?.let { stringResource(Res.string.track_stat_avg_pace, avgText, unit.paceSuffix) },
        lastSlice?.let {
            stringResource(Res.string.track_stat_last_slice, paceBucketN, formatPaceMinutes(paceInUnit(it.paceMinPerKm, unit)), unit.paceSuffix)
        },
    )
    val moving = RunStat(
        stringResource(if (paused) Res.string.track_stat_elapsed_paused else Res.string.track_stat_elapsed), formatElapsed(elapsedSec), "", spoken = "",
    )
    val pace = RunStat(stringResource(Res.string.track_stat_pace_now), nowText, unit.paceSuffix, spoken = "", known = nowPace.isFinite())
    val figures = @Composable {
        if (distanceLeads) {
            RunStatColumns(listOf(moving, pace), if (room == LiveRoom.Short) RunStatLook.LiveSmall else RunStatLook.Live)
        } else {
            val distance = RunStat(stringResource(Res.string.run_stat_distance), distanceText, unit.distanceLabel, spoken = "", known = liveKm > 0.0)
            RunStatColumns(listOf(distance, moving, pace), RunStatLook.LiveSmall)
        }
        if (paceTarget != null) PaceStatusLine(cue)
        if (averages.isNotEmpty()) {
            Text(averages.joinToString(" · "), color = OnBgMuted, style = Type.Body.merge(TabularFigures))
        }
    }
    val lead = @Composable {
        FigureText(distanceText, room.lead.merge(TabularFigures), unit = unit.distanceLabel, color = if (liveKm > 0.0) OnBgBody else OnBgFaint)
        if (planKm != null && toGoLeft != null) PlanLeft(liveKm / planKm, toGoLeft, unit)
    }
    val frame = Modifier
        .fillMaxWidth()
        .clearAndSetSemantics { contentDescription = spoken }
        .alpha(if (paused) PAUSED_FIGURE_ALPHA else 1f)
    val spacing = Arrangement.spacedBy(Space.Card.dp)
    if (distanceLeads && room == LiveRoom.Wide) {
        Row(frame, horizontalArrangement = Arrangement.spacedBy(Space.Lg.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = spacing) { lead() }
            Column(Modifier.weight(1f), verticalArrangement = spacing) { figures() }
        }
    } else {
        Column(frame, verticalArrangement = spacing) {
            if (distanceLeads) lead()
            figures()
        }
    }
}

/** The room the live figures have, and the size it gives the figure that leads. */
internal enum class LiveRoom(val lead: TextStyle) {
    /** The map shares the column. */
    BesideMap(Type.FigureLg),
    /** The whole window, without a map. */
    Full(Type.FigureXl),
    /** The whole of a landscape window: the figures stand in two columns. */
    Wide(Type.FigureLg),
    /** The side panel of a phone in landscape. */
    Short(Type.FigureMd),
}

private val PlanLineHeight = 22.dp
private val PlanLineWidth = 6.dp

/** What is left of the planned distance ([leftKm]), under the plan drawn as a line of
 *  which [done] (0 to 1) is run. The ring at its end fills once the distance is reached. */
@Composable
private fun PlanLeft(done: Double, leftKm: Double, unit: DistanceUnit) {
    val ink = rememberTraceInk(BgTop)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        Canvas(Modifier.fillMaxWidth().height(PlanLineHeight)) {
            val r = size.height / 2
            val width = PlanLineWidth.toPx()
            val start = Offset(width / 2, r)
            val end = Offset(size.width - r, r)
            withTransform({ if (rtl) scale(-1f, 1f) }) {
                drawLine(ink.line, start, end, width, StrokeCap.Round)
                if (done > 0.0) drawLine(ink.run, start, start + (end - start) * done.coerceAtMost(1.0).toFloat(), width, StrokeCap.Round)
                if (done < 1.0) drawRing(end, r, PlanRingWidth.toPx(), ink.node, ink.ground)
            }
            if (done >= 1.0) drawDisc(if (rtl) Offset(r, r) else end, r, 0f, ink.run, ink.ground, checked = true)
        }
        if (leftKm > 0.0) {
            FigureText(distanceFigure(leftKm, unit), Type.FigureSm.merge(TabularFigures), unit = stringResource(Res.string.track_stat_to_go, unit.distanceLabel))
        } else {
            Text(stringResource(Res.string.track_stat_plan_done), color = OnBgBody, style = Type.Title)
        }
    }
}

private val PlanRingWidth = 3.dp

/**
 * What to do about the live pace against the followed plan's range: "Speed up" /
 * "Ease off" in the warn text tone behind a warning glyph, "On target" in the body
 * tone behind a check; an empty line without a pace to judge. It names an action,
 * never the current pace, so it can't read as a description that contradicts the
 * figure above it.
 */
@Composable
private fun PaceStatusLine(cue: PaceCue?) {
    if (cue == null) {
        Text("", style = Type.Title)
        return
    }
    val (textRes, iconRes, tone) = when (cue) {
        PaceCue.SpeedUp -> Triple(Res.string.track_pace_status_speed_up, Res.drawable.ic_safety_warning_triangle, WarnText)
        PaceCue.EaseOff -> Triple(Res.string.track_pace_status_ease_off, Res.drawable.ic_safety_warning_triangle, WarnText)
        PaceCue.OnTarget -> Triple(Res.string.track_pace_status_on_target, Res.drawable.ic_ui_check, OnBgBody)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = tone, modifier = Modifier.size(IconSize.Control))
        Text(stringResource(textRes), color = tone, style = Type.Title, modifier = Modifier.weight(1f, fill = false))
    }
}
