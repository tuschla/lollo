package app.milestone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.history_findings_subject
import app.milestone.resources.main_chip_baseline
import app.milestone.resources.main_chip_safety
import app.milestone.resources.main_chip_spike
import org.jetbrains.compose.resources.stringResource


/** The distance unit of the published model ([distanceUnit]), collected reactively. */
@Composable
internal fun rememberDistanceUnit(): DistanceUnit = EventDispatcher.model.collectAsState().value.distanceUnit()

/**
 * Run entry card (03-history §4): title (the user's run-type tag, else the weekday)
 * + date badge; distance · pace · duration line; "Effort 7/10" once rated; the HR
 * zone row with a three-segment zone legend ONLY when HR was measured; then only the
 * findings that ask for a change or are SAFETY (with their one "?") and the run's
 * top record. No type icon: the Runs list holds nothing but runs. [selected]: see
 * [PlainCard] (History's list beside the detail pane).
 */
@Composable
internal fun RunCard(r: RunResultView, nowMillis: Long, selected: Boolean = false, onClick: () -> Unit) {
    val unit = rememberDistanceUnit()
    PlainCard(onClick = onClick, selected = selected) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.Md.dp + Space.Xs.dp),
        ) {
            Text(
                runTitle(r),
                style = Type.CardTitle,
                color = OnBgBody,
                modifier = Modifier.weight(1f),
            )
            DateBadge(runDateChip(r, nowMillis))
        }
        // A GPS run with no usable fixes has no measurable zone/pace/distance:
        // show the core's plain-language reason instead of an empty structure.
        if (r.distance_km <= 0.0) {
            if (r.summary.isNotBlank()) Text(r.summary, color = OnBgBody, style = Type.Body)
            if (r.citation.isNotBlank()) Text(citationLabel(r.citation), color = OnBgFaint, style = Type.Caption)
            return@PlainCard
        }
        Text(
            runFaceLine(r, unit),
            color = OnBgBody,
            style = Type.Body.merge(TabularFigures),
        )
        RunEffortLine(r)
        // No "?" here: the card's one disclosure is its findings "?" (the detail
        // sheet explains HR zones).
        RunHrRow(r, detail = false)
        RunFindings(r, face = true)
        // The run's single most significant record ("Fastest 10K"): the core orders
        // the labels by distance.
        r.best_effort_labels.lastOrNull()?.let { RecordChip(it) }
    }
}

/**
 * The run's HR readout: the core's label ("HR 82% · Z2", never invented) and the
 * [HrZoneBar]. [detail]: on the run detail, which adds the HR-zones "?" and names the
 * zone alone when the average bpm stands among its figures. Nothing when no HR was
 * measured, never a dead "HR -" row.
 */
@Composable
internal fun RunHrRow(r: RunResultView, detail: Boolean) {
    if (r.hr_label.isBlank()) return
    val bpmShown = detail && r.avg_hr_bpm != null
    if (bpmShown && r.zone == null) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
    ) {
        Text(
            if (bpmShown) r.zone?.wire.orEmpty() else r.hr_label,
            color = if (r.zone != null) OnBgMuted else OnBgFaint,
            style = Type.Caption.merge(TabularFigures),
        )
        HrZoneBar(r.zone, Modifier.weight(1f))
        if (detail) GlossaryInfo("hrzones")
    }
}

/** The three HR zones as one bar, the run's [zone] at full strength (History card and run detail). */
@Composable
internal fun HrZoneBar(zone: ThreeZone?, modifier: Modifier = Modifier) {
    val status = LocalStatusColors.current
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
        listOf(ThreeZone.Z1 to status.hrZone1, ThreeZone.Z2 to status.hrZone2, ThreeZone.Z3 to status.hrZone3).forEach { (z, c) ->
            Box(
                Modifier
                    .weight(1f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (z == zone) c else c.copy(alpha = 0.25f)),
            )
        }
    }
}

