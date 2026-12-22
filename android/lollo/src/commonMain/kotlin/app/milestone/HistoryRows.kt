package app.milestone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.history_exercise_count
import app.milestone.resources.history_longest_run
import app.milestone.resources.history_row_best
import app.milestone.resources.history_row_join
import app.milestone.resources.history_row_more_bests
import app.milestone.resources.history_session_undated
import app.milestone.resources.history_set_count
import app.milestone.resources.main_set
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// The rows of History's list. A month is one card, and each of its sessions is a list
// item that draws its own part of that card, so a long history stays lazy.

/** Which edges of its card a row draws. */
internal class RowPlace(val first: Boolean, val last: Boolean) {
    val shape = RoundedCornerShape(
        topStart = if (first) Radius.Card else 0.dp,
        topEnd = if (first) Radius.Card else 0.dp,
        bottomStart = if (last) Radius.Card else 0.dp,
        bottomEnd = if (last) Radius.Card else 0.dp,
    )
}

/** Above this font scale a drawing beside the text would leave the text too little room. */
private const val StackedFontScale = 1.5f
/** Above this font scale, or in a narrower window, the date would leave the title too
 *  little room and goes under it. */
private const val DateUnderFontScale = 1.15f
private val DateUnderWidth = 360.dp

/**
 * One row of a card, a button: [thumb] at the start, then [title] with [trailing] (its
 * date, or its figure) at the end of the line, and [facts] under it. In a narrow
 * window [trailing] goes under the title, at a large font the text goes under the
 * drawing. The drawing is not spoken. [selected]: see [PlainCard].
 */
@Composable
internal fun HistoryRow(
    place: RowPlace,
    title: String,
    trailing: String,
    onClick: () -> Unit,
    onClickLabel: String? = null,
    selected: Boolean = false,
    trailingStyle: TextStyle = Type.Caption,
    thumb: (@Composable () -> Unit)? = null,
    facts: @Composable ColumnScope.() -> Unit,
) {
    val drawing = thumb?.let { draw -> @Composable { Box(Modifier.clearAndSetSemantics { }) { draw() } } }
    val density = LocalDensity.current
    val stacked = density.fontScale > StackedFontScale
    val windowWidth = with(density) { LocalWindowInfo.current.containerSize.width.toDp() }
    val under = thumb != null && (density.fontScale > DateUnderFontScale || windowWidth < DateUnderWidth)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(place.shape)
            .background(BgElevated)
            .then(if (selected) Modifier.selectedOutline(Accent).semantics { this.selected = true } else Modifier)
            .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
            .padding(horizontal = Space.Sheet.dp),
    ) {
        if (!place.first) HorizontalDivider(color = Hairline)
        val trail = @Composable { style: TextStyle ->
            if (trailing.isNotEmpty()) Text(trailing, color = if (style == Type.Caption) OnBgMuted else OnBgBody, style = style)
        }
        if (stacked) {
            Column(Modifier.padding(vertical = Space.Card.dp), verticalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
                drawing?.invoke()
                Text(title, color = OnBgBody, style = Type.CardTitle)
                trail(trailingStyle)
                facts()
            }
        } else {
            Row(
                Modifier.heightIn(min = LargeControlHeight).padding(vertical = Space.Card.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.Screen.dp),
            ) {
                drawing?.invoke()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
                    if (under) {
                        Text(title, color = OnBgBody, style = Type.CardTitle)
                        trail(trailingStyle)
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            // Not filling: the title stays at the start edge under RTL.
                            Text(title, color = OnBgBody, style = Type.CardTitle, modifier = Modifier.weight(1f, fill = false).alignByBaseline())
                            Column(Modifier.padding(start = Space.Md.dp).alignByBaseline()) { trail(trailingStyle) }
                        }
                    }
                    facts()
                }
            }
        }
    }
}

/** The outline of the row whose entry is open beside the list, inside the card's edge. */
private fun Modifier.selectedOutline(color: Color): Modifier = drawBehind {
    val w = StatusRingWidth.toPx()
    val inset = Space.Sm.dp.toPx() + w / 2
    drawRoundRect(color, Offset(inset, inset), Size(size.width - inset * 2, size.height - inset * 2), CornerRadius(Radius.Card.toPx() - inset), Stroke(w))
}

/** A record named on a row. */
@Composable
internal fun RecordLine(text: String) = Text(text, color = Accent, style = Type.CaptionBold)

