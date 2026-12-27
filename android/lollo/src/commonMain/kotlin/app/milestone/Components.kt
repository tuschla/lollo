package app.milestone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.ComposeMaterial3Flags
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.milestone.resources.Res
import app.milestone.resources.log_ok
import app.milestone.resources.main_cancel
import app.milestone.resources.main_clear
import app.milestone.resources.main_training_age_row
import org.jetbrains.compose.resources.stringResource

/** The elevated content card ([CardStyles.plain]); with [onClick] the whole card is
 *  one tappable surface, a button to TalkBack. [contentPadding] and [spacing] default
 *  to the card recipe; edge-to-edge row lists ([ActionRows], a hairline grid) pass
 *  zero and draw their own row padding. [selected] (a list card whose entry is open in
 *  the detail pane beside the list) outlines the card in [Accent] and is spoken as
 *  selected; the other cards carry no selection state, so TalkBack does not read "not
 *  selected" on each. The card's ground and text stay as they are, so every tone keeps
 *  its contrast. */
@Composable
internal fun PlainCard(
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(Space.Card.dp),
    spacing: Dp = Space.Md.dp,
    selected: Boolean = false,
    content: @Composable () -> Unit,
) {
    CardSurface(
        if (selected) CardStyles.outlined(Accent, StatusRingWidth) else CardStyles.plain(),
        Modifier.fillMaxWidth().then(if (selected) Modifier.semantics { this.selected = true } else Modifier),
        onClick,
    ) {
        Column(Modifier.padding(contentPadding), verticalArrangement = Arrangement.spacedBy(spacing)) { content() }
    }
}

/**
 * One compact Reference row (02-coach §6): the claim title + its citation
 * line. Deliberately NOT an EvidenceCard: the full graded card is already
 * rendered wherever the claim was recommended; Reference only lists sources.
 */
@Composable
internal fun ReferenceRow(row: GuidanceView) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
        Text(
            guidanceTitle(row),
            color = OnBgBody,
            style = Type.BodyBold,
        )
        Text(citationLabel(row.citation), color = OnBgFaint, style = Type.Caption)
    }
}

/** A guidance row's title: the training-age row in the copy deck's grammar
 *  ("Training age · Intermediate"), every other row its summary. */
@Composable
internal fun guidanceTitle(row: GuidanceView): String =
    if (row.training_age.isNotEmpty()) stringResource(Res.string.main_training_age_row, row.training_age) else row.summary

/** The app's [AlertDialog]: the card shape, its title a heading, and a
 *  [traversalGroup] so an RTL locale hears the buttons start to end. [text] scrolls where the
 *  window is too short for it (landscape, a large font). Every dialog window goes through it,
 *  [AppDatePickerDialog] or [AppTimePickerDialog]. */
@Composable
internal fun AppDialog(
    onDismiss: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { DialogButtons(confirmButton, dismissButton) },
        modifier = Modifier.traversalGroup(),
        title = title?.let { { Box(Modifier.semantics(mergeDescendants = true) { heading() }) { it() } } },
        text = text?.let { { Box(Modifier.verticalScroll(rememberScrollState())) { it() } } },
        shape = AppShapes.Card,
    )
}

/** An [AppDialog]'s buttons, spaced as Material 3 1.4 did: 12dp between rows where a
 *  large font or a long label stacks them (1.5 leaves none). [confirm] ends the row and
 *  tops the stack. */
@Composable
private fun DialogButtons(confirm: @Composable () -> Unit, dismiss: (@Composable () -> Unit)?) {
    val direction = LocalLayoutDirection.current
    // Laid out from the end, so the first button is the last of its row and still on top.
    val reversed = if (direction == LayoutDirection.Ltr) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides reversed) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                confirm()
                dismiss?.invoke()
            }
        }
    }
}

