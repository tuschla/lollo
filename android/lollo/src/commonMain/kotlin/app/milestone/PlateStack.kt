package app.milestone

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.log_plates_per_side
import app.milestone.resources.trace_no_plates_cd
import kotlin.math.sqrt
import org.jetbrains.compose.resources.stringResource

/** The largest plate drawn at full height, in kg. */
private const val FullPlateKg = 25.0
private const val KgPerLb = 0.45359237

/**
 * One end of the loaded bar: the plates of one side in the order they go on, heavier
 * ones larger. [perSide] holds plate weights in [unit], as the plan sends them; none
 * draws the bare bar. Many small plates get thinner so that all of them show.
 *
 * Spoken as the plates per side. The text under it is the caller's. The bar enters
 * from the start edge, so it is mirrored under RTL.
 */
@Composable
internal fun PlateStack(perSide: List<Double>, unit: WeightUnit, modifier: Modifier = Modifier) {
    val desc = if (perSide.isEmpty()) {
        stringResource(Res.string.trace_no_plates_cd)
    } else {
        stringResource(Res.string.log_plates_per_side, perSide.joinToString(" · ") { plateFigure(it) }, weightSuffix(unit))
    }
    val bar = NodeLine
    val plate = Lift
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Canvas(modifier.size(150.dp, 64.dp).clearAndSetSemantics { contentDescription = desc }) {
        withTransform({ if (rtl) scale(-1f, 1f) }) {
            drawPlates(perSide.map { if (unit == WeightUnit.Lb) it * KgPerLb else it }, bar, plate)
        }
    }
}

private fun DrawScope.drawPlates(kg: List<Double>, bar: Color, plate: Color) {
    val d = density
    val y = size.height / 2
    fun block(color: Color, x: Float, width: Float, height: Float, corner: Float) =
        drawRoundRect(color, Offset(x, y - height / 2), Size(width, height), CornerRadius(corner))
    block(bar, 0f, size.width, 5 * d, 2.5f * d)
    block(bar, 11 * d, 6 * d, 18 * d, 2 * d)
    if (kg.isEmpty()) return
    val from = 20 * d
    val gap = 3 * d
    val widths = kg.map { ((6 + 8 * (it / 20).coerceAtMost(1.0)) * d).toFloat() }
    // The end of the bar stays bare, as the collar's place.
    val room = size.width - from - 14 * d
    val scale = (room / (widths.sum() + gap * (kg.size - 1))).coerceAtMost(1f)
    var x = from
    kg.forEachIndexed { i, weight ->
        val full = size.height - 4 * d
        val height = full * (0.34f + 0.66f * sqrt((weight / FullPlateKg).coerceIn(0.0, 1.0)).toFloat())
        val width = widths[i] * scale
        block(plate, x, width, height, minOf(3.5f * d, width / 2))
        x += width + gap * scale
    }
}
