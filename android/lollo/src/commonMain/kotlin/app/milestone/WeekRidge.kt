package app.milestone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** One session of a [RidgeDay]. [size] is how long it is beside the week's longest
 *  session of any kind, 0 to 1; [amount] and [unit] say it in figures ("14", "sets"),
 *  both empty when its size is unknown. [partly]: a past session with some of its work
 *  logged, drawn half filled. */
@Immutable
data class RidgeSession(
    val kind: TraceKind,
    val size: Float,
    val amount: String,
    val unit: String,
    val done: Boolean,
    val partly: Boolean = false,
) {
    internal fun caption(separator: String) = listOf(amount, unit).filter { it.isNotEmpty() }.joinToString(separator)
}

/** One day of a [WeekRidge]: its short [label] ("Mo"), what TalkBack says for it
 *  ([spoken], the day with its sessions and their status) and its [sessions], none on
 *  a rest day. */
@Immutable
data class RidgeDay(val label: String, val spoken: String, val sessions: List<RidgeSession>, val today: Boolean = false)

private val RidgeHeight = 72.dp
private const val MarkRadius = 11.5f
/** Each of two marks that share a day. */
private const val PairRadius = 9f
/** A session's least height over a rest day, as a share of the ridge. */
private const val LeastRise = 0.3f

/**
 * A week as one line that is higher on the days with longer sessions, a mark for each
 * session and its size in figures under the day. A done session is filled with a
 * check, a planned one is outlined, today's carries a dot. The line is inked from the
 * first done day to the last. A planned session of a past day stays an outline: the
 * drawing does not call it missed.
 *
 * With [onDayClick] a day is a tab, [selected] the open one. Figures that don't fit their column break
 * before the unit, and at a large font they move to a list under the line, one row
 * per session. Runs right to left under RTL.
 */
