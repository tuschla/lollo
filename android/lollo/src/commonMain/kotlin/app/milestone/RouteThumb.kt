package app.milestone

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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

/** Points a thumbnail draws at most: more would fall on the same pixels. */
private const val ThumbPoints = 160

/**
 * The shape of a run's route in [Accent], without a map. [segments] is the run's
 * track, split at its GPS pauses; a run without one shows the run icon at the same
 * size, unspoken. North is up in every layout direction.
 */
@Composable
internal fun RouteThumb(segments: List<List<GpsPoint>>, modifier: Modifier = Modifier) {
    val track = remember(segments) { RouteTrack(segments) }
    val frame = modifier.size(64.dp, 56.dp)
    if (track.isEmpty) {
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
            val fit = MercatorFit().apply { fit(track, size.width, size.height, stroke.width, 0f, 0f, 1f, 0f, 0f) }
            val step = (track.segs.sumOf { it.size } / ThumbPoints).coerceAtLeast(1)
            val at = FloatArray(2)
            val path = Path()
            for (seg in track.segs) {
                for (i in seg.indices) {
                    if (i % step != 0 && i != seg.lastIndex) continue
                    fit.project(seg[i].lat, seg[i].lon, at)
                    if (i == 0) path.moveTo(at[0], at[1]) else path.lineTo(at[0], at[1])
                }
            }
            onDrawBehind { drawPath(path, color, style = stroke) }
        },
    )
}
