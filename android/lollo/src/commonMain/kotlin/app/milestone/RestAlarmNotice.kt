package app.milestone

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.milestone.resources.Res
import app.milestone.resources.log_exact_alarm_allow
import app.milestone.resources.log_exact_alarm_caption
import app.milestone.resources.log_exact_alarm_dismiss
import app.milestone.resources.log_rest_notifications_allow
import app.milestone.resources.log_rest_notifications_caption
import app.milestone.resources.reminder_open_settings
import org.jetbrains.compose.resources.stringResource

/** The set loop's notice about the rest-done alert ([RestAlarm.notice]), from the
 *  first rest that starts without a grant the alert needs. */
@Composable
internal fun RestAlarmNotice() {
    val ctx = currentPlatformContext()
    val notice by RestAlarm.notice.collectAsState()
    when (notice) {
        RestNotice.NotificationsOff -> NotificationsOffNotice(ctx)
        RestNotice.LateAlarm -> NoticeRow(
            tag = "exact-alarm-notice",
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
    NoticeRow(
        tag = "notifications-notice",
        caption = stringResource(Res.string.log_rest_notifications_caption),
        action = stringResource(if (blocked) Res.string.reminder_open_settings else Res.string.log_rest_notifications_allow),
        onDismiss = { RestAlarm.dismissNotice(ctx) },
    ) { if (blocked) openNotificationSettings(ctx) else ask() }
}

@Composable
private fun NoticeRow(tag: String, caption: String, action: String, onDismiss: () -> Unit, onAction: () -> Unit) {
    // The actions reach up into the caption with their touch height, not their labels.
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(-Space.Md.dp)) {
        InlineNotice(caption)
        Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(Space.Sm.dp)) {
            TextAction(stringResource(Res.string.log_exact_alarm_dismiss), onClick = onDismiss)
            TextAction(action, onClick = onAction)
        }
    }
}
