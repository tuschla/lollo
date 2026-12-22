package app.milestone

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

// Shape, icon size and motion tokens. Colors and type are in Theme.kt, spacing in
// [Space].

/** Corner radii. A radius is never a [Space] value: padding and corners change apart. */
internal object Radius {
    /** A static [Tag]. */
    val Chip = 6.dp
    /** A clipped row, an icon tile, a keypad key. */
    val Cell = 8.dp
    /** The selected segment of a segmented control: [Well] less the track's padding. */
    val Segment = 12.dp
    /** A field the user types in, a selectable cell, a segment track, a keypad, the
     *  side rail's Log button. */
    val Well = 14.dp
    val Card = 24.dp
    /** The top corners of a sheet. */
    val Sheet = 26.dp
    /** Half of [LargeControlHeight]. */
    val Action = 28.dp
}

internal object AppShapes {
    val Chip = RoundedCornerShape(Radius.Chip)
    val Cell = RoundedCornerShape(Radius.Cell)
    val Segment = RoundedCornerShape(Radius.Segment)
    val Well = RoundedCornerShape(Radius.Well)
    val Card = RoundedCornerShape(Radius.Card)
    val SheetTop = RoundedCornerShape(topStart = Radius.Sheet, topEnd = Radius.Sheet)
    /** A button: a pill up to [LargeControlHeight]. The radius is fixed, not a
     *  percentage, so a label that wraps at a large font keeps clear of the corners. */
    val Action = RoundedCornerShape(Radius.Action)
    /** Fully rounded ends: pills, discs, round touch targets. */
    val Pill = RoundedCornerShape(percent = 50)
}

internal object IconSize {
    /** Beside a line of text: a chevron. */
    val Inline = 16.dp
    /** Leading or trailing a row. */
    val Row = 18.dp
    /** Inside a tinted tile or the Log disc. */
    val Tile = 20.dp
    /** A control of its own: a tab, a keypad key. */
    val Control = 24.dp
}

/** Durations in ms. Everything eases out; nothing bounces. */
internal object Motion {
    /** A set's node filling in. */
    const val Node = 180
    /** A tab, a color or a content fade. */
    const val Medium = 200
    /** The session's line bending into the lollo mark. */
    const val Bend = 450
    /** A finished run's route drawn along its length. */
    const val Route = 900
    /** A figure counting up to its new value. */
    const val CountUp = 500

    val EaseOut = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

    /** The spec for an animation of [millis], or a jump to the end when the user
     *  turned animations off ([LocalReducedMotion]). */
    @Composable
    fun <T> spec(millis: Int): FiniteAnimationSpec<T> =
        if (LocalReducedMotion.current) snap() else tween(millis, easing = EaseOut)
}
