package app.milestone

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.ic_safety_warning_triangle
import app.milestone.resources.log_exact_alarm_allow
import app.milestone.resources.log_exact_alarm_caption
import app.milestone.resources.log_exact_alarm_dismiss
import app.milestone.resources.log_exact_alarm_short
import app.milestone.resources.log_rest_notifications_allow
import app.milestone.resources.log_rest_notifications_caption
import app.milestone.resources.log_rest_notifications_short
import app.milestone.resources.reminder_open_settings
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The set loop's notice about the rest-done alert ([RestAlarm.notice]), from the
 *  first rest that starts without a grant the alert needs. Folded to its short form, so
 *  that the next set keeps its room; a tap opens it with its actions. */
@Composable
internal fun RestAlarmNotice() {
    val ctx = currentPlatformContext()
    val notice by RestAlarm.notice.collectAsState()
    when (notice) {
        RestNotice.NotificationsOff -> NotificationsOffNotice(ctx)
        RestNotice.LateAlarm -> FoldedNotice(
            tag = "exact-alarm-notice",
            short = stringResource(Res.string.log_exact_alarm_short),
            caption = stringResource(Res.string.log_exact_alarm_caption),
            action = stringResource(Res.string.log_exact_alarm_allow),
            onDismiss = { RestAlarm.dismissNotice(ctx) },
        ) {
            RestAlarm.dismissNotice(ctx)
            RestAlarm.openExactAlarmSettings(ctx)
        }
        null -> Unit
    }
}

/** The action asks through the system prompt, or opens the settings once Android no
 *  longer shows it. The notice stays until notifications are allowed
 *  ([RestAlarm.recheckGrants]) or it is dismissed. */
@Composable
private fun NotificationsOffNotice(ctx: PlatformContext) {
    var blocked by remember { mutableStateOf(RestAlarm.notificationPromptBlocked(ctx)) }
    val ask = rememberNotificationPermissionRequest(ctx) {
        blocked = RestAlarm.notificationPromptBlocked(ctx)
        RestAlarm.recheckGrants(ctx)
    }
    FoldedNotice(
        tag = "notifications-notice",
        short = stringResource(Res.string.log_rest_notifications_short),
        caption = stringResource(Res.string.log_rest_notifications_caption),
        action = stringResource(if (blocked) Res.string.reminder_open_settings else Res.string.log_rest_notifications_allow),
        onDismiss = { RestAlarm.dismissNotice(ctx) },
    ) { if (blocked) openNotificationSettings(ctx) else ask() }
}

@Composable
private fun FoldedNotice(tag: String, short: String, caption: String, action: String, onDismiss: () -> Unit, onAction: () -> Unit) {
    // Not saved: landscape lays the notice out elsewhere, so a saved "open" would wait
    // there and bring the dialog back at a later rotation.
    var open by remember { mutableStateOf(false) }
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        // Without the room for its words the triangle stands alone and is spoken.
        val words = measurer.measure(short, Type.Caption).size.width +
            with(LocalDensity.current) { (IconSize.Tile + Space.Sm.dp + TextActionInset * 2).roundToPx() } <= constraints.maxWidth
        Row(
            Modifier
                .testTag(tag)
                .heightIn(min = ActionMinHeight)
                .widthIn(min = ActionMinHeight)
                .clip(AppShapes.Cell)
                .clickable(role = Role.Button) { open = true }
                .semantics { if (!words) contentDescription = short }
                .padding(horizontal = TextActionInset),
            horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(Res.drawable.ic_safety_warning_triangle),
                contentDescription = null,
                tint = LocalStatusColors.current.warnMark,
                modifier = Modifier.size(IconSize.Tile),
            )
            if (words) Text(short, color = OnBgBody, style = Type.Caption, maxLines = 1)
        }
    }
    if (open) {
        AppDialog(
            onDismiss = { open = false },
            title = { Text(short) },
            text = { Text(caption) },
            confirmButton = {
                TextButton(onClick = { open = false; onAction() }) { Text(action) }
            },
            dismissButton = {
                TextButton(onClick = { open = false; onDismiss() }) { Text(stringResource(Res.string.log_exact_alarm_dismiss)) }
            },
        )
    }
}
