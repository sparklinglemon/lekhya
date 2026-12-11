package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The numbers beside the Organize rows; null while one is still worked out. */
data class SettingsCounts(val categories: Int?, val rules: Int?, val uncategorized: Int?, val recurring: Int? = null, val accounts: Int? = null)

/**
 * Settings, opened from ⋮: payment notifications and their two permissions, the category, recurring payment and
 * account screens with their counts, and the CSV export and Diagnostics.
 */
@Composable
fun SettingsScreen(
    notifications: NotificationState,
    counts: SettingsCounts,
    onNotificationsChange: (Boolean) -> Unit,
    onAllowNotifications: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpen: (Screen) -> Unit,
    onSaveCsv: () -> Unit,
    onShareCsv: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(containerColor = Lekhya.Page, contentWindowInsets = WindowInsets(0), topBar = { LekhyaTopBar("Settings", onBack = onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Panel {
                PanelRow(
                    "Payment notifications",
                    caption = "“Spent ₹600.00 at Neha”",
                    leading = { LineIconTile(LekhyaIcons.Notifications) },
                ) { LekhyaSwitch(notifications.enabled, onNotificationsChange) }
                if (notifications.enabled) {
                    PanelDivider()
                    PermissionLine(
                        "Lekhya notifications",
                        status = if (notifications.canPost) "Allowed" else "Allow",
                        action = !notifications.canPost,
                        onClick = onAllowNotifications,
                    )
                    PermissionLine(
                        "Hide the SMS app alert",
                        status = if (notifications.listenerAccess) "On" else "Allow",
                        action = !notifications.listenerAccess,
                        onClick = onOpenNotificationAccess,
                    )
                }
            }
            SectionLabel("Organize")
            Panel {
                OrganizeRow(LekhyaIcons.Category, "Categories", counts.categories, highlight = false) { onOpen(Screen.Categories) }
                PanelDivider()
                OrganizeRow(LekhyaIcons.Rule, "Auto-category rules", counts.rules, highlight = false) { onOpen(Screen.Rules) }
                PanelDivider()
                OrganizeRow(LekhyaIcons.Help, "Uncategorized payees", counts.uncategorized, highlight = true) { onOpen(Screen.Uncategorized) }
                PanelDivider()
                OrganizeRow(LekhyaIcons.Autorenew, "Recurring payments", counts.recurring, highlight = false) { onOpen(Screen.Recurring) }
                PanelDivider()
                OrganizeRow(LekhyaIcons.CreditCard, "Accounts", counts.accounts, highlight = false) { onOpen(Screen.Accounts) }
            }
            SectionLabel("Data")
            Panel {
                PanelRow("Save CSV", leading = { LineIconTile(LekhyaIcons.Download) }, onClick = onSaveCsv) { Chevron() }
                PanelDivider()
                PanelRow("Share CSV", leading = { LineIconTile(LekhyaIcons.Share) }, onClick = onShareCsv) { Chevron() }
                PanelDivider()
                PanelRow("Diagnostics", leading = { LineIconTile(LekhyaIcons.Troubleshoot) }, onClick = { onOpen(Screen.Debug) }) { Chevron() }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(LekhyaIcons.Lock, null, Modifier.size(16.dp), tint = Lekhya.Text4)
                Text("Everything stays on this phone", style = textStyle(12.5), color = Lekhya.Text4)
            }
        }
    }
}

/** One of the notification permissions, its state on the right; tappable when it needs allowing. */
@Composable
private fun PermissionLine(label: String, status: String, action: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 68.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = textStyle(13.5), color = Lekhya.Text2)
        Text(status, style = textStyle(13.0, FontWeight.SemiBold), color = if (action) Lekhya.Accent else Lekhya.Text4)
    }
}

/** A row of Organize with its count; a [highlight] count that is not zero is lavender, asking to be done. */
@Composable
private fun OrganizeRow(icon: ImageVector, label: String, count: Int?, highlight: Boolean, onClick: () -> Unit) {
    PanelRow(label, leading = { LineIconTile(icon) }, onClick = onClick) {
        if (count != null) {
            val on = highlight && count > 0
            Box(
                Modifier
                    .height(22.dp)
                    .widthIn(min = 22.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (on) Lekhya.Accent else Color.Transparent)
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(count.toString(), style = textStyle(12.5, FontWeight.SemiBold), color = if (on) Lekhya.OnAccent else Lekhya.Text4)
            }
        }
        Chevron()
    }
}
