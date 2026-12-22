package app.milestone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

/** A [Tag]'s [ink] on its [fill], inside an [outline] when it has one. */
@Immutable
internal data class TagColors(val fill: Color, val ink: Color, val outline: Color? = null)

/** What a [Tag] says, which decides its colors. */
internal enum class TagTone {
    /** SAFETY, PAUSED, SPIKE. */
    Danger,
    /** An adjusted session. */
    Warn,
    /** A record: "Fastest 5K". */
    Record,
    /** A plain fact: a date. */
    Quiet,
    /** Contested evidence. An outline reads as flagged, not asserted, and stays
     *  quieter than a filled SAFETY tag. */
    Contested,
}

internal fun TagTone.colors(palette: Palette, status: StatusColors): TagColors = when (this) {
    TagTone.Danger -> TagColors(status.danger, OnStatusFill)
    TagTone.Warn -> TagColors(status.warn, OnStatusFill)
    TagTone.Record -> TagColors(palette.accent, palette.onAccent)
    TagTone.Quiet -> TagColors(palette.bgTop, palette.onBgFaint)
    TagTone.Contested -> TagColors(Color.Transparent, palette.warnText, outline = palette.warnText)
}

/** A small label that is read, never tapped. [description] replaces the spoken text
 *  when the visible one needs its context. */
@Composable
internal fun Tag(text: String, tone: TagTone, modifier: Modifier = Modifier, description: String? = null) =
    Tag(text, tone.colors(LocalPalette.current, LocalStatusColors.current), modifier, description)

/** A [Tag] in the fixed colors of an evidence grade or an HR zone. */
@Composable
internal fun Tag(text: String, colors: TagColors, modifier: Modifier = Modifier, description: String? = null) {
    Text(
        text,
        color = colors.ink,
        style = Type.Chip,
        modifier = modifier
            .background(colors.fill, AppShapes.Chip)
            .then(if (colors.outline != null) Modifier.border(1.dp, colors.outline, AppShapes.Chip) else Modifier)
            .chipPadding()
            .then(if (description != null) Modifier.clearAndSetSemantics { contentDescription = description } else Modifier),
    )
}

internal fun Modifier.chipPadding(): Modifier = padding(horizontal = Space.Md.dp, vertical = Space.Sm.dp - 1.dp)
