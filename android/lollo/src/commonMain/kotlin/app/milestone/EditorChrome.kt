package app.milestone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.ic_ui_close
import app.milestone.resources.log_discard_confirm
import app.milestone.resources.log_discard_title
import app.milestone.resources.log_future_clamped
import app.milestone.resources.log_keep_editing
import app.milestone.resources.log_logged
import app.milestone.resources.log_logged_at
import app.milestone.resources.log_logged_change_cd
import app.milestone.resources.log_today
import app.milestone.resources.main_close
import app.milestone.resources.main_save
import kotlin.random.Random
import kotlin.time.Instant
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** True under a host that pins the editors' primary action to a bottom bar and
 *  lets the editor scroll its own body (the Log and History edit sheets). A host
 *  that scrolls the whole editor itself leaves it false: nesting the editor's
 *  scroll inside a scrolling host would measure it at infinite height. */
internal val LocalEditorPinnedActions = staticCompositionLocalOf { false }

/** Minimum gap between two committed loop saves. A chalky or gloved double tap
 *  lands well inside it; a real next set (after its rest) never does. */
internal const val LoopRepeatGuardMs = 800L

/** Whether a loop Save tapped at [nowMillis] is a new set rather than a repeat
 *  tap of the save committed at [lastCommitMillis]. A clock that stepped back
 *  never blocks saving. */
internal fun loopSaveAccepted(lastCommitMillis: Long?, nowMillis: Long): Boolean {
    if (lastCommitMillis == null) return true
    val gap = nowMillis - lastCommitMillis
    return gap < 0 || gap >= LoopRepeatGuardMs
}

/**
 * Editor shell shared by the log editors. Under a pinning host (the Log sheet,
 * see [LocalEditorPinnedActions]) it is a close · title row, the form scrolling
 * in between, and a full-width primary action pinned to the bottom in thumb
 * reach, labelled with what it does ("Log set 2 of 4"); [bottomExtra] (the loop's
 * effort row) sits right above it. Under a host that scrolls the editor itself the
 * same full-width action ends the form, so Save never moves to the header. A
 * dirty editor's close asks "Discard this entry?" first (05-log §3).
 */
