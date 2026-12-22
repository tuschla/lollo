package app.milestone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.history_exercise_chart
import app.milestone.resources.history_exercise_chart_wait
import app.milestone.resources.history_exercise_hold
import app.milestone.resources.history_exercise_max
import app.milestone.resources.history_exercise_reps
import app.milestone.resources.history_exercise_sessions
import app.milestone.resources.history_exercise_weight
import app.milestone.resources.history_new_best
import app.milestone.resources.history_open_session
import app.milestone.resources.history_row_join
import app.milestone.resources.history_sessions
import app.milestone.resources.main_set
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What a record measures, as a label over its figure. */
internal val BestKind.label: StringResource
    get() = when (this) {
        BestKind.Weight -> Res.string.history_exercise_weight
        BestKind.Hold -> Res.string.history_exercise_hold
        BestKind.Reps -> Res.string.history_exercise_reps
        BestKind.EstimatedMax, BestKind.Variant -> Res.string.history_exercise_max
    }

internal fun FigureView.line(): String = "$text $unit"

/** The sets of the exercise [key] on one day. */
private class ExerciseDay(val session: LiftSession, val sets: List<LiftResultView>)

/**
 * The page of one exercise: its record with the set that reached it, the figure per
 * training day as a chart, and every session it was done in, newest first; tapping one
 * opens that session. [record] is null for an athlete under 18, who gets the sessions
 * alone. A sheet, or the detail pane beside History's list ([DetailSheet]).
 */
@Composable
internal fun ExercisePage(
    key: String,
    record: LiftRecordView?,
    sessions: List<LiftSession>,
    weightUnit: WeightUnit,
    nowMillis: Long,
    todayLocalDay: Long,
    onOpenSession: (LiftSession) -> Unit,
    onDismiss: () -> Unit,
) {
    val days = remember(key, sessions) {
        sessions.mapNotNull { s ->
            val i = s.exerciseKeys.indexOf(key)
            if (i < 0) null else ExerciseDay(s, s.exercises[i].second)
        }
    }
    val name = (record?.exercise ?: days.firstOrNull()?.sets?.last()?.exercise).orEmpty().ifBlank { stringResource(Res.string.main_set) }
    val byDay = remember(record) { record?.series.orEmpty().associate { it.epoch_day to it.value } }
    val res = currentResources()
    DetailSheet(onDismiss = onDismiss) {
        LazyColumn(
            Modifier.fillMaxWidth().navigationBarsPadding().testTag("exercise-page"),
            contentPadding = PaddingValues(start = Space.Sheet.dp, end = Space.Sheet.dp, bottom = Space.Lg.dp),
        ) {
            item { SheetTitle(name) }
            if (record != null) {
                item { RecordHead(record, nowMillis, Modifier.padding(top = Space.Screen.dp)) }
                item {
                    Column(Modifier.padding(top = Space.Screen.dp)) {
                        if (record.series.size < 2) {
                            Text(stringResource(Res.string.history_exercise_chart_wait), color = OnBgMuted, style = Type.Body)
                        } else {
                            PlainCard(contentPadding = PaddingValues(Space.Sheet.dp)) {
                                RecordChart(
                                    title = stringResource(Res.string.history_exercise_chart, stringResource(record.kind.label), record.value.unit),
                                    points = record.series,
                                    figure = { "${trimDecimal(it)} ${record.value.unit}" },
                                    today = todayLocalDay,
                                )
                            }
                        }
                    }
                }
            }
            item {
                Column(Modifier.padding(top = Space.Lg.dp, bottom = Space.Md.dp)) {
                    SectionTitle(stringResource(Res.string.history_exercise_sessions), pluralStringResource(Res.plurals.history_sessions, days.size, days.size))
                }
            }
            itemsIndexed(days, key = { _, d -> d.session.key }) { i, d ->
                HistoryRow(
                    place = RowPlace(first = i == 0, last = i == days.lastIndex),
                    title = liftSessionTitle(d.session),
                    trailing = d.session.epochDay?.let(byDay::get)?.let { "${trimDecimal(it)} ${record?.value?.unit}" }.orEmpty(),
                    trailingStyle = Type.BodyBold,
                    onClick = { onOpenSession(d.session) },
                    onClickLabel = stringResource(Res.string.history_open_session),
                ) {
                    Text(remember(d, weightUnit, res) { exerciseSetsSummary(res, d.sets, weightUnit) }, color = OnBgMuted, style = Type.Body)
                    if (d.sets.any { it.best != null }) RecordLine(stringResource(Res.string.history_new_best))
                }
            }
        }
    }
}

@Composable
private fun RecordHead(record: LiftRecordView, nowMillis: Long, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TileOverline(stringResource(record.kind.label), OnBgMuted)
            if (record.kind == BestKind.EstimatedMax) GlossaryInfo("e1rm")
        }
        FigureText(record.value.text, Type.FigureMd, unit = record.value.unit)
        val date = formatLogDate(record.observed_at, nowMillis)
        Text(
            if (date.isEmpty()) record.set else stringResource(Res.string.history_row_join, record.set, date),
            color = OnBgMuted,
            style = Type.Body,
        )
    }
}
