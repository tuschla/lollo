package app.milestone

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.ic_safety_shield
import app.milestone.resources.ic_safety_warning_triangle
import app.milestone.resources.main_baseline_paused
import app.milestone.resources.main_blocked_still_works
import app.milestone.resources.main_building_baseline
import app.milestone.resources.main_checkin_for_today
import app.milestone.resources.main_chip_safety
import app.milestone.resources.main_coaching_notes
import app.milestone.resources.main_evidence_grade
import app.milestone.resources.main_overline_readiness
import app.milestone.resources.main_pain_prefix
import app.milestone.resources.main_pill_effort
import app.milestone.resources.main_pill_hrv
import app.milestone.resources.main_pill_resting_hr
import app.milestone.resources.main_pill_strength
import app.milestone.resources.main_pill_wellness
import app.milestone.resources.main_readiness_earlier
import app.milestone.resources.main_remove_report
import app.milestone.resources.main_restart_hrv_baseline
import app.milestone.resources.main_safety_critical_suffix
import app.milestone.resources.main_sparse_week
import app.milestone.resources.main_status_adjusted_today
import app.milestone.resources.main_status_coach_note
import app.milestone.resources.main_status_mark_safety
import app.milestone.resources.main_status_on_hold
import app.milestone.resources.main_status_pain
import app.milestone.resources.main_status_pain_area
import app.milestone.resources.main_status_unwell
import app.milestone.resources.main_today_empty
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// Today's safety, coaching and readiness cards.

/** A hold the banner does not state in full. Safety is a rule, not a probability, so its
 *  "?" has no confidence. */
@Composable
internal fun HoldCard(hold: HoldEvidence) {
    EvidenceCard(
        hold.summary, hold.evidence,
        confidenceInWhy = false, why = hold.why,
        proseSummary = hold.prose,
        glossary = hold.glossary, spokenSubject = hold.subject,
        status = StatusTone.Adjusted,
        statusOverline = stringResource(Res.string.main_status_on_hold),
    )
}

@Composable
internal fun StillWorksNote() {
    Text(stringResource(Res.string.main_blocked_still_works), color = OnBgMuted, style = Type.Body)
}

@Composable
internal fun EmptyHint() {
    Text(stringResource(Res.string.main_today_empty), color = OnBgMuted, style = Type.Body)
}

// Status-card overlines say what the card is about, so color is never the only signal.

@Composable
private fun painOverline(scope: TodayScope): String =
    scope.painArea?.let { stringResource(Res.string.main_status_pain_area, it) } ?: stringResource(Res.string.main_status_pain)

private fun illnessActive(model: ViewModel): Boolean =
    model.hold_resolutions.any { it.signal == ReadinessSignal.Illness } || model.readiness_summary.any { it.signal == ReadinessSignal.Illness }

@Composable
private fun safetyOverline(hold: HoldGroup, scope: TodayScope): String {
    val signal = hold.resolution?.signal
    return when {
        signal == ReadinessSignal.Pain || (signal == null && hold.removeReport) -> painOverline(scope)
        signal == ReadinessSignal.Illness || illnessActive(scope.model) -> stringResource(Res.string.main_status_unwell)
        else -> stringResource(Res.string.main_status_adjusted_today)
    }
}

@Composable
private fun coachOverline(a: AdjustmentView?, scope: TodayScope): String = stringResource(
    when {
        !a?.exercise.isNullOrBlank() -> Res.string.main_status_coach_note
        illnessActive(scope.model) -> Res.string.main_status_unwell
        else -> Res.string.main_status_adjusted_today
    },
)

/** The face line of the rows a card hosts, and the rows behind its "?". */
private class Hosted(val footer: (@Composable () -> Unit)?, val panel: (@Composable () -> Unit)?)

private fun hostedHold(hold: HoldGroup) = Hosted(
    footer = hold.faceText.takeIf { it.isNotBlank() }?.let { t -> { Text(t, color = OnBgMuted, style = Type.Caption) } },
    panel = if (hold.rows.isEmpty()) null else ({ HoldGroupPanel(hold.rows, hold.faceText) }),
)