@Composable
fun EditorScaffold(
    // Null when the form names itself (the set loop's exercise).
    title: String?,
    dirty: Boolean,
    saveEnabled: Boolean,
    onClose: () -> Unit,
    onSave: () -> Unit,
    // Gym-floor loop (NEW set): the sheet stays open after Save so the next set is
    // one tap away. A repeat tap within [LoopRepeatGuardMs] of a commit is
    // swallowed (a double tap must log ONE set). The closing path (EDIT / dismiss)
    // latches after its single commit instead.
    keepOpenAfterSave: Boolean = false,
    // What the primary action does; "Save" when null.
    actionLabel: String? = null,
    // A safety commit ("Report pain"): danger fill, and the button never looks
    // blocked (HARD RULE 3); the latch still swallows re-taps.
    danger: Boolean = false,
    bottomExtra: @Composable ColumnScope.() -> Unit = {},
    // An editor with an in-form keypad (set, run): on a landscape window
    // ([WindowLayout.sideControls]) its keypad, [bottomExtra] and the primary
    // action stand in a column beside the form instead of under it, so a short
    // window never scrolls the keypad or Save away.
    controlsBeside: Boolean = false,
    // The host sheet must refuse a swipe or scrim tap (a set loop in progress).
    locksSheet: Boolean = false,
    // The editor takes the whole height of its sheet and keeps it, so nothing that
    // comes or goes changes the sheet: [lead] stays at the top, the form at the bottom.
    fillsSheet: Boolean = false,
    // A text action at the end of the title row.
    titleAction: (@Composable () -> Unit)? = null,
    // What stands between the close button and [titleAction].
    titleNotice: (@Composable () -> Unit)? = null,
    // One line under the title.
    intro: String? = null,
    // The gap between the questions of the form.
    formSpacing: Dp = Space.Lg.dp,
    // What stands over the form, or beside it above the controls ([controlsBeside]).
    lead: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val guard = LocalEditorGuard.current
    DisposableEffect(guard, dirty, locksSheet, fillsSheet) {
        guard?.report(dirty, locksSheet, fillsSheet)
        onDispose { guard?.release() }
    }
    HoldsUnsavedInput(dirty || locksSheet)
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    // In-flight latch for the closing path: the host's Save callback is
    // `{ ev -> onEvent(ev); onDismiss() }`, and the sheet takes ~300 ms to hide. A
    // second tap in that window would log a second fresh entry_id (a plain
    // `remember`, so it resets when a new editor is mounted).
    var submitted by remember { mutableStateOf(false) }
    var lastCommitAt by remember { mutableStateOf<Long?>(null) }
    val label = actionLabel ?: stringResource(Res.string.main_save)
    val enabled = saveEnabled && (danger || !submitted)
    val commit: () -> Unit = {
        if (keepOpenAfterSave) {
            val now = AppClock.nowMillis()
            if (saveEnabled && loopSaveAccepted(lastCommitAt, now)) {
                lastCommitAt = now
                onSave()
            }
        } else if (!submitted) {
            submitted = true
            onSave()
        }
    }
    val requestClose: () -> Unit = { if (dirty) confirmDiscard = true else onClose() }
    val primary: @Composable () -> Unit = {
        PrimaryButton(
            label,
            commit,
            Modifier.fillMaxWidth().then(if (enabled) Modifier.pressesIn() else Modifier).testTag("editor-primary"),
            enabled = enabled,
            minHeight = LargeControlHeight,
            danger = danger,
        )
    }
    // System Back is the close button: inside the host sheet or dialog, so the
    // discard confirm opens OVER the editor and "Keep editing" really keeps it.
    // A host that scrolls the editor itself keeps its own Back while clean.
    BackHandler(enabled = LocalEditorPinnedActions.current || dirty) { requestClose() }
    if (LocalEditorPinnedActions.current && controlsBeside && LocalWindowLayout.current.sideControls) {
        SideControlsEditor(title, intro, requestClose, titleAction, titleNotice, formSpacing, lead, bottomExtra, primary, content)
    } else if (LocalEditorPinnedActions.current) {
        Column(modifier = Modifier.fillMaxWidth().then(if (fillsSheet) Modifier.fillMaxHeight() else Modifier)) {
            EditorCloseRow(requestClose, titleAction, titleNotice)
            val scroll = rememberScrollState()
            BoxWithConstraints(modifier = Modifier.weight(1f, fill = fillsSheet).fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        .heightIn(min = if (fillsSheet) maxHeight else 0.dp)
                        .padding(top = Space.Sm.dp, bottom = if (fillsSheet) Space.Sm.dp else Space.Lg.dp),
                    verticalArrangement = if (fillsSheet && title == null) SpreadApart else Arrangement.spacedBy(formSpacing),
                ) {
                    if (title != null) EditorHead(title, intro, formSpacing)
                    if (fillsSheet && lead != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) { lead() }
                        Column(verticalArrangement = Arrangement.spacedBy(Space.Md.dp)) { content() }
                    } else {
                        lead?.invoke(this)
                        content()
                    }
                }
                if (scroll.canScrollForward) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(Space.Lg.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, BgSunken))),
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(top = Space.Md.dp),
                verticalArrangement = Arrangement.spacedBy(Space.Md.dp),
            ) {
                bottomExtra()
                primary()
            }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(formSpacing),
        ) {
            EditorCloseRow(requestClose, titleAction, titleNotice)
            if (title != null) EditorHead(title, intro, formSpacing)
            lead?.invoke(this)
            content()
            bottomExtra()
            primary()
        }
    }
    if (confirmDiscard) {
        DiscardEntryDialog(onKeepEditing = { confirmDiscard = false }) {
            confirmDiscard = false
            onClose()
        }
    }
}

/** The title over a form, [Space.Lg] above its first question whatever [formSpacing] is. */
@Composable
private fun EditorHead(title: String, intro: String?, formSpacing: Dp) {
    Box(Modifier.padding(bottom = (Space.Lg.dp - formSpacing).coerceAtLeast(0.dp))) { ScreenHead(title, intro) }
}