/**
 * A run in the list: its route, its title (the user's run-type tag, else the weekday)
 * and day, distance, pace and time, the effort once rated, a finding only when it is a
 * safety one, and the records it set. The rest of its findings and its heart rate are
 * in its detail. [longest]: it is the longest run logged.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RunRow(r: RunResultView, place: RowPlace, nowMillis: Long, longest: Boolean, selected: Boolean, onClick: () -> Unit) {
    val unit = rememberDistanceUnit()
    HistoryRow(
        place, runTitle(r), runDateChip(r, nowMillis), onClick,
        selected = selected,
        thumb = { RouteThumb(r.route) },
    ) {
        // A GPS run with no usable fixes has no distance or pace: the core's reason
        // stands in for the figures.
        if (r.distance_km <= 0.0) {
            if (r.summary.isNotBlank()) Text(r.summary, color = OnBgBody, style = Type.Body)
            if (r.citation.isNotBlank()) Text(citationLabel(r.citation), color = OnBgFaint, style = Type.Caption)
            return@HistoryRow
        }
        Text(runFaceLine(r, unit), color = OnBgBody, style = Type.Body)
        RunEffortLine(r)
        RunFindings(r, face = true)
        // The core orders the efforts by distance; the row names the longest one.
        val records = listOfNotNull(stringResource(Res.string.history_longest_run).takeIf { longest }, r.best_effort_labels.lastOrNull())
        if (records.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.Card.dp)) { records.forEach { RecordLine(it) } }
        }
    }
}

/** Exercises a lift row names; the count under them covers the rest. */
private const val NamedExercises = 2

/** A lift session in the list: its sets as a grid, its first exercises, the count of
 *  exercises and sets, the weight lifted, and the new bests it set. */
@Composable
internal fun LiftSessionRow(s: LiftSession, place: RowPlace, nowMillis: Long, weightUnit: WeightUnit, selected: Boolean, onClick: () -> Unit) {
    val res = currentResources()
    val blank = stringResource(Res.string.main_set)
    val named = s.exercises.take(NamedExercises).joinToString(", ") { it.first.ifBlank { blank } }
    val date = if (s.epochDay == null) stringResource(Res.string.history_session_undated) else formatLogDate(s.firstObservedAt, nowMillis)
    HistoryRow(
        place,
        named, date, onClick,
        selected = selected,
        thumb = { SetGrid(s.exercises.map { it.second.size }) },
    ) {
        val counts = remember(s, res, weightUnit) {
            val exercises = res.getQuantityString(Res.plurals.history_exercise_count, s.exercises.size, s.exercises.size)
            val sets = res.getQuantityString(Res.plurals.history_set_count, s.sets.size, s.sets.size)
            val lifted = sessionVolume(s.sets, weightUnit)?.let { "$it ${weightSuffix(weightUnit)}" }
            listOfNotNull(exercises, sets, lifted).reduce { a, b -> res.getString(Res.string.history_row_join, a, b) }
        }
        Text(counts, color = OnBgBody, style = Type.Body)
        val bests = remember(s) { sessionBests(s) }
        bests.firstOrNull()?.let { b -> RecordLine(stringResource(Res.string.history_row_best, b.exercise, b.measure, bestFigure(b))) }
        val rest = bests.size - 1
        if (rest > 0) RecordLine(pluralStringResource(Res.plurals.history_row_more_bests, rest, rest))
    }
}

/** A best's figure with its unit ("128.3 kg"); a variant is its name alone. */
internal fun bestFigure(b: BestView): String = "${b.value.text} ${b.value.unit}".trim()

/** The new bests of a session, one per exercise: its strongest kind, and of that the
 *  last set. The strongest comes first. */
internal fun sessionBests(s: LiftSession): List<BestView> =
    s.exercises.mapNotNull { (_, sets) -> strongestBest(sets) }.sortedBy { it.kind }

internal fun strongestBest(sets: List<LiftResultView>): BestView? {
    val bests = sets.mapNotNull { it.best }
    val kind = bests.minOfOrNull { it.kind } ?: return null
    return bests.last { it.kind == kind }
}

private val ThumbWidth = 64.dp
private val ThumbHeight = 56.dp
/** Distance between two dots at most, and a dot's radius as a share of it. */
private const val DotPitch = 15f
private const val DotShare = 0.34f

/** The sets of a session: a column of dots per exercise, a dot per set (squares where
 *  lifting has no color of its own). The row states both counts, so it is not spoken. */
@Composable
internal fun SetGrid(sets: List<Int>, modifier: Modifier = Modifier) {
    val ink = rememberTraceInk(BgElevated)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.size(ThumbWidth, ThumbHeight)) {
        val rows = sets.maxOrNull() ?: return@Canvas
        val pitch = minOf(size.width / sets.size, size.height / rows, DotPitch * density)
        val left = (size.width - pitch * sets.size) / 2
        val top = (size.height - pitch * rows) / 2
        sets.forEachIndexed { i, n ->
            val x = left + ((if (rtl) sets.size - 1 - i else i) + 0.5f) * pitch
            repeat(n) { k ->
                drawDisc(Offset(x, top + (k + 0.5f) * pitch), pitch * DotShare, 0f, ink.lift, ink.ground, ink.liftSquare)
            }
        }
    }
}