private fun hostedAdvice(rows: List<AdjustmentView>) = if (rows.isEmpty()) Hosted(null, null) else Hosted(
    footer = { rows.forEach { Text(it.summary, color = OnBgBody, style = Type.Body) } },
    panel = { Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) { rows.forEach { PanelAdjustment(it) } } },
)

/** The day's call: an adjustment or a safety call is an `Adjusted` status card, a graded
 *  takeaway a full [EvidenceCard], and a line that asserts no claim plain text. */
@Composable
internal fun HeadlineCard(card: TodayCard.Headline, scope: TodayScope) {
    val h = card.view
    if (h.grade == null) {
        Text(h.summary, color = OnBgBody, style = Type.Body)
        return
    }
    val adjusts = h.kind == HeadlineKind.Adjustment
    val hold = card.hold
    val hosted = if (hold != null) hostedHold(hold) else hostedAdvice(card.general + listOfNotNull(card.winAdvice))
    EvidenceCard(
        h.summary, h.evidence,
        why = h.why,
        glossary = h.glossary, spokenSubject = h.subject,
        proseSummary = adjusts || h.prose,
        status = if (adjusts || hold != null) StatusTone.Adjusted else null,
        statusOverline = if (hold != null) safetyOverline(hold, scope) else coachOverline(card.adjustment, scope),
        footer = hosted.footer,
        panelExtra = hosted.panel,
        actionLabel = hold?.resolution?.action_label,
        onAction = hold?.resolution?.let { r -> { scope.onResolve(r.signal) } },
        secondaryActionLabel = if (hold?.removeReport == true) stringResource(Res.string.main_remove_report) else null,
        onSecondaryAction = scope.onRemovePain,
        actionPrimary = false,
    )
}

/** The hold's card: its call, one supporting line and its action; the other safety rows
 *  behind its "?". */
@Composable
internal fun SafetyCallCard(card: TodayCard.SafetyCall, scope: TodayScope) {
    val a = card.row
    val hosted = hostedHold(card.hold)
    EvidenceCard(
        a.summary, a.evidence,
        why = a.why,
        glossary = a.glossary, spokenSubject = a.subject,
        proseSummary = a.prose,
        status = StatusTone.Adjusted,
        statusOverline = safetyOverline(card.hold, scope),
        footer = hosted.footer,
        panelExtra = hosted.panel,
        actionLabel = card.hold.resolution?.action_label,
        onAction = card.hold.resolution?.let { r -> { scope.onResolve(r.signal) } },
        secondaryActionLabel = if (card.hold.removeReport) stringResource(Res.string.main_remove_report) else null,
        onSecondaryAction = scope.onRemovePain,
        actionPrimary = false,
    )
}

/** A resolvable hold that does not block training (an eased illness, a pain stop on one
 *  exercise): the core's plain "paused until…" line, its "I've recovered" / "I'm
 *  pain-free now" action (confirmed by [HoldResolveDialog]) and "Remove report". */
@Composable
internal fun HoldResolutionCard(card: TodayCard.Resolution, scope: TodayScope) {
    val r = card.view
    StatusCard(
        tone = StatusTone.Adjusted,
        overline = if (r.signal == ReadinessSignal.Pain) painOverline(scope) else stringResource(Res.string.main_status_unwell),
        glyph = painterResource(Res.drawable.ic_safety_shield),
        markDescription = stringResource(Res.string.main_status_mark_safety),
        footer = {
            StatusCardFooter(
                primaryLabel = r.action_label,
                onPrimary = { scope.onResolve(r.signal) },
                secondaryLabel = if (card.removeReport) stringResource(Res.string.main_remove_report) else null,
                onSecondary = scope.onRemovePain,
            )
        },
    ) {
        if (r.paused_text.isNotBlank()) Text(r.paused_text, color = OnBgBody, style = Type.Body)
    }
}

@Composable
internal fun PainReportCard(card: TodayCard.PainReport, scope: TodayScope) {
    StatusCard(
        tone = StatusTone.Adjusted,
        overline = painOverline(scope),
        footer = {
            StatusCardFooter(
                primaryLabel = null, onPrimary = {},
                secondaryLabel = stringResource(Res.string.main_remove_report), onSecondary = scope.onRemovePain,
            )
        },
    ) {
        card.context?.let { Text(stringResource(Res.string.main_pain_prefix, it), color = OnBgBody, style = Type.Body) }
    }
}

