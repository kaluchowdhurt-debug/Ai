package com.example.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val workflowTag: String = "General Studio",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["sessionId"])]
)
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val sessionId: Long,
    val role: String, // "user" or "agent"
    val content: String,
    val imagePath: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "task_plans")
data class TaskPlanEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val summary: String,
    val category: String = "Engineering",
    val priority: String = "High",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "task_steps",
    foreignKeys = [
        ForeignKey(
            entity = TaskPlanEntity::class,
            parentColumns = ["id"],
            childColumns = ["planId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["planId"])]
)
data class TaskStepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val planId: Long,
    val orderIndex: Int,
    val title: String,
    val detail: String = "",
    val isCompleted: Boolean = false
)

data class TaskPlanWithSteps(
    @Embedded val plan: TaskPlanEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "planId"
    )
    val steps: List<TaskStepEntity>
) {
    val orderedSteps: List<TaskStepEntity>
        get() = steps.sortedBy { it.orderIndex }

    val completedCount: Int
        get() = steps.count { it.isCompleted }

    val progress: Float
        get() = if (steps.isEmpty()) 0f else completedCount.toFloat() / steps.size.toFloat()
}

@Entity(tableName = "smart_notes")
data class SmartNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val content: String,
    val tag: String = "Workspace",
    val isPinned: Boolean = false,
    val sourceSessionId: Long? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "prompt_workflows")
data class PromptWorkflowEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val description: String,
    val category: String,
    val iconKey: String,
    val promptTemplate: String,
    val systemHint: String,
    val isBuiltIn: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "agent_memories")
data class AgentMemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val fact: String,
    val topic: String = "General",
    val createdAt: Long = System.currentTimeMillis()
)

