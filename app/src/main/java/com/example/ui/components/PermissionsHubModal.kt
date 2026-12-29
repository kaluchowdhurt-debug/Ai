package com.example.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.example.device.SystemControlEngine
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
    val phoneOn: Boolean,
    val deviceAdminOn: Boolean = false,
    val batteryUnrestrictedOn: Boolean = false,
    val writeSettingsOn: Boolean = false,
    val dndPolicyOn: Boolean = false,
    val usageAccessOn: Boolean = false,
    val bluetoothConnectOn: Boolean = false,
    val bluetoothStatusText: String = "",
    val foregroundAppText: String = "",
    val dndActiveNow: Boolean = false
) {
    val coreGrantedCount: Int
        get() = listOf(accessibilityOn, microphoneOn, notificationsOn, overlayOn, contactsOn, phoneOn).count { it }
    val coreTotalCount: Int get() = 6

    val powerGrantedCount: Int
        get() = listOf(deviceAdminOn, batteryUnrestrictedOn).count { it }
    val powerTotalCount: Int get() = 2

    val systemGrantedCount: Int
        get() = listOf(writeSettingsOn, dndPolicyOn, usageAccessOn, bluetoothConnectOn).count { it }
    val systemTotalCount: Int get() = 4

    val grantedCount: Int
        get() = coreGrantedCount + powerGrantedCount + systemGrantedCount
    val totalCount: Int get() = 12

    companion object {
        fun read(context: Context): PermissionHubSnapshot {
            val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } else {
                NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
            val usageOn = SystemControlEngine.hasUsageAccess(context)
            val btOn = SystemControlEngine.hasBluetoothConnect(context)
            val dndPolicy = SystemControlEngine.hasNotificationPolicyAccess(context)
            return PermissionHubSnapshot(
                accessibilityOn = ElectronTouchAccessibilityService.isEnabled(context),
                microphoneOn = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
                notificationsOn = notifGranted,
                overlayOn = Settings.canDrawOverlays(context),
                contactsOn = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED,
                phoneOn = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED,
                deviceAdminOn = SystemControlEngine.isDeviceAdminActive(context),
                batteryUnrestrictedOn = SystemControlEngine.isIgnoringBatteryOptimizations(context),
                writeSettingsOn = SystemControlEngine.canWriteSystemSettings(context),
                dndPolicyOn = dndPolicy,
                usageAccessOn = usageOn,
                bluetoothConnectOn = btOn,
                bluetoothStatusText = if (btOn) SystemControlEngine.getBluetoothAudioStatus(context) else "Permission OFF",
                foregroundAppText = if (usageOn) SystemControlEngine.getForegroundAppPackage(context) else "",
                dndActiveNow = if (dndPolicy) SystemControlEngine.isDndActive(context) else false
            )
        }
    }
}

private data class QuickActionChip(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val onClick: () -> Unit
)

private data class PermissionCardModel(
    val id: String,
    val title: String,
    val reason: String,
    val liveDetail: String? = null,
    val granted: Boolean,
    val icon: ImageVector,
    val buttonLabel: String,
    val quickActions: List<QuickActionChip> = emptyList(),
    val onClick: () -> Unit
)

