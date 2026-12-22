package app.milestone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.log_discard_confirm
import app.milestone.resources.track_discard_body
import app.milestone.resources.track_discard_title
import org.jetbrains.compose.resources.stringResource

/**
 * Confirm before deleting a recorded run (no undo, nothing logged). [enabled]
 * is false while a save is in flight.
 */
@Composable
internal fun DiscardRunDialog(enabled: Boolean, onCancel: () -> Unit, onConfirm: () -> Unit) {
    ConfirmDialog(
        title = stringResource(Res.string.track_discard_title),
        body = stringResource(Res.string.track_discard_body),
        confirmLabel = stringResource(Res.string.log_discard_confirm),
        onDismiss = onCancel,
        onConfirm = onConfirm,
        confirmColor = DangerText,
        confirmEnabled = enabled,
    )
}

/**
 * "Add details" during a run: the readiness editor in a bottom sheet, so the safety
 * banner's detail path keeps its full content without leaving the live tracker
 * (chrome §5 / INVARIANT 3).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrackerReadinessSheet(model: ViewModel, onEvent: (Event) -> Unit, onDismiss: () -> Unit) {
    AppSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier.sheetBody(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Space.Md.dp),
        ) {
            ReadinessEditor(
                signalGroups = model.signal_groups.associate { it.signal to it.group },
                onClose = onDismiss,
            ) { r ->
                onEvent(r)
                onDismiss()
            }
        }
    }
}
