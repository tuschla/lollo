package app.milestone

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/** Points a trend line marks with a dot each; more stand too close. */
private const val MaxTrendDots = 12

/**
 * A lifting figure over time as a line with a dot per session, the latest one larger
 * and in [Accent]. [arrival] (0 to 1) grows that last dot in. Only the shape: the
 * caller states and speaks the figures. Fills the size of its [modifier]; time runs
 * right to left under RTL. Nothing is drawn for fewer than two values.
 */
@Composable
internal fun TrendLine(values: List<Float>, modifier: Modifier = Modifier, arrival: () -> Float = { 1f }) {
    if (values.size < 2) return
    val lift = Lift
    val latest = Accent
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier) {
        val d = density
        val end = 7 * d
        val low = values.min()
        val range = (values.max() - low).takeIf { it > 0f }
        val step = (size.width - 2 * end) / (values.size - 1)
        val at = values.mapIndexed { i, v ->
            val x = end + i * step
            val rise = if (range == null) 0.5f else (v - low) / range
            Offset(if (rtl) size.width - x else x, size.height - end - (size.height - 2 * end) * rise)
        }
        val line = Path().apply {
            moveTo(at[0].x, at[0].y)
            for (p in at.drop(1)) lineTo(p.x, p.y)
        }
        drawPath(line, lift, style = Stroke(2.8f * d, cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (values.size <= MaxTrendDots) for (p in at.dropLast(1)) drawCircle(lift, 3.4f * d, p)
        drawCircle(latest, end * arrival(), at.last())
    }
}