@Composable
internal fun WeekRidge(
    days: List<RidgeDay>,
    modifier: Modifier = Modifier,
    ground: Color = BgTop,
    selected: Int = -1,
    onDayClick: ((Int) -> Unit)? = null,
) {
    if (days.isEmpty()) return
    val ink = rememberTraceInk(ground)
    val measurer = rememberTextMeasurer()
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val open = AccentTint
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val column = constraints.maxWidth / days.size
        val gap = with(LocalDensity.current) { Space.Sm.dp.roundToPx() }
        fun fits(text: String) = measurer.measure(text, Type.ChipRegular, maxLines = 1, softWrap = false).size.width + gap <= column
        val sessions = days.flatMap { it.sessions }
        val oneLine = sessions.all { fits(it.caption(" ")) }
        val inColumns = oneLine || sessions.all { fits(it.amount) && fits(it.unit) }
        Column(verticalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
            Box {
                Canvas(Modifier.fillMaxWidth().height(RidgeHeight)) { drawRidge(days, ink, rtl) }
                Row(Modifier.fillMaxWidth()) {
                    days.forEachIndexed { i, day ->
                        Column(
                            Modifier
                                .weight(1f)
                                .heightIn(min = ActionMinHeight)
                                .clip(AppShapes.Cell)
                                .then(if (onDayClick != null) Modifier.clickable { onDayClick(i) } else Modifier)
                                // Under the figures only: the line above stays on its ground.
                                .then(
                                    if (i == selected) {
                                        Modifier.drawBehind {
                                            val top = RidgeHeight.toPx()
                                            drawRoundRect(open, Offset(0f, top), Size(size.width, size.height - top), CornerRadius(Radius.Cell.toPx()))
                                        }
                                    } else {
                                        Modifier
                                    },
                                )
                                .clearAndSetSemantics {
                                    contentDescription = day.spoken
                                    if (onDayClick != null) {
                                        role = Role.Tab
                                        this.selected = i == selected
                                        onClick { onDayClick(i); true }
                                    }
                                }
                                .padding(top = RidgeHeight, bottom = Space.Sm.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                day.label,
                                color = if (day.today) OnBgBody else OnBgMuted,
                                style = if (day.today) Type.Chip else Type.ChipMedium,
                                maxLines = 1,
                                softWrap = false,
                            )
                            if (inColumns) {
                                day.sessions.forEach {
                                    Text(
                                        it.caption(if (oneLine) " " else "\n"),
                                        color = OnBgMuted,
                                        style = Type.ChipRegular,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (!inColumns) {
                // The days above already speak these.
                Column(Modifier.clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) {
                    days.forEach { day ->
                        day.sessions.filter { it.amount.isNotEmpty() }.forEach { s ->
                            Row(horizontalArrangement = Arrangement.spacedBy(Space.Md.dp), verticalAlignment = Alignment.CenterVertically) {
                                Canvas(Modifier.size(IconSize.Control)) {
                                    drawSessionMark(center, 9 * density, s, day.today, ink)
                                }
                                Text(day.label, color = OnBgBody, style = Type.BodyBold)
                                Text(s.caption(" "), color = OnBgMuted, style = Type.Body, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawSessionMark(center: Offset, r: Float, s: RidgeSession, today: Boolean, ink: TraceInk) {
    val color = ink.of(s.kind)
    val square = ink.square(s.kind)
    if (s.done) {
        drawDisc(center, r, 2.5f * density, color, ink.ground, square, checked = true)
    } else {
        drawRing(center, r - if (today) 0f else 2 * density, (if (today) 3.2f else 2.6f) * density, color, ink.ground, square)
        if (s.partly) clipRect(top = center.y) { drawDisc(center, r - 2 * density, 0f, color, ink.ground, square) }
        if (today) drawDisc(center, r * 0.36f, 0f, color, ink.ground, square)
    }
}

private fun DrawScope.drawRidge(days: List<RidgeDay>, ink: TraceInk, rtl: Boolean) {
    val d = density
    val slot = size.width / days.size
    val top = (MarkRadius + 3) * d
    val base = size.height - (MarkRadius + 3) * d
    fun x(i: Int) = ((if (rtl) days.size - 1 - i else i) + 0.5f) * slot
    fun y(day: RidgeDay): Float {
        val rise = day.sessions.maxOfOrNull { LeastRise + (1 - LeastRise) * it.size.coerceIn(0f, 1f) } ?: 0f
        return base - (base - top) * rise
    }
    fun ridge(from: Int, to: Int) = Path().apply {
        moveTo(x(from), y(days[from]))
        for (i in from + 1..to) {
            val mid = (x(i - 1) + x(i)) / 2
            cubicTo(mid, y(days[i - 1]), mid, y(days[i]), x(i), y(days[i]))
        }
    }
    val stroke = Stroke(4 * d, cap = StrokeCap.Round)
    drawPath(ridge(0, days.lastIndex), ink.line, style = stroke)
    val firstDone = days.indexOfFirst { day -> day.sessions.any { it.done } }
    val lastDone = days.indexOfLast { day -> day.sessions.any { it.done } }
    if (firstDone < lastDone) drawPath(ridge(firstDone, lastDone), ink.body, style = stroke)
    days.forEachIndexed { i, day ->
        val center = Offset(x(i), y(day))
        if (day.sessions.isEmpty()) {
            drawCircle(ink.ground, 6 * d, center)
            drawCircle(if (day.today) ink.body else ink.node, (if (day.today) 4.5f else 3.5f) * d, center)
        } else {
            val r = (if (day.sessions.size == 1) MarkRadius else PairRadius) * d
            // Two sessions on a day stand side by side; a column has room for no more.
            val shown = day.sessions.take(2)
            shown.forEachIndexed { k, s ->
                val side = if (shown.size == 1) 0f else (k * 2 - 1) * (r + d) * if (rtl) -1 else 1
                drawSessionMark(center + Offset(side, 0f), r, s, day.today, ink)
            }
        }
    }
}
