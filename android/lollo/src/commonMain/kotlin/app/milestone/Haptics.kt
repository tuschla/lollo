package app.milestone

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

/**
 * The moments the app answers with a vibration. Steppers, keypad keys and the
 * start of a rest have none, so a vibration always means one of these. On Android
 * below 11 the system plays a key press in place of Confirm.
 */
internal enum class Haptic(val type: HapticFeedbackType) {
    SetLogged(HapticFeedbackType.Confirm),
    /** A finished session or run, and the new best shown after it. */
    Finished(HapticFeedbackType.Confirm),
    RestOver(HapticFeedbackType.LongPress),
    /** A timed hold reached its seconds: the lifter can't see the clock. */
    HoldReached(HapticFeedbackType.LongPress),
}

internal fun HapticFeedback.play(haptic: Haptic) = performHapticFeedback(haptic.type)
