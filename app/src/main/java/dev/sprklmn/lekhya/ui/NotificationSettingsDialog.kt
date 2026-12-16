package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private const val WHAT_IT_DOES =
    "When a bank SMS about a completed payment arrives, Lekhya shows its own notification, like \"Spent ₹600.00 " +
        "at Neha\", and hides your SMS app's notification for that message. OTPs, offers, mandate requests and " +
        "anything else Lekhya did not read as a payment keep their normal notification. The SMS stays in your inbox."

/** The one-time offer on Home. */
@Composable
fun NotificationOffer(onTurnOn: () -> Unit, onNotNow: () -> Unit) {
    // The buttons reserve 48dp touch areas, so the panel and their row need 8dp less padding.
    Panel(Modifier.padding(top = 12.dp), radius = 16.dp, padding = PaddingValues(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LineIconTile(LekhyaIcons.Notifications)
            Column(Modifier.weight(1f)) {
                Text("Payment notifications", style = textStyle(15.0, FontWeight.Medium), color = Lekhya.Text)
                Text("“Spent ₹600.00 at Neha”, instead of the bank's SMS alert", style = textStyle(12.0), color = Lekhya.Text4)
            }
        }
        Row(Modifier.padding(top = 4.dp).align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Not now", onClick = onNotNow, style = PillStyle.OUTLINED)
            PillButton("Turn on", onClick = onTurnOn, style = PillStyle.ACCENT)
        }
    }
}

/** The on/off switch, and what each optional permission adds. Lekhya works fully with both declined. */
@Composable
fun NotificationSettingsDialog(
    state: NotificationState,
    onEnabledChange: (Boolean) -> Unit,
    onAllowNotifications: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        title = { Text("Payment notifications") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Notify me about each payment", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    LekhyaSwitch(state.enabled, onEnabledChange)
                }
                Text(WHAT_IT_DOES, style = MaterialTheme.typography.bodySmall)
                if (state.enabled) {
                    HorizontalDivider()
                    PermissionRow(
                        text = if (state.canPost) {
                            "Lekhya's notifications are allowed."
                        } else {
                            "Lekhya's notifications are off, so nothing is shown or hidden."
                        },
                        action = "Allow".takeIf { !state.canPost },
                        onAction = onAllowNotifications,
                    )
                    PermissionRow(
                        text = if (state.listenerAccess) {
                            "Notification access is on: the SMS app's notification is hidden."
                        } else {
                            "Without Notification access, the SMS app's notification stays as well. If Android " +
                                "says it is a restricted setting, open App info, tap ⋮ (top right) and choose " +
                                "\"Allow restricted settings\" first."
                        },
                        action = if (state.listenerAccess) "Settings" else "Allow",
                        onAction = onOpenNotificationAccess,
                    )
                    Text(
                        "Lekhya only looks at your SMS app's notifications, and nothing leaves the phone.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                }
            }
        },
    )
}

@Composable
private fun PermissionRow(text: String, action: String?, onAction: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
        if (action != null) TextButton(onClick = onAction) { Text(action) }
    }
}