/** The free height goes between the children, never less than the form's own gap. */
private val SpreadApart = object : Arrangement.Vertical {
    override val spacing get() = Space.Md.dp

    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        with(Arrangement.SpaceBetween) { arrange(totalSize, sizes, outPositions) }
    }
}

/**
 * [EditorScaffold] on a landscape window: the close · title row and the form
 * scroll in the start column; the end column holds the keypad the form opens
 * ([KeypadPanel] docks it there through [LocalKeypadDock]), [bottomExtra] and
 * the primary action, bottom-aligned in thumb reach. A short window (a phone in
 * landscape) has the height for the keypad and Save or for the extras and Save,
 * not all three: there the extras give way while a keypad is open, and the
 * keypad's Done brings them back. A [lead] stands over the controls and gives way the
 * same way; it is what scrolls there, so the extras stay on screen. TalkBack reads the
 * form first, then the controls.
 */
@Composable
private fun SideControlsEditor(
    title: String?,
    intro: String?,
    requestClose: () -> Unit,
    titleAction: (@Composable () -> Unit)?,
    titleNotice: (@Composable () -> Unit)?,
    formSpacing: Dp,
    lead: (@Composable ColumnScope.() -> Unit)?,
    bottomExtra: @Composable ColumnScope.() -> Unit,
    primary: @Composable () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dock = remember { SlotDock() }
    Row(
        modifier = Modifier.fillMaxWidth().fillMaxHeight().testTag("editor-side-by-side"),
        horizontalArrangement = Arrangement.spacedBy(Space.Lg.dp),
    ) {
        Column(Modifier.weight(1f).fillMaxHeight().traversalGroup()) {
            EditorCloseRow(requestClose, titleAction, titleNotice)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(top = Space.Sm.dp, bottom = Space.Lg.dp),
                verticalArrangement = Arrangement.spacedBy(formSpacing),
            ) {
                if (title != null) EditorHead(title, intro, formSpacing)
                CompositionLocalProvider(LocalKeypadDock provides dock) { content() }
            }
        }
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight().padding(top = Space.Md.dp).traversalGroup(),
            verticalArrangement = Arrangement.spacedBy(Space.Md.dp),
        ) {
            val showExtras = dock.content == null || !LocalWindowLayout.current.shortHeight
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = if (lead != null && showExtras) Alignment.TopCenter else Alignment.BottomCenter) {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Space.Md.dp),
                ) {
                    if (showExtras) lead?.invoke(this)
                    dock.content?.invoke()
                    if (showExtras && lead == null) bottomExtra()
                }
            }
            if (showExtras && lead != null) bottomExtra()
            primary()
        }
    }
}

/** "Discard this entry?" over a dirty editor: Discard (danger text) drops the
 *  entry via [onDiscard]; Keep editing, Back or an outside tap ([onKeepEditing])
 *  return to it. */
@Composable
internal fun DiscardEntryDialog(onKeepEditing: () -> Unit, onDiscard: () -> Unit) =
    ConfirmDialog(
        title = stringResource(Res.string.log_discard_title),
        body = null,
        confirmLabel = stringResource(Res.string.log_discard_confirm),
        onDismiss = onKeepEditing,
        onConfirm = onDiscard,
        confirmColor = DangerText,
        dismissLabel = stringResource(Res.string.log_keep_editing),
    )

/**
 * What an editor host guards, as its [EditorScaffold] reports it: unsaved edits
 * ([dirty]), a set loop the host must not let go of ([locked]), and an editor that
 * takes the sheet's whole height ([fills]). All clear when the editor leaves.
 */
@Stable
internal class EditorGuard {
    var dirty by mutableStateOf(false)
        private set
    var locked by mutableStateOf(false)
        private set
    var fills by mutableStateOf(false)
        private set

    fun report(dirty: Boolean, locked: Boolean, fills: Boolean = false) {
        this.dirty = dirty
        this.locked = locked
        this.fills = fills
    }

    fun release() = report(dirty = false, locked = false)
}

