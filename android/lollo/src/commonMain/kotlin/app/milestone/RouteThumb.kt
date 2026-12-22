package app.milestone

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.ic_content_run
import app.milestone.resources.trace_route_cd
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The shape of a run's route in [Accent], without a map: [route] is
 * [RunResultView.route], x and y in turn. A run without one shows the run icon at the
 * same size, unspoken. North is up in every layout direction.
 */
@Composable
internal fun RouteThumb(route: List<Int>, modifier: Modifier = Modifier) {
    val frame = modifier.size(64.dp, 56.dp)
    if (route.size < 4) {
        Box(frame, contentAlignment = Alignment.Center) {
            Icon(painterResource(Res.drawable.ic_content_run), contentDescription = null, tint = Accent, modifier = Modifier.size(IconSize.Control))
        }
        return
    }
    val color = Accent
    val desc = stringResource(Res.string.trace_route_cd)
    Box(
        frame.clearAndSetSemantics { contentDescription = desc }.drawWithCache {
            val stroke = Stroke(3.5f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
            var maxX = 0
            var maxY = 0
            var minX = Int.MAX_VALUE
            var minY = Int.MAX_VALUE
            for (i in 0 until route.size - 1 step 2) {
                minX = minOf(minX, route[i])
                maxX = maxOf(maxX, route[i])
                minY = minOf(minY, route[i + 1])
                maxY = maxOf(maxY, route[i + 1])
            }
            val scale = minOf(
                (size.width - stroke.width) / (maxX - minX).coerceAtLeast(1),
                (size.height - stroke.width) / (maxY - minY).coerceAtLeast(1),
            )
            val path = Path()
            for (i in 0 until route.size - 1 step 2) {
                val x = size.width / 2 + (route[i] - (minX + maxX) / 2f) * scale
                val y = size.height / 2 + (route[i + 1] - (minY + maxY) / 2f) * scale
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            onDrawBehind { drawPath(path, color, style = stroke) }
        },
    )
}