@Composable
internal fun CoachingCard(card: TodayCard.Coaching, scope: TodayScope) {
    val a = card.row
    val hosted = hostedAdvice(card.general)
    EvidenceCard(
        a.summary, a.evidence,
        why = a.why,
        glossary = a.glossary, spokenSubject = a.subject,
        proseSummary = true,
        status = StatusTone.Adjusted,
        statusOverline = coachOverline(a, scope),
        footer = hosted.footer,
        panelExtra = hosted.panel,
    )
}

/** The coaching takeaway on the latest session. */
@Composable
internal fun FeedbackCard(fb: FeedbackView, winAdvice: AdjustmentView?, container: Color = BgElevated) {
    if (fb.grade == null) {
        // It asserts no claim: no evidence, no card.
        Text(fb.message, color = OnBgBody, style = Type.Body)
        return
    }
    val hosted = hostedAdvice(listOfNotNull(winAdvice))
    EvidenceCard(
        fb.message, fb.evidence,
        fb.category_label.ifBlank { null },
        container = container,
        why = fb.why,
        glossary = fb.glossary, spokenSubject = fb.subject,
        proseSummary = fb.prose,
        footer = hosted.footer,
        panelExtra = hosted.panel,
    )
}

@Composable
internal fun EngineNoteCard(m: AdjustmentView) {
    EvidenceCard(m.summary, m.evidence, why = m.why, glossary = m.glossary, spokenSubject = m.subject, proseSummary = m.prose)
}

/** "2 plan notes": the notes above the session as one row; a tap opens them under it. */
@Composable
internal fun NotesFold(notes: TodayCard.Notes, scope: TodayScope, card: @Composable (TodayCard) -> Unit) {
    var open by rememberSaveable(scope.today) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        val n = notes.cards.size
        ChevronRow(
            onClick = { open = !open },
            modifier = Modifier.card(CardStyles.plain()).testTag("coaching-notes"),
            expanded = open,
            contentPadding = PaddingValues(horizontal = Space.Sheet.dp),
        ) {
            Text(pluralStringResource(Res.plurals.main_coaching_notes, n, n), color = OnBgBody, style = Type.BodyBold)
        }
        if (open) notes.cards.forEach { card(it) }
    }
}

/** One adjustment inside a card's "?" panel: its summary, then its evidence,
 *  under ONE badge. A safety-critical one wears the SAFETY chip alone (and no
 *  confidence): its grade is stated in words in "Why this grade", never as a
 *  second badge on the same statement. */
@Composable
internal fun PanelAdjustment(a: AdjustmentView, showSummary: Boolean = true) {
    val gradeInWords = gradeLabel(a.grade)?.let { stringResource(Res.string.main_evidence_grade, it) }.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
        if (a.safety_critical) Tag(stringResource(Res.string.main_chip_safety), TagTone.Danger)
        if (showSummary) {
            Text(a.summary, color = OnBgBody, style = Type.CaptionBold)
        }
        WhyDetail(
            why = if (a.safety_critical) a.why.copy(grade_note = a.why.grade_note.ifBlank { gradeInWords }) else a.why,
            evidence = if (a.safety_critical) a.evidence.copy(grade = null) else a.evidence,
            showConfidence = !a.safety_critical,
        )
    }
}

/** The hold's follow-up safety rows inside its host card's "?" panel: each row's
 *  summary (the face line's own row needs no repeated lead) and evidence. */
@Composable
private fun HoldGroupPanel(rows: List<AdjustmentView>, faceText: String) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        rows.forEach { a -> PanelAdjustment(a, showSummary = a.summary != faceText) }
    }
}

