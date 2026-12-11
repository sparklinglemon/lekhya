package dev.sprklmn.lekhya.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Where the SMS permission request stands. */
enum class PermissionAsk {
    /** Not asked yet: explain, then ask. */
    NOT_ASKED,

    /** Denied once; Android will show the dialog again. */
    DENIED,

    /** Denied for good, or blocked as a restricted setting: only App info can turn it on. */
    BLOCKED,
}

@Composable
fun PermissionScreen(state: PermissionAsk, onAllow: () -> Unit, onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Text("Lekhya", style = MaterialTheme.typography.displaySmall)
        Text(
            "Lekhya adds up what you spend and receive each month from your bank's SMS alerts.",
            style = MaterialTheme.typography.titleMedium,
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("• It reads bank and card messages only. OTPs, offers and personal texts are skipped.")
                Text("• Everything stays on this phone. Lekhya has no internet access at all.")
                Text("• It reads every SMS already in the inbox on first launch, then catches new messages as they arrive.")
            }
        }
        when (state) {
            PermissionAsk.NOT_ASKED -> Unit
            PermissionAsk.DENIED -> Text(
                "Lekhya can't show anything without SMS access. You can allow it now, or later.",
                color = MaterialTheme.colorScheme.error,
            )
            PermissionAsk.BLOCKED -> Text(
                "SMS access is off. Open App info → Permissions → SMS and choose Allow. If the switch is greyed " +
                    "out, open App info, tap ⋮ (top right) and choose \"Allow restricted settings\" first.",
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (state == PermissionAsk.BLOCKED) {
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) { Text("Open App info") }
            OutlinedButton(onClick = onAllow, modifier = Modifier.fillMaxWidth()) { Text("Ask again") }
        } else {
            Button(onClick = onAllow, modifier = Modifier.fillMaxWidth()) { Text("Allow SMS access") }
        }
    }
}
