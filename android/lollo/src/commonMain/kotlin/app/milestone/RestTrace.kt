package app.milestone

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.trace_rest_cd
import app.milestone.resources.trace_rest_over_cd
import org.jetbrains.compose.resources.stringResource

private val RestNodeRadius = 17.dp

/**
 * The rest as a line from the set just logged to set number [nextSet]. [progress] is
 * the part of the rest that has passed, 0 to 1; pass it once a second with the clock.
 * At 1 the line has arrived and the next set's node fills. The colors never change as
 * the time runs down.
 *
 * Spoken as what the rest leads to; the clock beside it says the time. The nodes grow
 * with the font scale. Runs right to left under RTL.
 */
@Composable
internal fun RestTrace(progress: Float, nextSet: Int, modifier: Modifier = Modifier, ground: Color = BgTop) {
    val over = progress >= 1f
    val ink = rememberTraceInk(ground)
    val desc = stringResource(if (over) Res.string.trace_rest_over_cd else Res.string.trace_rest_cd, nextSet)
    val arrival by animateFloatAsState(if (over) 1f else 0f, Motion.spec(Motion.Node))
    val measurer = rememberTextMeasurer()
    val style = Type.CardTitle
    val label = remember(nextSet, measurer, style) { measurer.measure("$nextSet", style, maxLines = 1, softWrap = false) }
    val radius = with(LocalDensity.current) {
        maxOf(RestNodeRadius, maxOf(label.size.width, label.size.height).toDp() / 2 + Space.Md.dp)
    }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.fillMaxWidth().height(radius * 2).clearAndSetSemantics { contentDescription = desc }) {
        val r = radius.toPx()
        val d = density
        val y = size.height / 2
        val start = Offset(r, y)
        val end = Offset(size.width - r, y)
        withTransform({ if (rtl) scale(-1f, 1f) }) {
            val width = 8 * d
            val at = Offset(start.x + (end.x - start.x) * progress.coerceIn(0f, 1f), y)
            drawLine(ink.line, start, end, width, StrokeCap.Round)
            drawLine(ink.lift, start, at, width, StrokeCap.Round)
            // The head shows only on the open line, never half under a node.
            val head = 9 * d
            if (at.x - head > start.x + r && at.x + head < end.x - r) drawRing(at, head + 2 * d, 5 * d, ink.lift, ink.ground)
            drawRing(end, r, 4 * d, ink.lift, ink.ground)
            if (arrival > 0f) drawCircle(ink.lift, r * arrival, end)
        }
        // Not mirrored: a check and a digit read the same way in every layout.
        drawDisc(if (rtl) end else start, r, 0f, ink.lift, ink.ground, checked = true)
        val center = if (rtl) start else end
        val topLeft = center - Offset(label.size.width / 2f, label.size.height / 2f)
        drawText(label, if (arrival > 0.5f) ink.ground else ink.body, topLeft)
    }
}