/**
 * Readiness strip (01-today §A.1): one qualitative pill per measured signal and
 * one caption per channel still building its baseline. Passive status only
 * (logging is the Log button's), no composite score (INVARIANT 1); hardware-only
 * signals and a signal a hold card already states are left out. A suspended HRV
 * baseline cannot recover on its own, so its line carries the restart action.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReadinessStrip(scope: TodayScope) {
    val model = scope.model
    val measuredRows = model.stripReadinessRows()
    PlainCard(contentPadding = PaddingValues(Space.Sheet.dp)) {
        SheetTitle(stringResource(Res.string.main_overline_readiness))
        if (measuredRows.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp + Space.Xs.dp),
                verticalArrangement = Arrangement.spacedBy(Space.Sm.dp + Space.Xs.dp),
            ) {
                // The core's judged state only, never the raw reading (a z-score or
                // ln rMSSD is jargon without a key).
                measuredRows.forEach { row ->
                    SignalPill(
                        label = readinessPillLabel(row.signal),
                        // A reading from an earlier check-in never passes as today's; a
                        // stale row's core state ("out of date") already says so.
                        state = if (row.from_today || row.stale) row.state else stringResource(Res.string.main_readiness_earlier, row.state),
                        safetyCritical = row.safety_critical,
                    )
                }
            }
        }
        // No check-in yet today: the pills above are older readings, so invite
        // today's instead of letting them look current.
        if (!model.checked_in_today) {
            TextAction(
                stringResource(Res.string.main_checkin_for_today),
                onClick = { scope.actions.onOpenSheet(LogMode.Checkin) },
                chevron = true,
                modifier = Modifier.offset(x = -TextActionInset),
            )
        }
        model.baseline_status.forEach { b ->
            val label = readinessPillLabel(b.signal)
            val line = when (b.kind) {
                BaselineKind.SparseWeek -> stringResource(Res.string.main_sparse_week, label, b.have, b.need)
                BaselineKind.Suspended -> stringResource(Res.string.main_baseline_paused, label)
                else -> stringResource(Res.string.main_building_baseline, label, b.have, b.need)
            }
            Text(line, color = OnBgMuted, style = Type.Caption)
            if (b.kind == BaselineKind.Suspended && b.signal == ReadinessSignal.HrvLnRmssd) {
                TextAction(
                    stringResource(Res.string.main_restart_hrv_baseline),
                    onClick = { scope.actions.onEvent(Event.RestartHrvBaseline()) },
                    modifier = Modifier.offset(x = -TextActionInset),
                )
            }
        }
    }
}

/** One readiness pill. A safety-critical signal is marked by more than colour: a
 *  warning glyph on the warn fill (the amber tier of the adjustment it drives);
 *  the pill speaks as one node. */
@Composable
private fun SignalPill(label: String, state: String, safetyCritical: Boolean) {
    val desc = "$label: $state" + if (safetyCritical) stringResource(Res.string.main_safety_critical_suffix) else ""
    val onPill = if (safetyCritical) OnStatusFill else OnBgMuted
    Row(
        modifier = Modifier
            .clip(AppShapes.Pill)
            .background(if (safetyCritical) LocalStatusColors.current.warn else BgTop)
            .padding(horizontal = Space.Md.dp + Space.Xs.dp, vertical = Space.Sm.dp)
            .clearAndSetSemantics { contentDescription = desc },
        horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (safetyCritical) {
            Icon(
                painterResource(Res.drawable.ic_safety_warning_triangle),
                contentDescription = null,
                tint = onPill,
                modifier = Modifier.size(12.dp),
            )
        }
        // One text, so a long state wraps under the label inside the pill instead
        // of opening a second column beside it.
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = if (safetyCritical) onPill else OnBgFaint)) { append(label) }
                append(" ")
                withStyle(SpanStyle(color = onPill)) { append(state) }
            },
            style = Type.Caption.merge(TabularFigures),
        )
    }
}

/** Readiness-strip pill name: the short form where one exists ("HRV", not
 *  "HRV (ln rMSSD)"), else the signal's full label. */
@Composable
private fun readinessPillLabel(signal: ReadinessSignal): String = when (signal) {
    ReadinessSignal.HrvLnRmssd -> stringResource(Res.string.main_pill_hrv)
    ReadinessSignal.WellnessZ -> stringResource(Res.string.main_pill_wellness)
    ReadinessSignal.EstimatedOneRm -> stringResource(Res.string.main_pill_strength)
    ReadinessSignal.Rpe -> stringResource(Res.string.main_pill_effort)
    ReadinessSignal.RestingHr -> stringResource(Res.string.main_pill_resting_hr)
    else -> stringResource(signal.labelRes)
}
