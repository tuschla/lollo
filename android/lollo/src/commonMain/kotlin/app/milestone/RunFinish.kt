package app.milestone

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.milestone.resources.Res
import app.milestone.resources.ic_track_play
import app.milestone.resources.ic_ui_close
import app.milestone.resources.track_action_resume
import app.milestone.resources.track_btn_save_run
import app.milestone.resources.track_cd_discard_run
import app.milestone.resources.track_finish_summary
import app.milestone.resources.track_short_run_note
import kotlinx.coroutines.flow.filter
import org.jetbrains.compose.resources.stringResource

/** The route's share of a portrait finish screen, and its limits. */
private const val FinishRouteShare = 0.42f
private val FinishRouteMin = 180.dp
private val FinishRouteMax = 384.dp

/** Widest the figures grow beside the route on a landscape window; at most half of it. */
private val FinishPanelWidth = 480.dp

/**
 * The finish screen after Stop, over a paused recording: the route, drawn in along its
 * length, then the core's figures and splits for the very track Save sends (so History
 * repeats them), effort and run type, above a pinned Save run. No record is named: the
 * core judges those once the run is saved. ✕ discards (only after the confirm,
 * [finishTransition]) and Resume goes on recording; both scroll with the route.
 *
 * [animated]: draw the route in; off during a training hold. [canResume]: the recording
 * is still there. [enabled] gates the actions while a save is in flight. On a landscape
 * window ([WindowLayout.sideControls]) the route fills the start at full height with the
 * figures beside it.
 */
@Composable
internal fun RunFinishScreen(
    unit: DistanceUnit,
    animated: Boolean,
    canResume: Boolean,
    enabled: Boolean,
    sessionRpe: Int?,
    onSessionRpe: (Int?) -> Unit,
    workoutType: WorkoutType?,
    onWorkoutType: (WorkoutType) -> Unit,
    onResume: () -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // A save empties the session before the screen closes: the saved run stays shown.
    val atStop = remember { RunSession.points.value }
    val points by remember { RunSession.points.filter { it.isNotEmpty() } }.collectAsStateWithLifecycle(atStop)
    val figures = remember(points) {
        AppCore.engine.savedFigures(RunSession.trackEventForCore(entryId = 0L, workoutType = null, sessionRpe = null)) ?: TrackFigures()
    }
    val route = remember(points) {
        trackSegments(RunSession.decimatedTrackForCore(), RunSession.decimatedSegmentStarts())
    }
    val routeShown = route.any { it.size >= 2 }

    var drawnOnce by rememberSaveable { mutableStateOf(!animated) }
    val drawn = remember { Animatable(if (drawnOnce) 1f else 0f) }
    val drawSpec = Motion.spec<Float>(Motion.Route)
    LaunchedEffect(Unit) {
        drawn.animateTo(1f, drawSpec)
        drawnOnce = true
    }

    val controls: @Composable (Modifier) -> Unit = { m ->
        Row(m.fillMaxWidth().padding(Space.Card.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            ControlCircle(Res.drawable.ic_ui_close, stringResource(Res.string.track_cd_discard_run), enabled = enabled, onClick = onDiscard)
            if (canResume) {
                ControlPill(stringResource(Res.string.track_action_resume), onClick = onResume, primary = false, enabled = enabled, iconRes = Res.drawable.ic_track_play)
            }
        }
    }
    val summary: @Composable (Modifier) -> Unit = { m ->
        FinishSummary(m, unit, figures, points.firstOrNull()?.observedAt ?: 0L, sessionRpe, onSessionRpe, workoutType, onWorkoutType)
    }
    val save: @Composable (Modifier) -> Unit = { m ->
        PrimaryButton(
            stringResource(Res.string.track_btn_save_run),
            onClick = onSave,
            modifier = m.fillMaxWidth().padding(horizontal = Space.Sheet.dp, vertical = Space.Card.dp),
            enabled = enabled,
            minHeight = LargeControlHeight,
        )
    }
    val routePane: @Composable (Modifier, Dp) -> Unit = { m, covered ->
        var controlsPx by remember { mutableIntStateOf(0) }
        Box(m.testTag("finish-route")) {
            RoutePane(
                route, recordKm = figures.distance_km, drawn = drawn.value,
                topPx = controlsPx, bottomPx = with(LocalDensity.current) { covered.roundToPx() },
                modifier = Modifier.fillMaxSize(),
            )
            controls(Modifier.onSizeChanged { controlsPx = it.height }.statusBarsPadding())
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().background(BgTop).testTag("tracker-finish-review")) {
        if (routeShown && LocalWindowLayout.current.sideControls) {
            val panel = minOf(FinishPanelWidth, maxWidth / 2)
            Row(Modifier.fillMaxSize()) {
                routePane(Modifier.weight(1f).fillMaxHeight().traversalGroup(), 0.dp)
                Column(
                    Modifier
                        .width(panel)
                        .fillMaxHeight()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.End)),
                ) {
                    Box(Modifier.weight(1f).verticalScroll(rememberScrollState())) { summary(Modifier.padding(top = Space.Card.dp)) }
                    save(Modifier)
                }
            }
            return@BoxWithConstraints
        }
        val routeHeight = (maxHeight * FinishRouteShare).coerceIn(FinishRouteMin, FinishRouteMax)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (routeShown) {
                    routePane(Modifier.fillMaxWidth().height(routeHeight), Radius.Sheet)
                    Box(
                        Modifier.overlapAbove(Radius.Sheet).fillMaxWidth().background(BgTop, AppShapes.SheetTop),
                        contentAlignment = Alignment.TopCenter,
                    ) { summary(Modifier.widthIn(max = ContentMaxWidth).padding(top = Space.Sheet.dp)) }
                } else {
                    controls(Modifier.statusBarsPadding().widthIn(max = ContentMaxWidth))
                    summary(Modifier.widthIn(max = ContentMaxWidth))
                }
                Spacer(Modifier.height(Space.Md.dp))
            }
            save(Modifier.navigationBarsPadding().widthIn(max = ContentMaxWidth))
        }
    }
}