/**
 * Full-screen all-in-one Android System Access & Permissions Hub (12 live-checked controls).
 * Organized into 3 clear groups:
 * 1. Core Assistant & Overlay (6)
 * 2. Device & Power Control (2)
 * 3. System, Privacy & Audio (4)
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
    onOpenDeviceAdminSettings: () -> Unit = {},
    onOpenBatterySettings: () -> Unit = {},
    onOpenWriteSettings: () -> Unit = {},
    onOpenDndPolicySettings: () -> Unit = {},
    onOpenUsageAccessSettings: () -> Unit = {},
    onRequestBluetooth: () -> Unit = {},
    onOpenAppSettings: () -> Unit,
    onRefresh: () -> Unit = {},
    onTestLockNow: () -> Unit = {},
    onTestPowerMenu: () -> Unit = {},
    onTestDndMode: (String) -> Unit = {},
    onTestBrightness50: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val progress by animateFloatAsState(
        targetValue = (snapshot.grantedCount.toFloat() / snapshot.totalCount.toFloat()).coerceIn(0f, 1f),
        animationSpec = spring(stiffness = 300f),
        label = "perm_progress"
    )

    val coreCards = listOf(
        PermissionCardModel(
            id = "accessibility",
            title = "Accessibility",
            reason = "Needed to scroll, tap visible text, type into external non-password fields, open apps via app drawer, and open Power Menu.",
            granted = snapshot.accessibilityOn,
            icon = Icons.Rounded.TouchApp,
            buttonLabel = if (snapshot.accessibilityOn) "Manage Settings" else "Open Settings",
            onClick = onOpenAccessibilitySettings
        ),
        PermissionCardModel(
            id = "microphone",
            title = "Microphone",
            reason = "Needed when you tap the floating mic or speak voice commands (never listens silently in the background).",
            granted = snapshot.microphoneOn,
            icon = Icons.Rounded.Mic,
            buttonLabel = if (snapshot.microphoneOn) "Open Settings" else "Allow / Settings",
            onClick = { if (snapshot.microphoneOn) onOpenAppSettings() else onRequestMicrophone() }
        ),
        PermissionCardModel(
            id = "notifications",
            title = "Notifications",
            reason = "Required for the foreground assistant notification with its persistent Stop button.",
            granted = snapshot.notificationsOn,
            icon = Icons.Rounded.Notifications,
            buttonLabel = if (snapshot.notificationsOn) "Open Settings" else "Allow / Settings",
            onClick = { if (snapshot.notificationsOn) onOpenAppSettings() else onRequestNotifications() }
        ),
        PermissionCardModel(
            id = "overlay",
            title = "Display over other apps",
            reason = "Lets Electron show floating non-focusable controls, 4×6 numbered grid, and top-3 app picker over any app.",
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
            reason = "Used to place calls after you confirm \"call <name>\". Without it, Electron safely opens the dialer.",
            granted = snapshot.phoneOn,
            icon = Icons.Rounded.Call,
            buttonLabel = if (snapshot.phoneOn) "Open Settings" else "Allow / Settings",
            onClick = { if (snapshot.phoneOn) onOpenAppSettings() else onRequestPhone() }
        )
    )

    val powerCards = listOf(
        PermissionCardModel(
            id = "device_admin",
            title = "Device Admin (Quick Lock)",
            reason = "Enables instant screen locking with no extra confirmation (minimal force-lock policy only — no wipe or password access).",
            granted = snapshot.deviceAdminOn,
            icon = Icons.Rounded.AdminPanelSettings,
            buttonLabel = if (snapshot.deviceAdminOn) "Manage in Security" else "Activate Device Admin",
            quickActions = listOf(
                QuickActionChip("lock_now", "Lock Now", Icons.Rounded.Lock, onTestLockNow),
                QuickActionChip("power_menu", "Power Menu", Icons.Rounded.PowerSettingsNew, onTestPowerMenu)
            ),
            onClick = onOpenDeviceAdminSettings
        ),
        PermissionCardModel(
            id = "battery",
            title = "Battery Optimization (Unrestricted)",
            reason = "Real live power status so Live Call, background speech, and Accessibility controls keep running without Android killing them.",
            granted = snapshot.batteryUnrestrictedOn,
            icon = Icons.Rounded.BatteryChargingFull,
            buttonLabel = if (snapshot.batteryUnrestrictedOn) "Manage Battery" else "Set Unrestricted",
            onClick = onOpenBatterySettings
        )
    )

    val systemCards = listOf(
        PermissionCardModel(
            id = "write_settings",
            title = "Modify System Settings",
            reason = "Lets Electron adjust screen brightness percentage and screen-off timeout on voice command.",
            granted = snapshot.writeSettingsOn,
            icon = Icons.Rounded.BrightnessMedium,
            buttonLabel = if (snapshot.writeSettingsOn) "Manage Settings" else "Allow Modify Settings",
            quickActions = if (snapshot.writeSettingsOn) {
                listOf(QuickActionChip("bright_50", "Set 50%", Icons.Rounded.BrightnessMedium, onTestBrightness50))
            } else {
                emptyList()
            },
            onClick = onOpenWriteSettings
        ),
        PermissionCardModel(
            id = "dnd_policy",
            title = "Do Not Disturb Access",
            reason = "Lets Electron switch Silent, Vibrate, Normal, and Do Not Disturb immediately with no extra confirmation.",
            liveDetail = if (snapshot.dndPolicyOn) {
                if (snapshot.dndActiveNow) "Current: DND ON" else "Current: DND OFF"
            } else null,
            granted = snapshot.dndPolicyOn,
            icon = Icons.Rounded.DoNotDisturbOn,
            buttonLabel = if (snapshot.dndPolicyOn) "Manage DND Access" else "Allow DND Access",
            quickActions = if (snapshot.dndPolicyOn) {
                listOf(
                    QuickActionChip("dnd_on", "DND ON", Icons.Rounded.DoNotDisturbOn) { onTestDndMode("dnd") },
                    QuickActionChip("dnd_normal", "Normal", Icons.Rounded.Notifications) { onTestDndMode("normal") }
                )
            } else {
                emptyList()
            },
            onClick = onOpenDndPolicySettings
        ),
        PermissionCardModel(
            id = "usage_access",
            title = "Usage Access",
            reason = "Improves foreground app detection as a backup to Accessibility for accurate command proof logs.",
            liveDetail = if (snapshot.usageAccessOn && snapshot.foregroundAppText.isNotBlank()) {
                "Last app: ${snapshot.foregroundAppText}"
            } else null,
            granted = snapshot.usageAccessOn,
            icon = Icons.Rounded.QueryStats,
            buttonLabel = if (snapshot.usageAccessOn) "Manage Usage Access" else "Allow Usage Access",
            onClick = onOpenUsageAccessSettings
        ),
        PermissionCardModel(
            id = "bluetooth_connect",
            title = "Bluetooth Connect",
            reason = "Shows connected Bluetooth headsets/speakers and supports call audio routing checks (auto-granted below Android 12).",
            liveDetail = snapshot.bluetoothStatusText.takeIf { it.isNotBlank() },
            granted = snapshot.bluetoothConnectOn,
            icon = Icons.Rounded.Bluetooth,
            buttonLabel = if (snapshot.bluetoothConnectOn) "Bluetooth Settings" else "Allow / Settings",
            onClick = onRequestBluetooth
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
                                text = "System Access",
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
                    },
                    actions = {
                        IconButton(
                            onClick = onRefresh,
                            modifier = Modifier.testTag("permissions_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh permission status",
                                tint = ElectricCyan
                            )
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
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Overall readiness summary + real OS boundary note
                item(key = "summary_card") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Device Readiness",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${(progress * 100).toInt()}%",
                                    style = MonoBadgeStyle,
                                    color = ElectricCyan
                                )
                            }
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(7.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = if (snapshot.grantedCount == snapshot.totalCount) AgentEmerald else ElectricCyan,
                                trackColor = MaterialTheme.colorScheme.surfaceContainer
                            )
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = StudioAmber,
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Android blocks silent power-off without root. Saying 'shut down' or 'power off' confirms and opens the real Power Menu; 'lock screen' locks immediately via Device Admin.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // Group 1: Core Assistant & Overlay
                item(key = "header_core") {
                    PermissionGroupHeader(
                        title = "Core Assistant & Overlay",
                        granted = snapshot.coreGrantedCount,
                        total = snapshot.coreTotalCount
                    )
                }
                items(coreCards, key = { it.id }) { card ->
                    PermissionCard(card)
                }

                // Group 2: Device & Power Control
                item(key = "header_power") {
                    PermissionGroupHeader(
                        title = "Device & Power Control",
                        granted = snapshot.powerGrantedCount,
                        total = snapshot.powerTotalCount
                    )
                }
                items(powerCards, key = { it.id }) { card ->
                    PermissionCard(card)
                }

                // Group 3: System, Privacy & Audio
                item(key = "header_system") {
                    PermissionGroupHeader(
                        title = "System, Privacy & Audio",
                        granted = snapshot.systemGrantedCount,
                        total = snapshot.systemTotalCount
                    )
                }
                items(systemCards, key = { it.id }) { card ->
                    PermissionCard(card)
                }
            }
        }
    }
}

@Composable
private fun PermissionGroupHeader(
    title: String,
    granted: Int,
    total: Int
) {
    val allOn = granted == total
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = ElectricCyan
        )
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = (if (allOn) AgentEmerald else StudioAmber).copy(alpha = 0.14f)
        ) {
            Text(
                text = "$granted/$total ON",
                style = MonoBadgeStyle,
                color = if (allOn) AgentEmerald else StudioAmber,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun PermissionCard(card: PermissionCardModel) {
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

            if (!card.liveDetail.isNullOrBlank()) {
                Text(
                    text = card.liveDetail,
                    style = MonoBadgeStyle,
                    color = ElectricCyan
                )
            }

            if (card.quickActions.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    card.quickActions.forEach { qa ->
                        OutlinedButton(
                            onClick = qa.onClick,
                            border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.55f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = ElectricCyan),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("permission_quick_${qa.id}")
                        ) {
                            Icon(
                                imageVector = qa.icon,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(qa.label, maxLines = 1, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }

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
    SystemControlEngine.openBatteryOptimizationSettings(context)
}
