package com.example.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.device.ElectronTouchAccessibilityService
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricInk
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioHairline

data class PermissionHubSnapshot(
    val accessibilityOn: Boolean,
    val microphoneOn: Boolean,
    val notificationsOn: Boolean,
    val overlayOn: Boolean,
    val contactsOn: Boolean,
    val phoneOn: Boolean
) {
    val grantedCount: Int
        get() = listOf(accessibilityOn, microphoneOn, notificationsOn, overlayOn, contactsOn, phoneOn).count { it }
    val totalCount: Int get() = 6

    companion object {
        fun read(context: Context): PermissionHubSnapshot {
            val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } else {
                NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
            return PermissionHubSnapshot(
                accessibilityOn = ElectronTouchAccessibilityService.isEnabled(context),
                microphoneOn = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
                notificationsOn = notifGranted,
                overlayOn = Settings.canDrawOverlays(context),
                contactsOn = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED,
                phoneOn = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            )
        }
    }
}

private data class PermissionCardModel(
    val id: String,
    val title: String,
    val reason: String,
    val granted: Boolean,
    val icon: ImageVector,
    val buttonLabel: String,
    val onClick: () -> Unit
)

/**
 * Full-screen Permissions modal launched from Phone Control Setup.
 * Shows live ON/OFF status, reason, and Settings/Grant action for:
 * Accessibility, Microphone, Notifications, Display over other apps, Contacts, and Phone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsHubModal(
    snapshot: PermissionHubSnapshot,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestContacts: () -> Unit,
    onRequestPhone: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val cards = listOf(
        PermissionCardModel(
            id = "accessibility",
            title = "Accessibility",
            reason = "Needed to scroll, tap visible text, type into non-password fields, and open apps via app-drawer fallback.",
            granted = snapshot.accessibilityOn,
            icon = Icons.Rounded.TouchApp,
            buttonLabel = if (snapshot.accessibilityOn) "Manage Settings" else "Open Settings",
            onClick = onOpenAccessibilitySettings
        ),
        PermissionCardModel(
            id = "microphone",
            title = "Microphone",
            reason = "Needed when you tap the floating mic or speak voice commands (never listens automatically).",
            granted = snapshot.microphoneOn,
            icon = Icons.Rounded.Mic,
            buttonLabel = if (snapshot.microphoneOn) "Open Settings" else "Allow / Settings",
            onClick = { if (snapshot.microphoneOn) onOpenAppSettings() else onRequestMicrophone() }
        ),
        PermissionCardModel(
            id = "notifications",
            title = "Notifications",
            reason = "Required for the foreground assistant notification with its Stop button.",
            granted = snapshot.notificationsOn,
            icon = Icons.Rounded.Notifications,
            buttonLabel = if (snapshot.notificationsOn) "Open Settings" else "Allow / Settings",
            onClick = { if (snapshot.notificationsOn) onOpenAppSettings() else onRequestNotifications() }
        ),
        PermissionCardModel(
            id = "overlay",
            title = "Display over other apps",
            reason = "Lets Electron show floating controls and the top-3 app picker cleanly over any screen.",
            granted = snapshot.overlayOn,
            icon = Icons.Rounded.Layers,
            buttonLabel = if (snapshot.overlayOn) "Manage Settings" else "Open Settings",
            onClick = onOpenOverlaySettings
        ),
        PermissionCardModel(
            id = "contacts",
            title = "Contacts",
            reason = "Used only to look up names for \"call <name>\" commands (always asks confirmation before dialing).",
            granted = snapshot.contactsOn,
            icon = Icons.Rounded.Contacts,
            buttonLabel = if (snapshot.contactsOn) "Open Settings" else "Allow / Settings",
            onClick = { if (snapshot.contactsOn) onOpenAppSettings() else onRequestContacts() }
        ),
        PermissionCardModel(
            id = "phone",
            title = "Phone",
            reason = "Used to place calls after you confirm \"call <name>\". Without it, Electron opens the dialer safely.",
            granted = snapshot.phoneOn,
            icon = Icons.Rounded.Call,
            buttonLabel = if (snapshot.phoneOn) "Open Settings" else "Allow / Settings",
            onClick = { if (snapshot.phoneOn) onOpenAppSettings() else onRequestPhone() }
        )
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        titleContentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("permissions_modal_back_button")
                        ) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Permissions",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(8.dp))
                            val badgeColor = if (snapshot.grantedCount == snapshot.totalCount) AgentEmerald else StudioAmber
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = badgeColor.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "${snapshot.grantedCount}/${snapshot.totalCount} ON",
                                    style = MonoBadgeStyle,
                                    color = badgeColor,
                                    modifier = Modifier
                                        .padding(horizontal = 8.dp, vertical = 3.dp)
                                        .testTag("permissions_summary_badge")
                                )
                            }
                        }
                    }
                )
            }
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(cards, key = { it.id }) { card ->
                    val statusColor = if (card.granted) AgentEmerald else StudioAmber
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(
                            1.dp,
                            if (card.granted) AgentEmerald.copy(alpha = 0.45f) else StudioHairline
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = card.icon,
                                        contentDescription = null,
                                        tint = statusColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Text(
                                        text = card.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = statusColor.copy(alpha = 0.16f)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(statusColor)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                        Text(
                                            text = if (card.granted) "ON" else "OFF",
                                            style = MonoBadgeStyle,
                                            color = statusColor
                                        )
                                    }
                                }
                            }

                            Text(
                                text = card.reason,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Button(
                                onClick = card.onClick,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (card.granted) MaterialTheme.colorScheme.surfaceContainer else ElectricCyan,
                                    contentColor = if (card.granted) MaterialTheme.colorScheme.onSurface else ElectricInk
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("permission_button_${card.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(card.buttonLabel, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                item(key = "battery_power") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, StudioAmber.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.BatteryChargingFull,
                                    contentDescription = null,
                                    tint = StudioAmber,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "Background Power (No Sleep)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = "Set Electron AI to Unrestricted / Don't optimize so Live Call and voice replies keep working cleanly when you leave the app.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = onOpenBatterySettings,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StudioAmber,
                                    contentColor = ElectricInk
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("permission_button_battery")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Open Battery Settings", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

fun openOverlaySettings(context: Context) {
    try {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (_: Exception) {
        openAppDetailsSettings(context)
    }
}

fun openAppDetailsSettings(context: Context) {
    try {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (_: Exception) {
    }
}

fun openBatteryOptimizationSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (_: Exception) {
        openAppDetailsSettings(context)
    }
}
