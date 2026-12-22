package app.milestone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.finish_before
import app.milestone.resources.finish_gain
import app.milestone.resources.finish_new_best
import app.milestone.resources.finish_prior_on
import app.milestone.resources.log_value_min
import app.milestone.resources.main_done_run_of
import app.milestone.resources.main_minutes_fmt
import app.milestone.resources.main_session_done_met_cd
import app.milestone.resources.main_session_done_resume
import app.milestone.resources.main_session_done_review
import app.milestone.resources.main_session_done_title
import app.milestone.resources.today_done_title
import app.milestone.resources.today_join
import app.milestone.resources.today_sets
import app.milestone.resources.ui_label_value
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Today's finished session: its name, what it came to, and its line, all filled. */
@Composable
internal fun DoneHead(card: TodayCard.DoneHead, scope: TodayScope) {
    val done = card.done
    val name = done.title.ifBlank { stringResource(Res.string.main_session_done_title) }
    val unit = rememberDistanceUnit()
    val run = done.items.firstOrNull { it.run_km != null || it.run_min != null }
    DayHead(
        title = stringResource(Res.string.today_done_title, name),
        facts = if (done.sets_planned > 0) {
            listOfNotNull(
                pluralStringResource(Res.plurals.today_sets, done.sets_done, done.sets_done),
                done.lifted?.let { "${it.text}\u00A0${it.unit}" },
                done.minutes?.let { stringResource(Res.string.main_minutes_fmt, it) },
            ).joinToString(" \u00b7 ")
        } else {
            run?.let { sessionDoneRunLine(it, unit) }
        },
        tag = "done-today",
    ) {
        val lifts = remember(done) { doneExercises(done) }
        if (lifts.isNotEmpty()) SessionTrace(lifts, Modifier.padding(top = Space.Sm.dp), current = -1)
        card.session?.let { SessionMoveNotes(it) }
    }
}

/** The finished session's exercises as [FinishTrace] and [SessionTrace] draw them. */
internal fun doneExercises(done: SessionDoneView): List<TraceExercise> =
    done.items.filter { it.sets_planned > 0 }.map { TraceExercise(it.exercise, it.sets_planned, it.sets_done) }

/**
 * Under it: a row per exercise with the plan rows' own marks and words ([SettledMark],
 * [settledLabel]; a run in the user's unit), the new bests, the coaching takeaway when the
 * core has one, "Review session", and "Resume session" when finishing ended exercises.
 */
@Composable
internal fun DoneItemsCard(card: TodayCard.DoneItems, scope: TodayScope) {
    val done = card.done
    val unit = rememberDistanceUnit()
    val actions = scope.actions
    Box(Modifier.testTag("session-done")) {
        PlainCard(contentPadding = PaddingValues(Space.Sheet.dp)) {
            // The label stands once over them all.
            done.bests.forEachIndexed { i, best -> BestRow(best, labelled = i == 0) }
            Column {
                done.items.forEachIndexed { i, row ->
                    if (i > 0 || done.bests.isNotEmpty()) HorizontalDivider(color = Hairline)
                    DoneItemRow(row, unit, scope.painArea)
                }
            }
            card.feedback?.let { FeedbackCard(it, winAdvice = null, container = BgTop) }
            Column(Modifier.offset(x = -TextActionInset)) {
                TextAction(stringResource(Res.string.main_session_done_review), onClick = { actions.onOpenSheet(LogMode.Review) }, chevron = true)
                // Finishing ends every open exercise; resuming reopens them all and
                // returns to the first one's set loop.
                card.ended.firstOrNull()?.let { first ->
                    TextAction(stringResource(Res.string.main_session_done_resume), onClick = {
                        card.ended.forEach { reopenExercise(it, scope.today, actions.onEvent) }
                        actions.onLogPlanItem(first)
                    })
                }
            }
        }
    }
}

