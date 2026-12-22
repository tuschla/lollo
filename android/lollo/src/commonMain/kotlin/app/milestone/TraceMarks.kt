package app.milestone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke

// The marks every drawing shares: a filled one is done, an outlined one is still
// ahead. Lifting is [Lift], running [Accent]; where both are greys a lifting session
// is a square ([Palette.liftByShape]).

/** What a session trains, which picks its mark. */
enum class TraceKind { Lift, Run, Other }

/** The colors a drawing takes from the theme. [ground] is what it stands on. */
@Immutable
internal data class TraceInk(
    val lift: Color,
    val run: Color,
    val other: Color,
    /** The unfilled part of a line. */
    val line: Color,
    /** The outline of a mark that is still ahead. */
    val node: Color,
    /** The line between done days. */
    val body: Color,
    val ground: Color,
    val liftSquare: Boolean,
) {
    fun of(kind: TraceKind): Color = when (kind) {
        TraceKind.Lift -> lift
        TraceKind.Run -> run
        TraceKind.Other -> other
    }

    fun square(kind: TraceKind): Boolean = liftSquare && kind == TraceKind.Lift
}

@Composable
internal fun rememberTraceInk(ground: Color): TraceInk {
    val p = LocalPalette.current
    return remember(p, ground) {
        TraceInk(p.lift, p.accent, p.onBgMuted, p.line, p.nodeline, p.onBgBody, ground, p.liftByShape)
    }
}

/** Side of a square mark over the diameter of the round one it stands for, so both
 *  weigh the same. */
private const val SquareSide = 0.88f

private fun DrawScope.shape(center: Offset, r: Float, color: Color, square: Boolean, stroke: Stroke? = null) {
    val style = stroke ?: Fill
    if (square) {
        val side = r * 2 * SquareSide
        drawRoundRect(color, center - Offset(side / 2, side / 2), Size(side, side), CornerRadius(side * 0.22f), style)
    } else {
        drawCircle(color, r, center, style = style)
    }
}

/** An outlined mark of outer radius [r], its middle in [ground] so a line under it
 *  does not show through. */
internal fun DrawScope.drawRing(center: Offset, r: Float, width: Float, color: Color, ground: Color, square: Boolean = false) {
    shape(center, r, ground, square)
    shape(center, r - width / 2, color, square, Stroke(width))
}

/** A filled mark of radius [r] on a [halo]-wide rim of the ground; [checked] draws the
 *  check in the ground color. */
internal fun DrawScope.drawDisc(center: Offset, r: Float, halo: Float, color: Color, ground: Color, square: Boolean = false, checked: Boolean = false) {
    if (halo > 0f) shape(center, r + halo, ground, square)
    shape(center, r, color, square)
    if (checked) drawCheck(center, r, ground)
}

/** The check inside a mark of radius [r], its first [fraction] drawn. [flipped] on a
 *  canvas mirrored for RTL, so that the check itself is not. */
internal fun DrawScope.drawCheck(center: Offset, r: Float, color: Color, fraction: Float = 1f, flipped: Boolean = false) {
    if (fraction <= 0f) return
    val x = if (flipped) -r else r
    val a = center + Offset(-0.41f * x, 0.02f * r)
    val b = center + Offset(-0.12f * x, 0.32f * r)
    val c = center + Offset(0.41f * x, -0.28f * r)
    // The short stroke is a third of the way.
    val first = (fraction * 3f).coerceAtMost(1f)
    val second = ((fraction - 1f / 3f) * 1.5f).coerceIn(0f, 1f)
    val width = 0.21f * r
    drawLine(color, a, a + (b - a) * first, width, StrokeCap.Round)
    if (second > 0f) drawLine(color, b, b + (c - b) * second, width, StrokeCap.Round)
}
