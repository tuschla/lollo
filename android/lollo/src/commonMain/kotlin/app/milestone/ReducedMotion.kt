package app.milestone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Whether the user turned animations off: Android's animator duration scale at 0
 *  ("Remove animations"), iOS's Reduce Motion. Follows a change while composed. */
@Composable
internal expect fun rememberReducedMotion(): Boolean

/** [rememberReducedMotion] for the tree under [LolloTheme]. An animation that ends on
 *  a different picture reads it (usually through [Motion.spec]) and draws that
 *  picture at once. */
val LocalReducedMotion = staticCompositionLocalOf { false }