@Composable
private fun DoneItemRow(row: SessionDoneItemView, unit: DistanceUnit, painArea: String?) {
    val summary = sessionDoneRunLine(row, unit) ?: row.summary
    val line = settledLabel(row.status, summary, painArea)
    val desc = if (row.status == ItemStatus.Done) {
        stringResource(Res.string.main_session_done_met_cd, row.exercise, summary)
    } else {
        stringResource(Res.string.ui_label_value, row.exercise, line)
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = Space.Md.dp).clearAndSetSemantics { contentDescription = desc },
        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
    ) {
        SettledMark(row.status.isSkipped)
        Column(modifier = Modifier.weight(1f)) {
            Text(row.exercise, color = OnBgBody, style = Type.BodyBold)
            if (line.isNotBlank()) Text(line, color = OnBgMuted, style = Type.Caption.merge(TabularFigures))
        }
    }
}

/** A new best as a row: what it is, its figure at the end, the old one with its date
 *  under it. */
@Composable
internal fun BestRow(best: SessionBestView, labelled: Boolean = true) {
    val gap = with(LocalDensity.current) { Space.Md.dp.roundToPx() }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
        if (labelled) Text(stringResource(Res.string.finish_new_best), color = Accent, style = Type.CaptionBold)
        BesideOrStacked(
            lead = { Text(stringResource(Res.string.today_join, best.exercise, best.measure), color = OnBgBody, style = Type.BodyBold) },
            trail = { Text(figureText(best.value), color = OnBgBody, style = Type.CardTitle.merge(TabularFigures)) },
            modifier = Modifier.fillMaxWidth(),
        ) { lead, trailWidth, width -> lead.maxIntrinsicWidth(Constraints.Infinity) + gap + trailWidth <= width }
        Text(bestGain(best), color = OnBgMuted, style = Type.Caption)
    }
}

/** "137.1 kg", or a variant's name. */
internal fun figureText(f: FigureView): String = if (f.unit.isEmpty()) f.text else "${f.text}\u00A0${f.unit}"

/** "2.9 kg over 137.1 kg on Oct 2"; for a variant "Before: Knee push-up on Oct 2". The
 *  date is left out when the old one has none. */
@Composable
internal fun bestGain(best: SessionBestView): String {
    val prior = figureText(best.prior)
    val old = if (best.prior_observed_at > 0L) {
        val day = remember(best.prior_observed_at) { localizedDayFormatter("MMMd").formatEpochDay(localEpochDay(best.prior_observed_at)) }
        stringResource(Res.string.finish_prior_on, prior, day)
    } else {
        prior
    }
    return if (best.difference.isEmpty()) stringResource(Res.string.finish_before, old) else stringResource(Res.string.finish_gain, best.difference, old)
}

/** A Session Done run row in the user's unit, from the core's numbers: "5.9 mi ·
 *  60 min", "5 of 5.9 mi · 60 min" when the distance (at display precision) is
 *  under the planned one, "34 of 45 min" for a run planned by time. Null for a
 *  lift row (no run figures); the caller then shows the core's summary. */
@Composable
private fun sessionDoneRunLine(row: SessionDoneItemView, unit: DistanceUnit): String? {
    if (row.run_km == null && row.run_min == null) return null
    val tenth = { km: Double -> (metersToDisplay(km * 1000.0, unit) * 10.0).roundOrZero() / 10.0 }
    val dist = row.run_km?.let(tenth)
    val plannedDist = row.run_planned_km?.let(tenth)
    val min = row.run_min?.let { it.roundOrZero().toInt() }
    val plannedMin = row.run_planned_min?.let { it.roundOrZero().toInt() }
    val distText = dist?.let { d ->
        val shown = "${trimDecimal(d)}\u00A0${unit.distanceLabel}"
        if (plannedDist != null && d < plannedDist) {
            stringResource(Res.string.main_done_run_of, trimDecimal(d), "${trimDecimal(plannedDist)}\u00A0${unit.distanceLabel}")
        } else {
            shown
        }
    }
    val minText = min?.let { m ->
        if (plannedMin != null && plannedDist == null && m < plannedMin) {
            stringResource(Res.string.main_done_run_of, "$m", stringResource(Res.string.log_value_min, plannedMin))
        } else {
            stringResource(Res.string.log_value_min, m)
        }
    }
    return listOfNotNull(distText, minText).joinToString(" \u00b7 ").ifBlank { null }
}
