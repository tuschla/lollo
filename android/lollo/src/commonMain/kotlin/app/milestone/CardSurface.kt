package app.milestone

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How a card looks: its ground, its outline (null for none) and its corners. */
@Immutable
internal data class CardStyle(val ground: Color, val outline: BorderStroke?, val shape: Shape = AppShapes.Card)

/** The card looks. Every card draws one of these, through [CardSurface] or [card]. */
internal object CardStyles {
    /** The content card: a flat [ground], no outline. */
    @Composable
    fun plain(ground: Color = BgElevated): CardStyle = CardStyle(ground, outline = null)

    /** A card whose [color] outline carries meaning: a status tone, a selection, a running run. */
    @Composable
    fun outlined(color: Color, width: Dp = 1.dp, ground: Color = BgElevated): CardStyle =
        CardStyle(ground, BorderStroke(width, color))
}

/** True inside a [CardSurface], where a control needs a ground other than the card's
 *  own ([ChoiceCellFill]). */
internal val LocalOnCard = staticCompositionLocalOf { false }

/** A card in [style]; with [onClick] all of it is one button, its ripple clipped to
 *  the card at any height. */
@Composable
internal fun CardSurface(
    style: CardStyle,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val body = @Composable { CompositionLocalProvider(LocalOnCard provides true, content = content) }
    if (onClick == null) {
        Surface(modifier, shape = style.shape, color = style.ground, contentColor = OnBgBody, border = style.outline, content = body)
    } else {
        Surface(
            onClick,
            // Material's clickable Surface sets no role.
            modifier.semantics { role = Role.Button },
            shape = style.shape,
            color = style.ground,
            contentColor = OnBgBody,
            border = style.outline,
            content = body,
        )
    }
}

/** Draws [style]. It clips first, so a `clickable` chained after it keeps its ripple
 *  inside the corners. */
internal fun Modifier.card(style: CardStyle): Modifier {
    val filled = clip(style.shape).background(style.ground)
    return style.outline?.let { filled.border(it, style.shape) } ?: filled
}
