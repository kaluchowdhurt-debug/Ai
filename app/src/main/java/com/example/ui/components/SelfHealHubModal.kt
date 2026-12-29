package com.example.ui.components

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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Healing
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.device.AppStrategyProfile
import com.example.device.EngineHealthSnapshot
import com.example.device.ErrorStat
import com.example.device.PhraseCorrection
import com.example.device.SelfHealLesson
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricInk
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioCoral
import com.example.ui.theme.StudioHairline

/**
 * Full-screen Self-Heal & Lessons hub showing live engine health, manual Repair button,
 * repeated-error permission fix suggestions, saved phrase corrections, per-app scroll/tap memory,
 * and recent mistake / auto-fix lessons.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelfHealHubModal(
    health: EngineHealthSnapshot,
    corrections: List<PhraseCorrection>,
    strategies: List<AppStrategyProfile>,
    errorStats: List<ErrorStat>,
    lessons: List<SelfHealLesson>,
    onRepairEngines: () -> Unit,
    onFixSuggestion: (String) -> Unit,
    onAddCorrection: (wrong: String, right: String) -> Unit,
    onRemoveCorrection: (wrong: String) -> Unit,
    onRemoveStrategy: (pkg: String) -> Unit,
    onClearHistory: () -> Unit,
    onDismiss: () -> Unit
) {
    var wrongDraft by remember { mutableStateOf("") }
    var rightDraft by remember { mutableStateOf("") }

    val activeSuggestions = remember(errorStats) {
        errorStats.filter { it.count >= 2 || (it.fixTarget != "none" && it.fixTarget != "grid") }
            .take(5)
    }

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
                            modifier = Modifier.testTag("self_heal_back_button")
                        ) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Self-Heal & Lessons",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = AgentEmerald.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "${health.totalAutoFixes + health.totalAutoRepairs} FIXED",
                                    style = MonoBadgeStyle,
                                    color = AgentEmerald,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onClearHistory,
                            enabled = lessons.isNotEmpty() || errorStats.isNotEmpty(),
                            modifier = Modifier.testTag("self_heal_clear_history_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteSweep,
                                contentDescription = "Clear mistake history",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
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
                // 1. Live Engine Health + Auto-Repair
                item(key = "health_card") {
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
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.Healing,
                                        contentDescription = null,
                                        tint = ElectricCyan,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Live Engine Health",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Text(
                                    text = "2× Auto-Retry",
                                    style = MonoBadgeStyle,
                                    color = AgentEmerald
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HealthPill("Speech", health.speechStatus, Modifier.weight(1f))
                                HealthPill("TTS", health.ttsStatus, Modifier.weight(1f))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HealthPill("Audio", health.audioStatus, Modifier.weight(1f))
                                HealthPill("Touch", health.accessibilityStatus, Modifier.weight(1f))
                            }

                            if (health.lastRepairText.isNotBlank()) {
                                Text(
                                    text = "Last repair (${health.lastRepairTime}): ${health.lastRepairText}",
                                    style = MonoBadgeStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Button(
                                onClick = onRepairEngines,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ElectricCyan,
                                    contentColor = ElectricInk
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("self_heal_repair_now_button")
                            ) {
                                Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Repair Mic, TTS & Audio Now", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // 2. Repeated Error Permission Suggestions
                if (activeSuggestions.isNotEmpty()) {
                    item(key = "hdr_suggestions") {
                        SectionTitle(
                            title = "Suggested Fixes (${activeSuggestions.size})",
                            icon = Icons.Rounded.Warning,
                            tint = StudioAmber
                        )
                    }
                    items(activeSuggestions, key = { "stat_${it.category}" }) { stat ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, StudioAmber.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = stat.fixTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = StudioAmber.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = "${stat.count}×",
                                            style = MonoBadgeStyle,
                                            color = StudioAmber,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = stat.lastMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (stat.fixTarget != "none") {
                                    OutlinedButton(
                                        onClick = { onFixSuggestion(stat.fixTarget) },
                                        border = BorderStroke(1.dp, StudioAmber.copy(alpha = 0.7f)),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioAmber),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("self_heal_fix_${stat.category}")
                                    ) {
                                        Text("Open Fix / Permission", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Learned Phrase Corrections (editable on device)
                item(key = "hdr_corrections") {
                    SectionTitle(
                        title = "Saved Phrase Corrections (${corrections.size})",
                        icon = Icons.Rounded.Psychology,
                        tint = ElectricCyan
                    )
                }
                item(key = "add_correction") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, StudioHairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Teach by voice (\"nahi ye galat tha\" / \"ye nahi X\") or add a shortcut below:",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = wrongDraft,
                                onValueChange = { wrongDraft = it },
                                label = { Text("When I say") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("self_heal_wrong_input")
                            )
                            OutlinedTextField(
                                value = rightDraft,
                                onValueChange = { rightDraft = it },
                                label = { Text("Run this command") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("self_heal_right_input")
                            )
                            Button(
                                onClick = {
                                    if (wrongDraft.isNotBlank() && rightDraft.isNotBlank()) {
                                        onAddCorrection(wrongDraft, rightDraft)
                                        wrongDraft = ""
                                        rightDraft = ""
                                    }
                                },
                                enabled = wrongDraft.isNotBlank() && rightDraft.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = AgentEmerald,
                                    contentColor = ElectricInk
                                ),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("self_heal_save_correction_button")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save Correction", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                items(corrections, key = { "corr_${it.wrongPhrase}" }) { item ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "\"${item.wrongPhrase}\" → \"${item.correctedCommand}\"",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Used ${item.hitCount}×",
                                    style = MonoBadgeStyle,
                                    color = ElectricCyan
                                )
                            }
                            IconButton(
                                onClick = { onRemoveCorrection(item.wrongPhrase) },
                                modifier = Modifier.testTag("self_heal_del_corr_${item.wrongPhrase}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Delete correction",
                                    tint = StudioCoral,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                // 4. Per-App Learned Scroll / Tap Fallbacks
                item(key = "hdr_strategies") {
                    SectionTitle(
                        title = "Per-App Winning Fallbacks (${strategies.size})",
                        icon = Icons.Rounded.Tune,
                        tint = AgentEmerald
                    )
                }
                if (strategies.isEmpty()) {
                    item(key = "empty_strategies") {
                        Text(
                            text = "No app profiles learned yet. As you scroll and tap apps, Electron automatically saves whichever fallback worked best.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                } else {
                    items(strategies, key = { "strat_${it.packageName}" }) { prof ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, StudioHairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = prof.packageName,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "scroll=${prof.preferredScroll} (${prof.scrollWins}✓) • tap=${prof.preferredTap} (${prof.tapWins}✓)",
                                        style = MonoBadgeStyle,
                                        color = AgentEmerald
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveStrategy(prof.packageName) },
                                    modifier = Modifier.testTag("self_heal_del_strat_${prof.packageName}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Delete,
                                        contentDescription = "Forget app strategy",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 5. Recent Mistake & Auto-Fix History
                item(key = "hdr_lessons") {
                    SectionTitle(
                        title = "Mistake & Auto-Fix Log (${lessons.size})",
                        icon = Icons.Rounded.AutoFixHigh,
                        tint = ElectricCyan
                    )
                }
                if (lessons.isEmpty()) {
                    item(key = "empty_lessons") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, StudioHairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lightbulb,
                                    contentDescription = null,
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = "No mistakes or repairs logged yet. Every auto-retry, correction, and engine reset appears here.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    items(lessons.take(25), key = { "lesson_${it.id}" }) { lesson ->
                        val badgeColor = when (lesson.outcome) {
                            "AUTO_FIXED", "LEARNED", "REPAIRED" -> AgentEmerald
                            "NEEDS_PERMISSION" -> StudioAmber
                            else -> StudioCoral
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, StudioHairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${lesson.timestamp} • ${lesson.command.take(28)}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = badgeColor.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = lesson.outcome,
                                            style = MonoBadgeStyle,
                                            color = badgeColor,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "try=${lesson.attemptsUsed}/3 • ${lesson.category} • ${lesson.strategyUsed}",
                                    style = MonoBadgeStyle,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = lesson.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: androidx.compose.ui.graphics.Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = tint
        )
    }
}

@Composable
private fun HealthPill(
    label: String,
    status: String,
    modifier: Modifier = Modifier
) {
    val ok = status in setOf("READY", "ON", "IDLE", "OK", "LISTENING")
    val color = if (ok) AgentEmerald else StudioAmber
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(color)
                )
                Spacer(Modifier.width(5.dp))
                Text(status, style = MonoBadgeStyle, color = color)
            }
        }
    }
}