/** The [EditorGuard] of the sheet or dialog an editor sits in; null outside one. */
internal val LocalEditorGuard = staticCompositionLocalOf<EditorGuard?> { null }

/**
 * The unsaved input of one full screen, wherever on it the form sits (a sheet, a
 * dialog in a sheet, a tab): each form reports through [HoldsUnsavedInput], and
 * whatever would replace the screen's content asks [present] first. A form that
 * leaves because another full screen [covered] this one still counts: its fields wait
 * in the saved state. Saved itself, so a request that arrives with a restored process
 * finds the answer before the restored form is composed.
 */
@Stable
internal class UnsavedInput(held: List<Long> = emptyList(), private val covered: () -> Boolean = { false }) {
    private val held = held.toMutableStateList()

    val present: Boolean get() = held.isNotEmpty()

    fun report(form: Long, unsaved: Boolean) {
        held -= form
        if (unsaved) held += form
    }

    fun left(form: Long) {
        if (!covered()) held -= form
    }

    companion object {
        fun saver(covered: () -> Boolean): Saver<UnsavedInput, Any> =
            listSaver(save = { it.held.toList() }, restore = { UnsavedInput(it, covered) })
    }
}

/** The [UnsavedInput] of the full screen a form is on; null outside the app's root. */
internal val LocalUnsavedInput = staticCompositionLocalOf<UnsavedInput?> { null }

/** Reports this form's input to the screen's [UnsavedInput] while it is [unsaved]. */
@Composable
internal fun HoldsUnsavedInput(unsaved: Boolean) {
    val input = LocalUnsavedInput.current ?: return
    val form = rememberSaveable { Random.nextLong() }
    DisposableEffect(input, form, unsaved) {
        input.report(form, unsaved)
        onDispose { input.left(form) }
    }
}

/**
 * When the entry in an editor happened: the time the user [picked] (or the editor was
 * opened for), else the moment [sec] is read. A sheet can stay open overnight, so a
 * save reads it then and never keeps the time the sheet opened.
 */
@Stable
internal class EntryTime(picked: Long?) {
    var picked by mutableStateOf(picked)

    val sec: Long get() = picked ?: AppClock.nowSec()

    /** A day other than today was picked. */
    val otherDay: Boolean
        get() = picked.let { it != null && localDayStartSec(it) != localDayStartSec(AppClock.nowSec()) }
}

/** An [EntryTime] kept across recreation, starting at [initial] (null = the time of the save). */
@Composable
internal fun rememberEntryTime(initial: () -> Long? = { null }): EntryTime =
    rememberSaveable(saver = listSaver(save = { listOf(it.picked) }, restore = { EntryTime(it.single()) })) { EntryTime(initial()) }

/**
 * The bottom sheet that hosts editors (the Log sheet, History's edit sheet):
 * fully expanded, growing with the keyboard (the exercise search is the one
 * IME-summoning field), and guarding its editor through an [EditorGuard]. A locked
 * set loop refuses to be swiped or scrim-tapped away; a dirty editor blocks the
 * swipe and raises "Discard this entry?" instead, the sheet staying visible
 * under the dialog so "Keep editing" leaves it in place. [content] gets the
 * animated close for after a save; [onClosed] runs once the sheet is gone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorSheet(
    onClosed: () -> Unit,
    content: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val guard = remember { EditorGuard() }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    // The editor may report itself locked again while the sheet closes (a save settles
    // its state): a close under way goes through.
    var closing by remember { mutableStateOf(false) }
    val touch = remember { SheetTouch() }
    val sheetState = rememberExpandedSheetState { target ->
        when {
            target != SheetValue.Hidden || closing -> true
            guard.locked -> false
            guard.dirty -> {
                // Material asks while the finger still drags, too: the dialog waits
                // for the release.
                if (!touch.pressed) confirmDiscard = true
                false
            }
            else -> true
        }
    }
    val scope = rememberCoroutineScope()
    val close: () -> Unit = {
        guard.release()
        closing = true
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            closing = false
            if (!sheetState.isVisible) onClosed()
        }
    }
    // The guards above already kept a dirty or locked sheet up; by the time this
    // fires the hide is committed, so it only finishes the close.
    AppSheet(
        onDismiss = { guard.release(); onClosed() },
        sheetState = sheetState,
        touch = touch,
        sheetGesturesEnabled = !guard.locked,
        handle = !guard.fills,
    ) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding()) {
            Column(Modifier.weight(1f, fill = false)) {
                CompositionLocalProvider(LocalEditorGuard provides guard) { content(close) }
            }
            // The sheet is its own window: a set loop's failed save is reported here,
            // not under the sheet. A closing sheet leaves its messages to the screen.
            if (!closing) UiMessageHost(Modifier.fillMaxWidth())
        }
    }
    if (confirmDiscard) {
        DiscardEntryDialog(onKeepEditing = { confirmDiscard = false }) {
            confirmDiscard = false
            guard.release()
            onClosed()
        }
    }
}

/** An editor's top row: `ui-close`, an optional [notice] and an optional text [action] at
 *  the end. The title heads the form under it. */
