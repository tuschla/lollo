package app.milestone

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** The smallest size (sp, the [Type.Title] size) a figure steps down to before it
 *  wraps, and the step. */
private const val FigureFloorSp = 20
private const val FigureStepSp = 2

/** A figure above this size (sp) is large enough at any font setting: it grows by at
 *  most [LargeFigureGrowth] with the user's font scale. */
private const val LargeFigureSp = 30f
private const val LargeFigureGrowth = 1.15f

/** The size (sp) [style] has at the user's font scale, its growth capped when it is large. */
internal fun cappedFigureSp(style: TextStyle, density: Density): Float {
    val size = style.fontSize.value
    return if (size > LargeFigureSp) minOf(size, with(density) { (size * LargeFigureGrowth).dp.toSp().value }) else size
}

/** [base] while [text] fits [maxWidthPx] on one line, else stepped down to
 *  [FigureFloorSp]; the flag is false when even the floor does not fit (the figure
 *  then wraps). */
internal fun TextMeasurer.fitFigure(text: AnnotatedString, base: TextStyle, maxWidthPx: Int): Pair<TextStyle, Boolean> {
    fun fits(s: TextStyle) = measure(text, s, maxLines = 1, softWrap = false).size.width <= maxWidthPx
    var sp = base.fontSize.value.toInt()
    var style = base
    while (!fits(style)) {
        if (sp <= FigureFloorSp) return style to false
        sp = maxOf(FigureFloorSp, sp - FigureStepSp)
        style = base.copy(fontSize = sp.sp)
    }
    return style to true
}

/**
 * [value] in [style] (a `Type.Figure…`) with its [unit] small beside it, read as one
 * text ("120 kg"). It takes the width its parent allows and stays on one line: a
 * value too wide steps down in size. For a running clock pass the style merged with
 * [TabularFigures].
 */
@Composable
internal fun FigureText(
    value: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    unit: String? = null,
    color: Color = OnBgBody,
) {
    val muted = OnBgMuted
    val unitSp = if (style.fontSize.value > LargeFigureSp) Type.Title.fontSize else Type.Body.fontSize
    val text = remember(value, unit, muted, unitSp) {
        buildAnnotatedString {
            append(value)
            if (unit != null) {
                withStyle(SpanStyle(muted, unitSp, FontWeight.Medium, letterSpacing = 0.em)) { append("\u00A0$unit") }
            }
        }
    }
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val (fitted, oneLine) = remember(text, style, constraints.maxWidth, density, measurer) {
            measurer.fitFigure(text, style.copy(fontSize = cappedFigureSp(style, density).sp), constraints.maxWidth)
        }
        Text(text, color = color, style = fitted, maxLines = if (oneLine) 1 else Int.MAX_VALUE, softWrap = !oneLine)
    }
}