/** A [DatePicker] on [state] in an [AppDialog]-styled window. A window the month grid
 *  does not fit, too short (a phone in landscape, [WindowLayout.shortHeight]) or
 *  narrower than [DatePickerWidth], gets [TypedDatePickerDialog]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppDatePickerDialog(
    state: DatePickerState,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = true,
) {
    val confirm = @Composable {
        TextButton(onClick = onConfirm, enabled = confirmEnabled) { Text(stringResource(Res.string.log_ok)) }
    }
    val dismiss = @Composable { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.main_cancel)) } }
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    if (LocalWindowLayout.current.shortHeight || windowWidth < DatePickerWidth) {
        TypedDatePickerDialog(state, onDismiss, confirm, dismiss)
        return
    }
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = confirm,
        modifier = Modifier.traversalGroup(),
        dismissButton = dismiss,
        shape = AppShapes.Card,
    ) {
        DatePicker(state)
    }
}

/**
 * [AppDatePickerDialog] where the month grid does not fit: the typed date field alone,
 * with no calendar toggle, no title and no headline (the field shows the date).
 *
 * The grid is taller than a short window and ran under Cancel/OK. The field's keyboard
 * leaves ~130dp of a landscape phone: the dialog window resizes for it (the platform
 * panned it, OK under the keyboard) and Cancel/OK stand beside the field, as a landscape
 * editor's controls do, so the height is the field's: label, entry box and error line.
 * Under the buttons and the headline ~70dp were left: the error line, which says why OK
 * is off, sat under the window (e37 emulator).
 *
 * Material gives the grid a fixed [DatePickerWidth], so a narrower window cut OK and the
 * next-month arrow. Such a window has no room beside the field: Cancel/OK stand under
 * it. The field scrolls at a large font.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypedDatePickerDialog(
    state: DatePickerState,
    onDismiss: () -> Unit,
    confirm: @Composable () -> Unit,
    dismiss: @Composable () -> Unit,
) {
    // Before the picker reads it, so the grid is never drawn (also after a rotation
    // with the dialog open).
    if (state.displayMode != DisplayMode.Input) state.displayMode = DisplayMode.Input
    val beside = LocalWindowLayout.current.sideControls
    BasicAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.traversalGroup().then(if (beside) Modifier else Modifier.padding(horizontal = Space.Md.dp)),
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        DialogResizesForKeyboard()
        Surface(
            shape = AppShapes.Card,
            color = DatePickerDefaults.colors().containerColor,
            tonalElevation = DatePickerDefaults.TonalElevation,
        ) {
            val field = @Composable { m: Modifier ->
                Column(m.verticalScroll(rememberScrollState()).testTag("date-picker-scroll")) {
                    DatePicker(state, title = null, headline = null, showModeToggle = false)
                }
            }
            if (beside) {
                Row {
                    field(Modifier.width(DatePickerWidth))
                    Column(
                        Modifier.align(Alignment.Bottom).padding(end = Space.Md.dp, bottom = Space.Md.dp),
                        horizontalAlignment = Alignment.End,
                    ) {
                        dismiss()
                        confirm()
                    }
                }
            } else {
                Column(Modifier.widthIn(max = DatePickerWidth)) {
                    field(Modifier.weight(1f, fill = false))
                    Row(Modifier.align(Alignment.End).padding(end = Space.Md.dp, bottom = Space.Md.dp)) {
                        dismiss()
                        confirm()
                    }
                }
            }
        }
    }
}

/** The width of Material's date picker, whose month grid takes no less. */
private val DatePickerWidth = 360.dp

/** A [TimePicker] titled [title] in an [AppDialog]: OK closes through
 *  [onDismiss] and sends the picked hour and minute to [onConfirm]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppTimePickerDialog(
    title: String,
    initialHour: Int,
    initialMinute: Int,
    is24Hour: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
) {
    // The AM/PM toggle of Material 3 1.4, not the Expressive one that changes its shape.
    ComposeMaterial3Flags.isUpdatedTimepickerToggleEnabled = false
    val state = rememberTimePickerState(initialHour = initialHour, initialMinute = initialMinute, is24Hour = is24Hour)
    AppDialog(
        onDismiss = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm(state.hour, state.minute)
            }) { Text(stringResource(Res.string.log_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.main_cancel)) } },
        title = { Text(title) },
        text = {
            // AM and PM in the label style of their buttons, as in 1.4; 1.5 takes titleMedium.
            val type = MaterialTheme.typography
            MaterialTheme(typography = type.copy(titleMedium = type.labelLarge)) { TimePicker(state) }
        },
    )
}

/** A confirmation [AppDialog] (chrome §6): [title], an optional [body], a
 *  dismiss button ([dismissLabel]) and one confirm button in [confirmColor]
 *  (`DangerText` when destructive, else the button's own colour), disabled while
 *  not [confirmEnabled]. Each button runs exactly its own callback. */
@Composable
internal fun ConfirmDialog(
    title: String,
    body: String?,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmColor: Color = Color.Unspecified,
    confirmEnabled: Boolean = true,
    dismissLabel: String = stringResource(Res.string.main_cancel),
) {
    AppDialog(
        onDismiss = onDismiss,
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = confirmEnabled) { Text(confirmLabel, color = confirmColor) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismissLabel) } },
        title = { Text(title) },
        text = body?.let { { Text(it) } },
    )
}

/** The irreversible-clear confirmation (remove a plan or report, a hold
 *  resolution): a [ConfirmDialog] whose confirm closes it, then clears.
 *  [confirmColor] is `DangerText` unless the confirm is not destructive. */
@Composable
internal fun ClearConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = stringResource(Res.string.main_clear),
    confirmColor: Color = DangerText,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
) {
    ConfirmDialog(
        title = title,
        body = message,
        confirmLabel = confirmLabel,
        onDismiss = onDismiss,
        onConfirm = {
            onDismiss()
            onClear()
        },
        confirmColor = confirmColor,
    )
}

/** One ≥48dp key/value row (set detail facts, calculator results): the label
 *  muted at the start, the value at the end, Bold when [emphasis]. Each takes its
 *  own share of the line, so a large font scale wraps them in place rather than
 *  overlapping. One semantics node, read label then value. */
@Composable
internal fun KeyValueRow(label: String, value: String, emphasis: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ActionMinHeight)
            .padding(vertical = Space.Sm.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.Md.dp),
    ) {
        Text(label, color = OnBgMuted, style = Type.Body, modifier = Modifier.weight(1f))
        Text(
            value,
            color = OnBgBody,
            style = (if (emphasis) Type.BodyBold else Type.Body).merge(TabularFigures),
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/** The core's citation verbatim; "-" when blank. */
internal fun citationLabel(citation: String): String =
    citation.ifBlank { "-" }