@Composable
private fun EditorCloseRow(onClose: () -> Unit, action: (@Composable () -> Unit)?, notice: (@Composable () -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = ActionMinHeight),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                // The cross, not its touch target, starts at the content edge.
                .offset(x = -(ActionMinHeight - IconSize.Control) / 2)
                .size(ActionMinHeight)
                .clip(AppShapes.Pill)
                .clickable(role = Role.Button, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(Res.drawable.ic_ui_close),
                contentDescription = stringResource(Res.string.main_close),
                tint = OnBgBody,
                modifier = Modifier.size(IconSize.Control),
            )
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { notice?.invoke() }
        action?.invoke()
    }
}

/**
 * Backdating chip for every log editor ("Today · 14:32"), defaulting to now: a
 * date picker (no future dates), then a time picker with [withTime]; the result
 * is clamped to now. A date-only editor keeps the current time of day.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ObservedAtRow(
    epochSec: Long,
    withTime: Boolean,
    onChange: (Long) -> Unit,
) {
    // Device 12/24-hour preference (needs a Context) drives both the chip's rendered
    // time and the Material 3 time picker below, so the input and the label always agree.
    val use24h = is24HourClock(currentPlatformContext())
    var showDate by rememberSaveable { mutableStateOf(false) }
    var showTime by rememberSaveable { mutableStateOf(false) }
    var pendingDayUtcMillis by rememberSaveable { mutableStateOf<Long?>(null) }
    // The stamp a future pick was clamped to, so the row can say so instead of
    // silently moving it; a stamp set from outside (the next set) hides the note.
    var clampedTo by rememberSaveable { mutableStateOf<Long?>(null) }
    fun commit(dayMillis: Long, hour: Int, minute: Int) {
        val raw = localInstantSeconds(dayMillis, hour, minute)
        val now = AppClock.nowSec()
        clampedTo = if (raw > now) now else null
        onChange(minOf(raw, now))
    }

    Column(verticalArrangement = Arrangement.spacedBy(Space.Xs.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(Res.string.log_logged), color = OnBgBody, style = Type.Body)
            val todayLabel = stringResource(Res.string.log_today)
            val dayStart = localDayStartSec(AppClock.nowSec())
            val shown = remember(epochSec, withTime, use24h, todayLabel, dayStart) {
                formatObservedAt(epochSec, withTime, use24h, todayLabel)
            }
            val changeLabel = stringResource(Res.string.log_logged_change_cd)
            Text(
                shown,
                color = OnBgBody,
                style = Type.Body.merge(TabularFigures),
                modifier = Modifier
                    .heightIn(min = ActionMinHeight)
                    .clip(AppShapes.Action)
                    .background(ChoiceCellFill)
                    .clickable(role = Role.Button, onClickLabel = changeLabel) { showDate = true }
                    .wrapContentHeight(Alignment.CenterVertically)
                    .padding(horizontal = Space.Card.dp, vertical = Space.Md.dp),
            )
        }
        // Always-composed slot of a line: empty until a future pick is clamped, so
        // surfacing the clamp doesn't re-measure the sheet mid-edit. It wraps where a
        // large font leaves too little room for the line.
        Text(
            if (clampedTo == epochSec) stringResource(Res.string.log_future_clamped) else "",
            color = OnBgMuted,
            style = Type.Caption,
            minLines = 1,
        )
    }

    if (showDate) {
        val state = rememberDatePickerState(
            // Material 3 DatePicker reads the initial millis as a UTC-midnight day, but
            // epochSec is a local instant: near midnight in a UTC+ zone the raw
            // value lands on the previous UTC day and highlights the wrong cell.
            // Shift by the local offset so the highlighted day matches local time.
            initialSelectedDateMillis = (epochSec * 1000L).let {
                it + TimeZone.currentSystemDefault().offsetAt(Instant.fromEpochMilliseconds(it)).totalSeconds * 1000L
            },
            selectableDates = object : SelectableDates {
                // Future dates blocked: DatePicker days are UTC-midnight stamps of
                // the picked calendar date, so the last selectable one is today's
                // local date at UTC midnight.
                override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                    utcTimeMillis <= latestSelectableDayUtcMillis(AppClock.nowMillis())

                override fun isSelectableYear(year: Int): Boolean =
                    year <= Instant.fromEpochMilliseconds(AppClock.nowMillis()).toLocalDateTime(TimeZone.currentSystemDefault()).year
            },
        )
        AppDatePickerDialog(state, onDismiss = { showDate = false }, onConfirm = {
            val sel = state.selectedDateMillis
            showDate = false
            if (sel != null) {
                if (withTime) {
                    pendingDayUtcMillis = sel
                    showTime = true
                } else {
                    val cur = Instant.fromEpochSeconds(epochSec).toLocalDateTime(TimeZone.currentSystemDefault())
                    commit(sel, cur.hour, cur.minute)
                }
            }
        })
    }

    if (showTime) {
        val cur = Instant.fromEpochSeconds(epochSec).toLocalDateTime(TimeZone.currentSystemDefault())
        AppTimePickerDialog(
            title = stringResource(Res.string.log_logged_at),
            initialHour = cur.hour,
            initialMinute = cur.minute,
            is24Hour = use24h,
            onDismiss = { showTime = false },
        ) { hour, minute -> pendingDayUtcMillis?.let { day -> commit(day, hour, minute) } }
    }
}

/** The DatePicker stamp (UTC midnight) of today's LOCAL calendar date at
 *  [nowMillis]: the latest day a log may be dated. */