/** Moves the element up by [overlap], over the one before it, and gives that height back. */
private fun Modifier.overlapAbove(overlap: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val up = overlap.roundToPx()
    layout(placeable.width, (placeable.height - up).coerceAtLeast(0)) { placeable.place(0, -up) }
}

@Composable
private fun FinishSummary(
    modifier: Modifier,
    unit: DistanceUnit,
    figures: TrackFigures,
    startedAt: Long,
    sessionRpe: Int?,
    onSessionRpe: (Int?) -> Unit,
    workoutType: WorkoutType?,
    onWorkoutType: (WorkoutType) -> Unit,
) {
    val km = figures.distance_km
    val movingSec = (figures.duration_min * 60.0).roundOrZero()
    val splits = if (unit == DistanceUnit.Mi) figures.splits_mi else figures.splits_km
    val spoken = finishSummarySpoken(currentResources(), km, movingSec, unit)
    Column(
        modifier.fillMaxWidth().padding(horizontal = Space.Sheet.dp),
        verticalArrangement = Arrangement.spacedBy(Space.Screen.dp),
    ) {
        RunHeader(runTitle(workoutType, startedAt), runStartCaption(startedAt), records = emptyList())
        RunHeadline(km, movingSec, bpm = null, routed = true, unit, Modifier.clearAndSetSemantics { contentDescription = spoken })
        // A run under the keep threshold says so here, inline: Save keeps it, ✕ drops
        // it, and the effort/type picks are never lost to a dialog.
        if (isShortRun(km, movingSec)) {
            InlineNotice(
                stringResource(Res.string.track_short_run_note, runDistLabel(km, unit), shortRunThresholdLabel(unit), shortRunMinutesLabel()),
            )
        }
        if (splits.size >= MinChartSplits) PaceBySplit(splits, unit)
        // Whole-session effort (CR-10, LOAD-SRPE-001): skippable; tap the picked
        // segment again to clear it. Drives the session-effort load series.
        EffortScale(selected = sessionRpe, onSelect = onSessionRpe)
        // Run type: the user's label, preselected from the plan being followed.
        RunTypeChips(workoutType, onSelect = onWorkoutType)
    }
}

/** A run's [title] and [caption] (its start), with the [records] it holds at the end of
 *  the line, or under them where the two don't fit. */
@Composable
internal fun RunHeader(title: String, caption: String, records: List<String>) {
    val head = @Composable {
        Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
            SheetTitle(title)
            if (caption.isNotBlank()) Text(caption, color = OnBgMuted, style = Type.Body.merge(TabularFigures))
        }
    }
    if (records.isEmpty()) {
        head()
        return
    }
    val gap = with(LocalDensity.current) { Space.Card.dp.roundToPx() }
    BesideOrStacked(
        lead = head,
        trail = {
            Column(horizontalAlignment = Alignment.End) {
                records.forEach { Text(it, color = Accent, style = Type.BodyBold) }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { lead, trailWidth, width -> lead.maxIntrinsicWidth(Constraints.Infinity) + gap + trailWidth <= width }
}

/** The finish screen's figures read aloud with units spelled out, e.g. "0.60
 *  kilometers · 3 minutes 20 seconds moving · 5 minutes 33 seconds per kilometer
 *  average". */
internal fun finishSummarySpoken(res: PlatformResources, km: Double, elapsedSec: Long, unit: DistanceUnit): String =
    res.getString(
        Res.string.track_finish_summary,
        spokenRunDistance(res, km, unit),
        spokenDuration(res, elapsedSec),
        spokenPace(res, averagePaceMinPerKm(elapsedSec, km), unit),
    )
