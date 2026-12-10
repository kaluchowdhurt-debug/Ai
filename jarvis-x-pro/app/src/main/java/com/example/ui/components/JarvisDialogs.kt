package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.device.AgentToolAction
import com.example.device.AutonomousActionEngine
import com.example.device.CommunicationAccounts
import com.example.device.VoiceController

@Composable
internal fun JarvisReviewDialog(actions: List<AgentToolAction>, onDecision: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onDecision(false) },
        title = { Text("Confirm actions") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                actions.forEachIndexed { index, action ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("${index + 1}. ${action.label}", style = MaterialTheme.typography.titleSmall)
                        when (action.tool) {
                            "email.send" -> Text(if (CommunicationAccounts.gmailToken.isNotBlank()) "Sender · Gmail API" else "Sender · Android email app")
                            "whatsapp.send" -> Text(if (CommunicationAccounts.whatsAppToken.isNotBlank()) "Sender · WhatsApp Cloud" else "Sender · WhatsApp app")
                        }
                        for ((key, value) in action.params) {
                            val field = when (key) {
                                "recipient" -> "To"
                                "overwrite" -> "Overwrite existing file"
                                else -> key.replaceFirstChar(Char::uppercaseChar)
                            }
                            Text("$field · $value", style = MaterialTheme.typography.bodyMedium)
                        }
                        if (AutonomousActionEngine.requiresApproval(action) && action.params.isEmpty()) {
                            Text("Uses the active Android app.", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onDecision(true) },
                modifier = Modifier.testTag("jarvis_approve_actions")
            ) { Text("Run actions") }
        },
        dismissButton = { TextButton(onClick = { onDecision(false) }) { Text("Cancel") } }
    )
}

@Composable
internal fun JarvisConnectionsDialog(voice: VoiceController, onDismiss: () -> Unit) {
    // Credentials stay out of saved instance state and are never included in voice or chat input.
    var gmail by remember { mutableStateOf("") }
    var sender by remember { mutableStateOf(CommunicationAccounts.whatsAppSender) }
    var whatsapp by remember { mutableStateOf("") }
    var language by remember { mutableStateOf(voice.recognitionLanguage) }
    val languages = linkedMapOf("auto" to "Automatic", "en-IN" to "English", "hi-IN" to "Hindi / Hinglish", "bn-IN" to "Bengali")
    val cleanSender = sender.trim()
    val validSender = cleanSender.matches(Regex("[0-9]{5,30}"))
    val validTokens = listOf(gmail, whatsapp).all { token ->
        token.isBlank() || token.trim().matches(Regex("[!-~]{12,4096}"))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Voice and sending accounts") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Speech recognition language")
                for ((tag, name) in languages) {
                    TextButton(onClick = { language = tag }) { Text(if (language == tag) "✓ $name" else name) }
                }
                Text("Automatic language switching uses a compatible Android 14 or newer recognizer.")
                Text("Enter a provider token to send directly after approval. Tokens expire or clear when the app process ends.")
                OutlinedTextField(gmail, { gmail = it }, singleLine = true,
                    label = { Text("Gmail OAuth token") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth())
                if (CommunicationAccounts.gmailToken.isNotBlank()) Text("A Gmail token is already configured for this session.")
                OutlinedTextField(sender, { sender = it }, singleLine = true,
                    label = { Text("WhatsApp phone number ID") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(whatsapp, { whatsapp = it }, singleLine = true,
                    label = { Text("WhatsApp Cloud token") }, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth())
                if (CommunicationAccounts.whatsAppToken.isNotBlank()) Text("A WhatsApp token is already configured for this session.")
                if (!validTokens || whatsapp.isNotBlank() && !validSender) Text("Check the token format and WhatsApp phone number ID.")
                TextButton(onClick = {
                    CommunicationAccounts.configure("", "", "")
                    onDismiss()
                }) { Text("Clear account tokens") }
            }
        },
        confirmButton = {
            TextButton(enabled = validTokens && (whatsapp.isBlank() || validSender), onClick = {
                voice.recognitionLanguage = language
                CommunicationAccounts.configure(
                    gmail.trim().ifBlank { CommunicationAccounts.gmailToken },
                    (if (whatsapp.isBlank()) CommunicationAccounts.whatsAppSender else cleanSender),
                    whatsapp.trim().ifBlank { CommunicationAccounts.whatsAppToken }
                )
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