internal fun latestSelectableDayUtcMillis(nowMillis: Long, zone: TimeZone = TimeZone.currentSystemDefault()): Long =
    Instant.fromEpochMilliseconds(nowMillis).toLocalDateTime(zone).date
        .atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()

/** "Today · 14:32" / "15 Jul · 09:10" / date-only variants for the chip. The date
 *  uses the locale's day/month order ([localizedDayFormatter]) and the time the
 *  device 12/24-hour setting ([use24h], resolved from the Context by the caller). */
private fun formatObservedAt(epochSec: Long, withTime: Boolean, use24h: Boolean, todayLabel: String): String {
    val zone = TimeZone.currentSystemDefault()
    val then = Instant.fromEpochSeconds(epochSec).toLocalDateTime(zone)
    val today = Instant.fromEpochMilliseconds(AppClock.nowMillis()).toLocalDateTime(zone).date
    val day = if (then.date == today) todayLabel else localizedDayFormatter("MMMd").format(then)
    if (!withTime) return day
    return "$day · ${localizedDayFormatter(if (use24h) "Hmm" else "hmm").format(then)}"
}

/** A quiet disclosure row ("More", "More details"): an Accent label with the
 *  shared row chevron, turned down while [expanded]. A whole-row target,
 *  announced as expanded / collapsed. The caller renders the folded content. */
@Composable
internal fun ExpandRow(label: String, expanded: Boolean, onToggle: () -> Unit) =
    ChevronRow(onToggle, Modifier.clip(AppShapes.Cell), expanded, spacing = Space.Sm.dp) {
        Text(label, color = Accent, style = Type.BodyBold)
    }
