package app.milestone

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.history_delete_session
import app.milestone.resources.history_delete_session_message
import app.milestone.resources.history_delete_session_title
import app.milestone.resources.history_e1rm_change
import app.milestone.resources.history_e1rm_change_pill
import app.milestone.resources.history_e1rm_flat
import app.milestone.resources.history_e1rm_flat_pill
import app.milestone.resources.history_exercise_count
import app.milestone.resources.history_exercise_open
import app.milestone.resources.history_load
import app.milestone.resources.history_new_best
import app.milestone.resources.history_new_best_cd
import app.milestone.resources.history_session_deleted
import app.milestone.resources.history_session_e1rm
import app.milestone.resources.history_session_undated
import app.milestone.resources.history_session_volume
import app.milestone.resources.history_set_count
import app.milestone.resources.history_set_n
import app.milestone.resources.history_set_row_cd
import app.milestone.resources.history_sets_hold
import app.milestone.resources.history_sets_hold_loaded
import app.milestone.resources.history_sets_reps
import app.milestone.resources.history_sets_reps_load
import app.milestone.resources.history_sets_separator
import app.milestone.resources.ic_ui_delete
import app.milestone.resources.log_undo
import app.milestone.resources.main_delete
import app.milestone.resources.main_edit
import app.milestone.resources.main_lift_session_audit
import app.milestone.resources.main_set
import kotlin.math.abs
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * One lifting session in History: every set logged on one local calendar day, a set
 * after midnight with the evening it belongs to. [epochDay] is null for legacy undated
 * sets (observed_at 0), which share one trailing group. [sets] are in logged order
 * (observed_at, stable for ties); [keyOf] has the match key of each of their names
 * ([nameKeys], the core's `names::exercise_key`, the key of its bests and records).
 */
@Immutable
internal class LiftSession(val epochDay: Long?, val sets: List<LiftResultView>, keyOf: Map<String, String>) {
    /** Stable, saveable selection + list key. */
    val key: String = epochDay?.toString() ?: "undated"

    /** Exercises in first-logged order, grouped by match key and named by their
     *  first-logged spelling, each with its own sets in logged order. */
    val exercises: List<Pair<String, List<LiftResultView>>>

    /** The match key of each of [exercises], in order. */
    val exerciseKeys: List<String>

    init {
        val groups = sets.groupBy { keyOf.getValue(it.exercise) }
        exerciseKeys = groups.keys.toList()
        exercises = groups.values.map { it.first().exercise to it }
    }

    /** Stamp of the session's first set (0 when undated): dates the row and its month header. */
    val firstObservedAt: Long get() = sets.firstOrNull()?.observed_at ?: 0L
}

/**
 * Group the set stream into per-local-day sessions, newest day first; undated
 * sets form one trailing group. A set goes to the local day its session of [sessions]
 * (the core's, oldest first) started on, so one across midnight stays whole. The day
 * itself is read in the device [zone], so a DST shift never splits it.
 */
internal fun groupLiftSessions(lifts: List<LiftResultView>, zone: TimeZone, sessions: List<LiftSessionView> = emptyList()): List<LiftSession> {
    val byDay = HashMap<Long, MutableList<LiftResultView>>()
    val undated = ArrayList<LiftResultView>()
    for (l in lifts) {
        if (l.observed_at <= 0L) {
            undated += l
        } else {
            val i = sessions.binarySearch { if (it.last_at < l.observed_at) -1 else if (it.first_at > l.observed_at) 1 else 0 }
            val startedAt = if (i >= 0) sessions[i].first_at else l.observed_at
            byDay.getOrPut(localEpochDay(startedAt, zone)) { ArrayList() } += l
        }
    }
    val names = lifts.mapTo(LinkedHashSet()) { it.exercise }.toList()
    val keyOf = names.zip(nameKeys(names)).toMap()
    val dated = byDay.entries
        .sortedByDescending { it.key }
        .map { (day, sets) -> LiftSession(day, sets.sortedBy { it.observed_at }, keyOf) }
    return if (undated.isEmpty()) dated else dated + LiftSession(null, undated, keyOf)
}

/**
 * Per exercise key ([LiftSession.exerciseKeys]), its best e1RM of each dated
 * session in ascending day order: the factual series behind the session sheet's
 * e1RM change line (one point per session, so warm-up sets don't count as a
 * change within a day). Holds and sets without an estimate (e1RM 0) contribute
 * nothing.
 */
internal fun bestE1rmByExerciseDay(sessions: List<LiftSession>): Map<String, List<Pair<Long, Double>>> {
    val out = HashMap<String, MutableList<Pair<Long, Double>>>()
    for (s in sessions.asReversed()) {
        val day = s.epochDay ?: continue
        s.exercises.forEachIndexed { i, (_, sets) ->
            val best = bestE1rmKg(sets) ?: return@forEachIndexed
            out.getOrPut(s.exerciseKeys[i]) { ArrayList() } += day to best
        }
    }
    return out
}

/** The best e1RM among [sets] (kg), or null when none carries an estimate (holds, 0 reps). */
internal fun bestE1rmKg(sets: List<LiftResultView>): Double? =
    sets.filter { it.hold_sec == null && it.e1rm_kg > 0.0 }.maxOfOrNull { it.e1rm_kg }

/**
 * One exercise's sets as a compact line, consecutive identical sets folded:
 * "3 × 5 @ 120 kg, 1 × 3 @ 125 kg"; a bodyweight set drops the load ("3 × 10");
 * a timed hold reads "2 × 30 s hold" (+ " · +10 kg" when loaded). Never prints an
 * RPE: effort lives on the per-set rows of the session sheet.
 */
internal fun exerciseSetsSummary(res: PlatformResources, sets: List<LiftResultView>, weightUnit: WeightUnit): String {
    val groups = ArrayList<Pair<LiftResultView, Int>>()
    for (s in sets) {
        val last = groups.lastOrNull()
        if (last != null && sameSetShape(last.first, s)) {
            groups[groups.size - 1] = last.first to last.second + 1
        } else {
            groups += s to 1
        }
    }
    return groups.joinToString(res.getString(Res.string.history_sets_separator)) { (s, n) ->
        // The same figure the session sheet's set rows show ("121.5 lb"), never a
        // differently rounded one on the card.
        val load = res.getString(Res.string.history_load, loadFigure(s.weight_kg, weightUnit), weightSuffix(weightUnit))
        val hold = s.hold_sec
        when {
            hold != null && s.weight_kg > 0.0 -> res.getString(Res.string.history_sets_hold_loaded, n, hold, load)
            hold != null -> res.getString(Res.string.history_sets_hold, n, hold)
            s.weight_kg > 0.0 -> res.getString(Res.string.history_sets_reps_load, n, s.reps, load)
            else -> res.getString(Res.string.history_sets_reps, n, s.reps)
        }
    }
}

private fun sameSetShape(a: LiftResultView, b: LiftResultView): Boolean =
    a.hold_sec == b.hold_sec && a.reps == b.reps && a.weight_kg == b.weight_kg

/** Date skeleton of a session title: abbreviated weekday, month and day. */
private const val SESSION_DATE_SKELETON = "EEEMMMd"

/** Session title: the local date ("Mon, Sep 21", device locale), or "Undated sets". */
@Composable
internal fun liftSessionTitle(session: LiftSession): String {
    val day = session.epochDay ?: return stringResource(Res.string.history_session_undated)
    return localizedDayFormatter(SESSION_DATE_SKELETON).formatEpochDay(day)
}

@Composable
private fun sessionCounts(session: LiftSession): List<String> {
    val exercises = session.exercises.size
    val sets = session.sets.size
    return listOf(
        pluralStringResource(Res.plurals.history_exercise_count, exercises, exercises),
        pluralStringResource(Res.plurals.history_set_count, sets, sets),
    )
}

/** Index of the session's first exercise that carries an e1RM (the one whose e1RM
 *  line holds the glossary "?"), or -1. */
private fun LiftSession.firstE1rmIndex(): Int = exercises.indexOfFirst { bestE1rmKg(it.second) != null }

/** The e1RM change since the exercise's first session, in the display unit, as the
 *  pill text ("+10.2 kg · 3 sessions", "No change · 3 sessions") and its spoken form
 *  ("+10.2 kg over 3 sessions"). */
@Composable
private fun e1rmChangeLabels(deltaKg: Double, sessions: Int, weightUnit: WeightUnit): Pair<String, String> {
    val shown = if (weightUnit == WeightUnit.Lb) kgToLb(deltaKg) else deltaKg
    val rounded = (abs(shown) * 10.0).roundOrZero() / 10.0
    if (rounded == 0.0) {
        return pluralStringResource(Res.plurals.history_e1rm_flat_pill, sessions, sessions) to
            pluralStringResource(Res.plurals.history_e1rm_flat, sessions, sessions)
    }
    val signed = (if (shown > 0) "+" else "−") + trimDecimal(rounded)
    val unit = weightSuffix(weightUnit)
    return pluralStringResource(Res.plurals.history_e1rm_change_pill, sessions, signed, unit, sessions) to
        pluralStringResource(Res.plurals.history_e1rm_change, sessions, signed, unit, sessions)
}

/** The day's volume (the sum of the core's per-set [LiftResultView.tonnage_kg]),
 *  whole units in the display unit as a [groupedFigure] ("4 690"), or null for a
 *  bodyweight-only day. */
internal fun sessionVolume(sets: List<LiftResultView>, weightUnit: WeightUnit): String? {
    val kg = sets.sumOf { it.tonnage_kg }
    if (kg <= 0.0) return null
    val shown = if (weightUnit == WeightUnit.Lb) kgToLb(kg) else kg
    return groupedFigure(shown.roundOrZero())
}

/** The mark of a set, or an exercise, that set a new best; TalkBack hears which. */
@Composable
internal fun NewBestTag(best: BestView) {
    Tag(
        stringResource(Res.string.history_new_best), TagTone.Record,
        description = stringResource(Res.string.history_new_best_cd, best.exercise, best.measure, bestFigure(best)),
    )
}

/**
 * Session detail sheet: the day as a title with its exercise/set count and volume,
 * then one card per exercise (its name, which opens the exercise's page through
 * [onOpenExercise], best e1RM with its change pill, and a set table of 48dp rows). Each set row opens the per-set detail (edit/delete via
 * [EntryActionSheets], hosted by the caller through [onOpenSet]). The newest session
 * also carries the core's session notes (lift audit) + e1RM trend. The [ActionRows] footer's
 * "Delete session" removes the whole day behind ONE confirm, emitting one
 * [Event.DeleteEntry] per set.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiftSessionSheet(
    session: LiftSession,
    model: ViewModel,
    // Per-exercise best-e1RM-per-session series ([bestE1rmByExerciseDay]).
    e1rmSeries: Map<String, List<Pair<Long, Double>>>,
    weightUnit: WeightUnit,
    // Hoisted by the caller so the sheet returns to the set the user just edited.
    scrollState: ScrollState,
    onOpenSet: (LiftResultView) -> Unit,
    onOpenExercise: (key: String) -> Unit,
    onDismiss: () -> Unit,
    onEvent: (Event) -> Unit,
) {
    val deletedText = stringResource(Res.string.history_session_deleted)
    val undoLabel = stringResource(Res.string.log_undo)
    // Full height: the message host below the list ("Set updated · Undo") must be
    // on screen when the sheet returns from the set editor. Beside the list on a
    // two-pane window, where the screen's own message host is in view.
    val inPane = LocalDetailDock.current != null
    DetailSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // Leaves room below for the message host when the sheet is full height.
                .weight(1f, fill = false)
                .verticalScroll(scrollState)
                .sheetPadding(),
            verticalArrangement = Arrangement.spacedBy(Space.Md.dp),
        ) {
            LiftSessionSheetHeader(session, weightUnit)
            val glossaryAt = session.firstE1rmIndex()
            session.exercises.forEachIndexed { i, (name, sets) ->
                val series = session.epochDay?.let { day ->
                    e1rmSeries[session.exerciseKeys[i]].orEmpty().filter { it.first <= day }.map { it.second }
                }.orEmpty()
                ExerciseSetsCard(
                    name = name,
                    sets = sets,
                    e1rmSeries = series,
                    glossary = i == glossaryAt,
                    weightUnit = weightUnit,
                    onOpenSet = onOpenSet,
                    onOpenExercise = { onOpenExercise(session.exerciseKeys[i]) },
                )
            }
            // Session-level audit + longitudinal trend are core fields scoped to the
            // most recent dated lifting day / the current review, so they attach
            // only to the session holding the newest logged set, never to an older
            // one (which would stamp a stale audit onto it). Prilepin volume +
            // depth-jump gate (lift_audit) and the feedback-027/028/029 trend line.
            val isLatestSession = session.holdsNewestSet(model.lifts)
            if (isLatestSession && (model.trend != null || model.lift_audit.isNotEmpty())) {
                TileOverline(stringResource(Res.string.main_lift_session_audit))
                model.trend?.let { t ->
                    EvidenceCard(
                        t.summary, t.evidence,
                        why = t.why,
                        glossary = t.glossary, spokenSubject = t.subject, proseSummary = t.prose,
                    )
                }
                model.lift_audit.byGuidancePriority().forEach { g ->
                    EvidenceCard(
                        g.summary, g.evidence,
                        g.section.takeIf { it.isNotBlank() },
                        why = g.why,
                        glossary = g.glossary, spokenSubject = g.subject, proseSummary = g.prose,
                    )
                }
            }
            ActionRows(
                rows = emptyList(),
                destructive = DestructiveAction(
                    label = stringResource(Res.string.history_delete_session),
                    icon = painterResource(Res.drawable.ic_ui_delete),
                    confirmTitle = stringResource(Res.string.history_delete_session_title),
                    confirmMessage = pluralStringResource(
                        Res.plurals.history_delete_session_message, session.sets.size, session.sets.size,
                    ),
                    confirmLabel = stringResource(Res.string.main_delete),
                    onConfirm = {
                        sendUndoable(
                            onEvent,
                            session.sets.map { deleteEventFor(HistoryEntry.Lift(it)) },
                            session.sets.map { relogQueryOf(HistoryEntry.Lift(it)) },
                            deletedText,
                            undoLabel,
                        )
                        onDismiss()
                    },
                    testTag = "lift-session-delete",
                ),
            )
        }
        // The sheet is its own window: a set edited or deleted from it confirms here
        // ("Set updated · Undo"), where the user can still reach Undo. Its inset padding
        // also clears the navigation bar below the scrolling content.
        if (!inPane) UiMessageHost(Modifier.fillMaxWidth().navigationBarsPadding())
    }
}

@Composable
private fun LiftSessionSheetHeader(session: LiftSession, weightUnit: WeightUnit) {
    val volume = sessionVolume(session.sets, weightUnit)?.let {
        stringResource(Res.string.history_session_volume, it, weightSuffix(weightUnit))
    }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
        SheetTitle(liftSessionTitle(session))
        Text(
            (sessionCounts(session) + listOfNotNull(volume)).joinToString(" · "),
            color = OnBgMuted,
            style = Type.Caption.merge(TabularFigures),
        )
    }
}

/** Width of the set table's index column, so loads line up across every card. */
private val SetIndexWidth = 24.dp

/** [e1rmSeries]: the exercise's best e1RM of each session up to this one (one point
 *  per session); its first-to-last change shows as a pill. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExerciseSetsCard(
    name: String,
    sets: List<LiftResultView>,
    e1rmSeries: List<Double>,
    glossary: Boolean,
    weightUnit: WeightUnit,
    onOpenSet: (LiftResultView) -> Unit,
    onOpenExercise: () -> Unit,
) {
    val res = currentResources()
    PlainCard(
        contentPadding = PaddingValues(start = Space.Sheet.dp, end = Space.Sheet.dp, top = Space.Sm.dp, bottom = Space.Sm.dp),
        spacing = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(bottom = Space.Md.dp),
            verticalArrangement = Arrangement.spacedBy(Space.Xs.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ActionMinHeight)
                    .clickable(role = Role.Button, onClickLabel = stringResource(Res.string.history_exercise_open), onClick = onOpenExercise)
                    .testTag("lift-exercise-open"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp),
            ) {
                Text(name.ifBlank { stringResource(Res.string.main_set) }, color = OnBgBody, style = Type.CardTitle, modifier = Modifier.weight(1f))
                strongestBest(sets)?.let { NewBestTag(it) }
                RowChevron()
            }
            bestE1rmKg(sets)?.let { best ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp),
                ) {
                    FlowRow(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
                        verticalArrangement = Arrangement.spacedBy(Space.Sm.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(Res.string.history_session_e1rm, weightFigure(best, weightUnit), weightSuffix(weightUnit)),
                            color = OnBgMuted,
                            style = Type.Caption,
                        )
                        if (e1rmSeries.size >= 2) {
                            val (pill, spoken) = e1rmChangeLabels(e1rmSeries.last() - e1rmSeries.first(), e1rmSeries.size, weightUnit)
                            Text(
                                pill,
                                color = OnBgBody,
                                style = Type.Chip,
                                modifier = Modifier
                                    .background(AccentTint, AppShapes.Chip)
                                    .padding(horizontal = Space.Sm.dp, vertical = Space.Xs.dp)
                                    .semantics { contentDescription = spoken },
                            )
                        }
                    }
                    if (glossary) GlossaryInfo("e1rm")
                }
            }
        }
        val editLabel = stringResource(Res.string.main_edit)
        sets.forEachIndexed { i, s ->
            HorizontalDivider(color = Hairline)
            val load = liftSetLine(res, s.hold_sec, s.weight_kg, s.reps, s.rpe, rpeRecorded = false, weightUnit = weightUnit)
            val left = if (s.hold_sec == null && s.rpe_recorded) repsLeftText(res, s.rpe, short = true) else null
            val spoken = stringResource(
                Res.string.history_set_row_cd,
                stringResource(Res.string.history_set_n, i + 1),
                liftSetLine(res, s.hold_sec, s.weight_kg, s.reps, s.rpe, s.rpe_recorded, weightUnit),
            )
            // The whole row opens the set (edit/delete). No per-row chevron: a column
            // of › marks reads as a ledger; the button role and "Edit" carry it.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = ActionMinHeight)
                    .clickable(role = Role.Button, onClickLabel = editLabel) { onOpenSet(s) }
                    .testTag("lift-set-row")
                    .clearAndSetSemantics {
                        contentDescription = spoken
                        role = Role.Button
                        onClick(label = editLabel) { onOpenSet(s); true }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
            ) {
                Text(
                    "${i + 1}",
                    color = OnBgFaint,
                    style = Type.Chip.merge(TabularFigures),
                    modifier = Modifier.width(SetIndexWidth),
                )
                Text(load, color = OnBgBody, style = Type.Body.merge(TabularFigures), modifier = Modifier.weight(1f))
                if (left != null) {
                    Text(left, color = OnBgMuted, style = Type.Caption.merge(TabularFigures))
                }
            }
        }
    }
}

/** Whether this session holds the newest logged set of [lifts] (matched by entry id
 *  and stamp, never instance identity: a cached session and a freshly decoded view
 *  hold equal but distinct objects). */
internal fun LiftSession.holdsNewestSet(lifts: List<LiftResultView>): Boolean {
    val latest = lifts.lastOrNull() ?: return false
    return sets.any { it.entry_id == latest.entry_id && it.observed_at == latest.observed_at }
}