/**
 * The run's derived findings (core-judged): SPIKE/BASELINE, the split verdict +
 * SAFETY, INTERVAL·VI, with the core's verbatim notes, and ONE "?" holding the
 * grade badges, CONTESTED marker and citations of exactly the findings shown. On
 * the card [face] only findings that ask for a change or are safety-critical
 * render (a real distance spike, a fading split, a SAFETY split); neutral or
 * praising notes (an even split, a first-run baseline, the interval descriptor)
 * live in the detail sheet, which shows every finding, so the detail never shows
 * less than the face. SAFETY chip visibility is a hard rule on both. [showSplit]
 * false leaves the split verdict to the detail sheet's pace section
 * ([RunSplitsSection]). The user's own run-type tag is the run's TITLE
 * ([runTitle]), not a chip. Renders nothing when no finding applies.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun RunFindings(r: RunResultView, face: Boolean, showSplit: Boolean = true) {
    val status = LocalStatusColors.current
    val split = r.split
    val interval = r.interval
    // A first-ever run has no prior distance to gauge a spike against; that's
    // baseline-building, not a danger. Frame it neutrally; a REAL >10% jump keeps
    // the red SPIKE alarm. spike_has_baseline is the core's structured provenance.
    val isBaseline = r.spike_flag && !r.spike_has_baseline
    val showSpike = r.spike_flag && (r.spike_has_baseline || !face)
    val splitSafety = split?.safety_critical == true
    val shownSplit = split?.takeIf { showSplit && (!face || splitSafety || it.verdict == SplitVerdict.Fade) }
    // Only the interval-LIKE case is a finding; a steady run is the default
    // expectation, so labelling it adds noise.
    val shownInterval = interval?.takeIf { !face && it.kind == PaceVariability.Interval }
    if (!showSpike && shownSplit == null && shownInterval == null) return
    // The split verdict reads once: when the core sends its sentence, the sentence
    // alone carries it (no label chip echoing it above). SAFETY stays regardless.
    val splitChip = shownSplit != null && shownSplit.message.isBlank()
    val grades = listOfNotNull(shownSplit?.grade, shownInterval?.grade)
    val citations = listOfNotNull(
        r.citation.takeIf { showSpike && it.isNotBlank() },
        shownSplit?.citation?.takeIf { it.isNotBlank() },
        shownInterval?.citation?.takeIf { it.isNotBlank() },
    ).distinct()
    val contested = shownSplit?.contested == true || shownInterval?.contested == true
    val hasWhy = grades.isNotEmpty() || citations.isNotEmpty() || contested
    var whyOpen by rememberSaveable(r.entry_id, r.observed_at, face) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
                if (showSpike || splitChip || (shownSplit != null && splitSafety) || shownInterval != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
                        if (showSpike) {
                            if (isBaseline) {
                                Chip(stringResource(Res.string.main_chip_baseline), status.hrZone2)
                            } else {
                                Chip(stringResource(Res.string.main_chip_spike), status.danger)
                                // The card face keeps ONE "?" (the findings disclosure).
                                if (!face) GlossaryInfo("spike")
                            }
                        }
                        if (shownSplit != null) {
                            // An even or negative split has no valence: the neutral slate; only a fade gets the warn.
                            if (splitChip) Chip(shownSplit.label, if (shownSplit.verdict == SplitVerdict.Fade) status.warn else status.evidenceUnknown)
                            if (splitSafety) Chip(stringResource(Res.string.main_chip_safety), status.danger)
                        }
                        if (shownInterval != null) {
                            // hrZone2 (a non-danger zone colour, white-text-safe like the
                            // BASELINE chip), NOT the danger-red hrZone3: INTERVAL is a
                            // descriptive measurement, not a safety alarm.
                            Chip(shownInterval.label, status.hrZone2)
                            GlossaryInfo("vi")
                        }
                    }
                }
                // The core's notes, verbatim: the spike reason (including the first-run
                // "no prior run" line), the pacing sentence, the interval explanation.
                if (showSpike && r.spike_note.isNotBlank()) {
                    Text(r.spike_note, color = OnBgMuted, style = Type.Caption)
                }
                if (shownSplit != null && shownSplit.message.isNotBlank()) {
                    Text(shownSplit.message, color = OnBgMuted, style = Type.Caption)
                }
                if (shownInterval != null && shownInterval.message.isNotBlank()) {
                    Text(shownInterval.message, color = OnBgMuted, style = Type.Caption)
                }
            }
            if (hasWhy) {
                DisclosureButton(whyOpen, subject = stringResource(Res.string.history_findings_subject)) { whyOpen = !whyOpen }
            }
        }
        if (hasWhy && whyOpen) ClaimMarkers(grades, contested, citations)
    }
}
