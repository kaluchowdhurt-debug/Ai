package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.SmartNoteEntity
import com.example.data.TaskPlanWithSteps
import com.example.ui.PlanGenState
import com.example.ui.components.ElectronAtomSymbol
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ElectricInk
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioCoral
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioObsidian

@Composable
fun PlannerNotesPane(
    plans: List<TaskPlanWithSteps>,
    notes: List<SmartNoteEntity>,
    planGenState: PlanGenState,
    onGeneratePlan: (String) -> Unit,
    onDismissPlanError: () -> Unit,
    onCreateManualPlan: (String, String, String, String, List<String>) -> Unit,
    onToggleStep: (Long, Boolean) -> Unit,
    onAddStep: (Long, Int, String) -> Unit,
    onDeletePlan: (Long) -> Unit,
    onSaveNote: (Long, String, String, String, Boolean) -> Unit,
    onToggleNotePin: (Long, Boolean) -> Unit,
    onDeleteNote: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var goalInput by remember { mutableStateOf("") }
    var noteSearch by remember { mutableStateOf("") }
    var showManualPlanDialog by remember { mutableStateOf(false) }
    var editingNote by remember { mutableStateOf<SmartNoteEntity?>(null) }
    var showNoteDialog by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(StudioObsidian),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 820.dp)
                .fillMaxSize()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            // Segmented studio switcher
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(1.dp, StudioHairline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlannerTabButton(
                        selected = selectedTab == 0,
                        icon = Icons.Rounded.Checklist,
                        label = "Action Plans (${plans.size})",
                        tag = "tab_action_plans",
                        onClick = { selectedTab = 0 },
                        modifier = Modifier.weight(1f)
                    )
                    PlannerTabButton(
                        selected = selectedTab == 1,
                        icon = Icons.Rounded.Description,
                        label = "Smart Notes (${notes.size})",
                        tag = "tab_smart_notes",
                        onClick = { selectedTab = 1 },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            if (selectedTab == 0) {
                // AI Multi-Step Plan Generator Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f))
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ElectronAtomSymbol(
                                tint = ElectricCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "AI Multi-Step Planner",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = goalInput,
                            onValueChange = { goalInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("plan_goal_input"),
                            placeholder = {
                                Text(
                                    "Describe a goal (e.g., Ship v1 Android app in 2 weeks)…",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            },
                            singleLine = false,
                            maxLines = 3,
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = ElectricCyan,
                                unfocusedBorderColor = StudioHairline,
                                focusedContainerColor = StudioObsidian,
                                unfocusedContainerColor = StudioObsidian
                            )
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    if (goalInput.isNotBlank()) {
                                        onGeneratePlan(goalInput)
                                        goalInput = ""
                                    }
                                },
                                enabled = goalInput.isNotBlank() && planGenState !is PlanGenState.Generating,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("generate_ai_plan_button"),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ElectricCyan,
                                    contentColor = ElectricInk
                                )
                            ) {
                                if (planGenState is PlanGenState.Generating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = ElectricInk
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Structuring Plan…")
                                } else {
                                    ElectronAtomSymbol(
                                        tint = ElectricInk,
                                        modifier = Modifier.size(17.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("Generate Plan")
                                }
                            }
                            OutlinedButton(
                                onClick = { showManualPlanDialog = true },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("manual_plan_button"),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, StudioHairline)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Manual")
                            }
                        }

                        if (planGenState is PlanGenState.Error) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = planGenState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StudioCoral,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onDismissPlanError) {
                                    Text("Dismiss", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                if (plans.isEmpty()) {
                    StudioEmptyCard(
                        icon = Icons.Rounded.Checklist,
                        title = "No action plans yet",
                        subtitle = stringResource(R.string.empty_plans_hint)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(plans, key = { it.plan.id }) { item ->
                            TaskPlanCard(
                                planWithSteps = item,
                                onToggleStep = onToggleStep,
                                onAddStep = { stepTitle ->
                                    onAddStep(item.plan.id, item.steps.size, stepTitle)
                                },
                                onDelete = { onDeletePlan(item.plan.id) }
                            )
                        }
                    }
                }
            } else {
                // Smart Notes Tab
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = noteSearch,
                        onValueChange = { noteSearch = it },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("notes_search_input"),
                        placeholder = { Text("Filter smart notes…") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricCyan,
                            unfocusedBorderColor = StudioHairline,
                            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer
                        )
                    )
                    Button(
                        onClick = {
                            editingNote = null
                            showNoteDialog = true
                        },
                        modifier = Modifier
                            .height(54.dp)
                            .testTag("new_note_button"),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ElectricCyan,
                            contentColor = ElectricInk
                        )
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("Note")
                    }
                }

                Spacer(Modifier.height(14.dp))

                val filteredNotes = remember(notes, noteSearch) {
                    val q = noteSearch.trim().lowercase()
                    if (q.isEmpty()) notes
                    else notes.filter {
                        it.title.lowercase().contains(q) ||
                            it.content.lowercase().contains(q) ||
                            it.tag.lowercase().contains(q)
                    }
                }

                if (filteredNotes.isEmpty()) {
                    StudioEmptyCard(
                        icon = Icons.Rounded.Description,
                        title = if (notes.isEmpty()) "No smart notes yet" else "No matching notes",
                        subtitle = stringResource(R.string.empty_notes_hint)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(filteredNotes, key = { it.id }) { note ->
                            SmartNoteCard(
                                note = note,
                                onEdit = {
                                    editingNote = note
                                    showNoteDialog = true
                                },
                                onTogglePin = { onToggleNotePin(note.id, !note.isPinned) },
                                onDelete = { onDeleteNote(note.id) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showManualPlanDialog) {
        ManualPlanDialog(
            onSave = { title, summary, category, priority, steps ->
                showManualPlanDialog = false
                onCreateManualPlan(title, summary, category, priority, steps)
            },
            onDismiss = { showManualPlanDialog = false }
        )
    }

    if (showNoteDialog) {
        SmartNoteEditorDialog(
            existing = editingNote,
            onSave = { id, title, content, tag, pinned ->
                showNoteDialog = false
                onSaveNote(id, title, content, tag, pinned)
            },
            onDismiss = { showNoteDialog = false }
        )
    }
}

@Composable
private fun PlannerTabButton(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .testTag(tag),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) ElectricCyan else MaterialTheme.colorScheme.surfaceContainer
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) ElectricInk else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(17.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) ElectricInk else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TaskPlanCard(
    planWithSteps: TaskPlanWithSteps,
    onToggleStep: (Long, Boolean) -> Unit,
    onAddStep: (String) -> Unit,
    onDelete: () -> Unit
) {
    var newStepDraft by remember { mutableStateOf("") }
    val priorityColor = when (planWithSteps.plan.priority.lowercase()) {
        "high" -> StudioCoral
        "low" -> AgentEmerald
        else -> StudioAmber
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("task_plan_card_${planWithSteps.plan.id}"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, StudioHairline)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = ElectricCyan.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = planWithSteps.plan.category.uppercase(),
                                style = MonoBadgeStyle,
                                color = ElectricCyan,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = priorityColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "${planWithSteps.plan.priority.uppercase()} PRIORITY",
                                style = MonoBadgeStyle,
                                color = priorityColor,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = planWithSteps.plan.title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (planWithSteps.plan.summary.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = planWithSteps.plan.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete plan",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${planWithSteps.completedCount}/${planWithSteps.steps.size} steps completed",
                    style = MonoBadgeStyle,
                    color = AgentEmerald
                )
                Text(
                    text = "${(planWithSteps.progress * 100).toInt()}%",
                    style = MonoBadgeStyle,
                    color = ElectricCyan
                )
            }
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { planWithSteps.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = ElectricCyan,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = StudioHairline)
            Spacer(Modifier.height(6.dp))

            planWithSteps.orderedSteps.forEach { step ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onToggleStep(step.id, !step.isCompleted) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Checkbox(
                        checked = step.isCompleted,
                        onCheckedChange = { onToggleStep(step.id, it) },
                        colors = CheckboxDefaults.colors(
                            checkedColor = AgentEmerald,
                            checkmarkColor = ElectricInk,
                            uncheckedColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(top = 10.dp, end = 6.dp)
                    ) {
                        Text(
                            text = step.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (step.isCompleted) MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurface,
                            textDecoration = if (step.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                        )
                        if (step.detail.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = step.detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = newStepDraft,
                    onValueChange = { newStepDraft = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Add another step…", style = MaterialTheme.typography.bodySmall) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = StudioHairline,
                        focusedContainerColor = StudioObsidian,
                        unfocusedContainerColor = StudioObsidian
                    )
                )
                IconButton(
                    onClick = {
                        if (newStepDraft.isNotBlank()) {
                            onAddStep(newStepDraft)
                            newStepDraft = ""
                        }
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Add step",
                        tint = ElectricCyan
                    )
                }
            }
        }
    }
}

@Composable
private fun SmartNoteCard(
    note: SmartNoteEntity,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onEdit)
            .testTag("smart_note_card_${note.id}"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (note.isPinned) ElectricCyan.copy(alpha = 0.45f) else StudioHairline
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = note.tag.uppercase(),
                        style = MonoBadgeStyle,
                        color = ElectricCyan,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                Row {
                    IconButton(onClick = onTogglePin, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = if (note.isPinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                            contentDescription = "Pin note",
                            tint = if (note.isPinned) ElectricCyan else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Edit note",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "Delete note",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = note.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (note.content.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = note.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun StudioEmptyCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, StudioHairline)
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = ElectricCyan.copy(alpha = 0.8f),
                modifier = Modifier.size(34.dp)
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ManualPlanDialog(
    onSave: (String, String, String, String, List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf("") }
    var stepsRaw by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Create Action Plan") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Plan Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = summary,
                    onValueChange = { summary = it },
                    label = { Text("Summary (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = stepsRaw,
                    onValueChange = { stepsRaw = it },
                    label = { Text("Steps (one per line)") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(title, summary, "Engineering", "Medium", stepsRaw.lines())
                },
                enabled = title.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = ElectricInk
                )
            ) {
                Text("Save Plan")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun SmartNoteEditorDialog(
    existing: SmartNoteEntity?,
    onSave: (Long, String, String, String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember(existing) { mutableStateOf(existing?.title.orEmpty()) }
    var content by remember(existing) { mutableStateOf(existing?.content.orEmpty()) }
    var tag by remember(existing) { mutableStateOf(existing?.tag ?: "Workspace") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (existing == null) "New Smart Note" else "Edit Smart Note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tag,
                    onValueChange = { tag = it },
                    label = { Text("Tag") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Content") },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        existing?.id ?: 0L,
                        title,
                        content,
                        tag,
                        existing?.isPinned ?: false
                    )
                },
                enabled = title.isNotBlank() || content.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ElectricCyan,
                    contentColor = ElectricInk
                )
            ) {
                Text("Save Note")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
