package app.milestone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * A bodyweight exercise's place on its ladder of variants, for the spot a barbell's
 * [PlateStack] has: a rising line with a node per variant, easiest first, inked up to
 * [rung] (from 0), which is the large one. The caption under it is the caller's, and
 * it speaks. Mirrored under RTL.
 */
@Composable
internal fun RungTrace(rungs: Int, rung: Int, modifier: Modifier = Modifier, ground: Color = BgElevated) {
    if (rungs < 2) return
    val ink = rememberTraceInk(ground)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.size(150.dp, 64.dp)) {
        val d = density
        val big = 10 * d
        val from = Offset(big, size.height - big)
        val to = Offset(size.width - big, big)
        val run = to - from
        val path = Path().apply {
            moveTo(from.x, from.y)
            cubicTo(from.x + run.x * 0.4f, from.y, from.x + run.x * 0.6f, to.y, to.x, to.y)
        }
        val measure = PathMeasure().apply { setPath(path, false) }
        val pitch = measure.length / (rungs - 1)
        val here = pitch * rung.coerceIn(0, rungs - 1)
        val stroke = Stroke(4 * d, cap = StrokeCap.Round)
        withTransform({ if (rtl) scale(-1f, 1f) }) {
            drawPath(path, ink.line, style = stroke)
            val climbed = Path()
            if (here > 0f && measure.getSegment(0f, here, climbed, true)) drawPath(climbed, ink.lift, style = stroke)
            val node = minOf(5f * d, pitch * 0.32f)
            for (i in 0 until rungs) {
                val at = measure.getPosition(pitch * i)
                when {
                    i < rung -> drawCircle(ink.lift, node, at)
                    i > rung -> drawRing(at, node, 1.8f * d, ink.node, ink.ground)
                }
            }
            drawDisc(measure.getPosition(here), big - 2 * d, 2 * d, ink.lift, ink.ground, square = ink.liftSquare)
        }
    }
}
