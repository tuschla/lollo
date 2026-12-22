package app.milestone

import androidx.compose.ui.text.font.FontFamily

/**
 * Schibsted Grotesk in the weights [Type] uses: 400, 500, 700 and 800. The files are
 * `res/font`, cut by `android/lollo/fonts/make-fonts.py`. Android reads them through
 * `R.font`; the iOS build gets a copy as Compose resources, so neither app carries
 * them twice. A character the font lacks is drawn in the system font.
 */
internal expect val AppFontFamily: FontFamily
