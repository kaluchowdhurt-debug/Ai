package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricInk
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioHairline

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlwaysOnPermissionsSheet(
    hasMicPermission: Boolean,
    hasNotificationPermission: Boolean,
    hasAccessibilityTouchEnabled: Boolean,
    isBackgroundActive: Boolean,
    isScreenShareActive: Boolean,
    permissionsGrantedCount: Int = 0,
    permissionsTotalCount: Int = 6,
    appCount: Int = 0,
    onRequestMic: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestAccessibilityTouch: () -> Unit,
    onOpenAllPermissions: () -> Unit = {},
    onOpenApps: () -> Unit = {},
    onToggleBackgroundActive: () -> Unit,
    onToggleScreenShare: () -> Unit,
    onOpenAppBatterySettings: () -> Unit,
    onOpenLiveWallpaper: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SpinningElectron3DLogo(modifier = Modifier.size(30.dp))
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(
                        text = "All-Time Active & Permissions",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Background voice reply aur 3D screen setup",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Setup readiness quick launchers (All 6 Permissions + Full Installed Apps list)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val allPermsReady = permissionsGrantedCount >= permissionsTotalCount
                val permColor = if (allPermsReady) AgentEmerald else StudioAmber
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = permColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, permColor.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clickable(onClick = onOpenAllPermissions)
                        .testTag("sheet_open_all_permissions_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = permColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Setup $permissionsGrantedCount/$permissionsTotalCount",
                            style = MaterialTheme.typography.labelLarge,
                            color = permColor,
                            maxLines = 1
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ElectricCyan.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clickable(onClick = onOpenApps)
                        .testTag("sheet_open_apps_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.padding(horizontal = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Apps,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Apps ($appCount)",
                            style = MaterialTheme.typography.labelLarge,
                            color = ElectricCyan,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // 1. Live Background Active master switch
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    if (isBackgroundActive) AgentEmerald.copy(alpha = 0.55f) else StudioHairline
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = if (isBackgroundActive) AgentEmerald else ElectricCyan,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Electron Live Call (Background)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Sirf aapke command se start hota hai — bina beep active, End Call dabate hi band",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = isBackgroundActive,
                        onCheckedChange = { onToggleBackgroundActive() },
                        modifier = Modifier.testTag("sheet_background_active_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ElectricInk,
                            checkedTrackColor = AgentEmerald
                        )
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 1b. Live Screen Share master switch
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    if (isScreenShareActive) ElectricCyan.copy(alpha = 0.65f) else StudioHairline
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CastConnected,
                            contentDescription = null,
                            tint = if (isScreenShareActive) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Live Screen Share",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "'Screen share karo' se ON aur 'screen share band karo' se OFF karein",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = isScreenShareActive,
                        onCheckedChange = { onToggleScreenShare() },
                        modifier = Modifier.testTag("sheet_screen_share_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ElectricInk,
                            checkedTrackColor = ElectricCyan
                        )
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // 2. Runtime permissions card
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, StudioHairline)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    PermissionRowItem(
                        icon = Icons.Rounded.Mic,
                        title = "Microphone (On-Demand)",
                        subtitle = "Sirf tab use hota hai jab aap Mic ya Live Call start karein",
                        granted = hasMicPermission,
                        actionLabel = "ALLOW",
                        testTag = "perm_mic_row",
                        onClick = onRequestMic
                    )
                    HorizontalDivider(color = StudioHairline)
                    PermissionRowItem(
                        icon = Icons.Rounded.NotificationsActive,
                        title = "Background Notification",
                        subtitle = "Background service ko chalu rakhne ke liye",
                        granted = hasNotificationPermission,
                        actionLabel = "ALLOW",
                        testTag = "perm_notif_row",
                        onClick = onRequestNotifications
                    )
                    HorizontalDivider(color = StudioHairline)
                    PermissionRowItem(
                        icon = Icons.Rounded.TouchApp,
                        title = "Phone Control & Floating Panel",
                        subtitle = "Scroll, tap, type, close app, floating STOP panel & action log",
                        granted = hasAccessibilityTouchEnabled,
                        actionLabel = "SETUP",
                        allowClickWhenGranted = true,
                        testTag = "perm_accessibility_touch_row",
                        onClick = onRequestAccessibilityTouch
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // 3. Phone Battery & 3D Home Screen shortcuts (100% Play-compliant standard settings intents)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, StudioHairline)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ActionShortcutRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        iconTint = StudioAmber,
                        title = "Allow Background Power (Never Sleep)",
                        subtitle = "Settings → Battery usage → Allow background activity ON karein",
                        badge = "OPEN",
                        badgeColor = StudioAmber,
                        testTag = "open_battery_settings_row",
                        onClick = onOpenAppBatterySettings
                    )
                    HorizontalDivider(color = StudioHairline)
                    ActionShortcutRow(
                        icon = Icons.Rounded.AutoAwesome,
                        iconTint = ElectricCyan,
                        title = "3D Rotating Home Screen Logo",
                        subtitle = "Mobile screen par 24/7 ghumta hua 3D Electron set karein",
                        badge = "SET 3D",
                        badgeColor = ElectricCyan,
                        testTag = "sheet_set_3d_logo_row",
                        onClick = onOpenLiveWallpaper
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "Privacy: No Camera permission is held. Mic turns on only when you tap Mic or start Live Call. Contacts & Phone are optional for confirmed calls.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun PermissionRowItem(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    testTag: String,
    allowClickWhenGranted: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !granted || allowClickWhenGranted, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (granted) AgentEmerald else ElectricCyan,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        if (granted) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Allowed",
                    tint = AgentEmerald,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "ON",
                    style = MonoBadgeStyle,
                    color = AgentEmerald
                )
            }
        } else {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = ElectricCyan.copy(alpha = 0.16f)
            ) {
                Text(
                    text = actionLabel,
                    style = MonoBadgeStyle,
                    color = ElectricCyan,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun ActionShortcutRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    badge: String,
    badgeColor: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = badgeColor.copy(alpha = 0.16f)
        ) {
            Text(
                text = badge,
                style = MonoBadgeStyle,
                color = badgeColor,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
            )
        }
    }
}

@Composable
fun AccessibilityTouchDisclosureDialog(
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        icon = {
            Icon(
                imageVector = Icons.Rounded.TouchApp,
                contentDescription = null,
                tint = ElectricCyan,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = "Enable Hands-Free Screen Touch & Scroll",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Electron AI uses Android's Accessibility Service ONLY when you give a voice or text command to tap buttons, scroll pages, swipe Reels/Shorts, or navigate Back/Home hands-free.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "• Never reads passwords, PINs, or OTP fields.\n• Never tracks or transmits screen data in the background.\n• Say \"Stop\" or \"Ruk jao\" anytime, or turn it off in Android Accessibility Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Next screen: Downloaded Apps → Electron AI Touch & Scroll → ON.",
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricCyan
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onOpenSettings,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = ElectricInk
                ),
                modifier = Modifier.testTag("confirm_open_accessibility_settings_button")
            ) {
                Text("Open Settings")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dismiss_accessibility_disclosure_button")
            ) {
                Text("Not Now", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}
