package app.milestone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.main_e1rm_caption
import app.milestone.resources.main_e1rm_caption_short
import app.milestone.resources.main_e1rm_change_since
import app.milestone.resources.main_e1rm_title
import app.milestone.resources.main_e1rm_trend_cd
import app.milestone.resources.main_overline_progress
import kotlin.math.abs
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.stringResource

/** The Progress card's data: one lift's best e1RM per session, oldest first. */
internal class E1rmTrend(
    /** The lift's match key ([LiftSession.exerciseKeys]). */
    val key: String,
    val exercise: String,
    val series: List<Double>,
    val firstDay: LocalDate,
)

/** Logged days a lift needs before its e1RM series is a trend. */
private const val E1RM_TREND_MIN_DAYS = 3

/** The e1RM trend for the plan's main lift (the first lift of the next session,
 *  then of the week plan), else the most recently logged weighted lift: the best
 *  core-derived e1RM of each logged day, oldest → newest. Null with fewer than
 *  [E1RM_TREND_MIN_DAYS] dated sessions. A bodyweight/hold set has no
 *  e1RM; an undated set belongs to no session. */
internal fun e1rmTrend(model: ViewModel): E1rmTrend? {
    val weighted = model.lifts.filter { it.hold_sec == null && it.e1rm_kg > 0.0 && it.observed_at > 0L }
    if (weighted.isEmpty()) return null
    val zone = TimeZone.currentSystemDefault()
    val spellings = weighted.map { it.exercise }.distinct()
    val names = spellings.zip(nameKeys(spellings)).toMap()
    fun build(exercise: String): E1rmTrend? {
        val name = nameKey(exercise)
        // Every name of the lift counts, as on its page.
        val key = weighted.lastOrNull { names[it.exercise] == name }?.exercise_key ?: return null
        val sets = weighted.filter { it.exercise_key == key }
        val byDay = sets.groupBy { localEpochDay(it.observed_at, zone) }.entries.sortedBy { it.key }
        if (byDay.size < E1RM_TREND_MIN_DAYS) return null
        return E1rmTrend(
            key = key,
            exercise = exercise,
            series = byDay.map { (_, day) -> day.maxOf { it.e1rm_kg } },
            firstDay = LocalDate.fromEpochDays(byDay.first().key),
        )
    }
    val planLifts = (listOfNotNull(model.next_session) + model.week_plan)
        .flatMap { it.items }
        .map { it.exercise }
        .filter { it.isNotBlank() }
        .distinct()
    return planLifts.firstNotNullOfOrNull(::build) ?: build(weighted.last().exercise)
}


/**
 * The estimated max of one lift: the latest best large, how far it moved over the line
 * beside it (never a verdict, and nothing for a change that rounds to zero), and the
 * line, a dot per session. A tap opens the lift's page ([onOpen]).
 */
@Composable
internal fun E1rmTrendCard(trend: E1rmTrend, weightUnit: WeightUnit, onOpen: () -> Unit) {
    val latest = trend.series.last()
    val unit = weightSuffix(weightUnit)
    val since = remember(trend.firstDay) { localizedDayFormatter("MMMd").format(trend.firstDay) }
    val chartDesc = stringResource(
        Res.string.main_e1rm_trend_cd,
        trend.exercise,
        trend.series.size,
        loadFigure(trend.series.first(), weightUnit),
        loadFigure(latest, weightUnit),
        unit,
    )
    // Rounded once, in the display unit, from the two plotted points.
    val shownDelta = (if (weightUnit == WeightUnit.Lb) kgToLb(latest) - kgToLb(trend.series.first()) else latest - trend.series.first())
        .let { (it * 10.0).roundOrZero() / 10.0 }
    Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
        SectionTitle(stringResource(Res.string.main_overline_progress))
        PlainCard(onClick = onOpen, contentPadding = PaddingValues(Space.Sheet.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp),
            ) {
                Text(
                    stringResource(Res.string.main_e1rm_title, trend.exercise),
                    color = OnBgBody,
                    style = Type.CardTitle,
                    modifier = Modifier.weight(1f),
                )
                GlossaryInfo("e1rm")
            }
            val figure = @Composable { m: Modifier -> FigureText(weightFigure(latest, weightUnit), Type.FigureMd, m, unit = unit) }
            val line = @Composable { m: Modifier -> TrendLine(trend.series.map { it.toFloat() }, m.height(56.dp)) }
            val spoken = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = chartDesc }
            if (LocalDensity.current.fontScale > BesideFontScale) {
                Column(spoken, verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
                    figure(Modifier.fillMaxWidth())
                    line(Modifier.fillMaxWidth())
                }
            } else {
                Row(spoken, horizontalArrangement = Arrangement.spacedBy(Space.Card.dp), verticalAlignment = Alignment.Bottom) {
                    figure(Modifier.weight(1f))
                    line(Modifier.weight(1f))
                }
            }
            if (shownDelta != 0.0) {
                val signed = (if (shownDelta > 0) "+" else "\u2212") + trimDecimal(abs(shownDelta))
                Text(stringResource(Res.string.main_e1rm_change_since, signed, unit, since), color = OnBgBody, style = Type.Body)
            }
            // The change above already names the start day; without it the caption does.
            Text(
                if (shownDelta != 0.0) stringResource(Res.string.main_e1rm_caption_short) else stringResource(Res.string.main_e1rm_caption, since),
                color = OnBgMuted,
                style = Type.Caption,
            )
        }
    }
}
