package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC")
    fun observeSessions(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC, id ASC")
    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY createdAt ASC, id ASC")
    suspend fun getMessagesOnce(sessionId: Long): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getRecentMessagesAcrossSessions(limit: Int = 12): List<ChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSession(session: ChatSessionEntity): Long

    @Query("UPDATE chat_sessions SET title = :title, updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun updateSessionTitle(sessionId: Long, title: String, updatedAt: Long)

    @Query("UPDATE chat_sessions SET updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun touchSession(sessionId: Long, updatedAt: Long)

    @Query("DELETE FROM chat_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatMessageEntity): Long
}

@Dao
interface PlannerDao {
    @Transaction
    @Query("SELECT * FROM task_plans ORDER BY createdAt DESC")
    fun observePlansWithSteps(): Flow<List<TaskPlanWithSteps>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlan(plan: TaskPlanEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSteps(steps: List<TaskStepEntity>)

    @Query("UPDATE task_steps SET isCompleted = :isCompleted WHERE id = :stepId")
    suspend fun updateStepCompletion(stepId: Long, isCompleted: Boolean)

    @Query("DELETE FROM task_plans WHERE id = :planId")
    suspend fun deletePlan(planId: Long)

    @Query("SELECT * FROM smart_notes ORDER BY isPinned DESC, updatedAt DESC")
    fun observeNotes(): Flow<List<SmartNoteEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: SmartNoteEntity): Long

    @Update
    suspend fun updateNote(note: SmartNoteEntity)

    @Query("UPDATE smart_notes SET isPinned = :isPinned, updatedAt = :updatedAt WHERE id = :noteId")
    suspend fun toggleNotePin(noteId: Long, isPinned: Boolean, updatedAt: Long)

    @Query("DELETE FROM smart_notes WHERE id = :noteId")
    suspend fun deleteNote(noteId: Long)
}

@Dao
interface WorkflowDao {
    @Query("SELECT * FROM prompt_workflows ORDER BY isBuiltIn ASC, createdAt DESC")
    fun observeWorkflows(): Flow<List<PromptWorkflowEntity>>

    @Query("SELECT COUNT(*) FROM prompt_workflows")
    suspend fun countWorkflows(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorkflow(workflow: PromptWorkflowEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(workflows: List<PromptWorkflowEntity>)

    @Update
    suspend fun updateWorkflow(workflow: PromptWorkflowEntity)

    @Query("DELETE FROM prompt_workflows WHERE id = :workflowId")
    suspend fun deleteWorkflow(workflowId: Long)
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM agent_memories ORDER BY createdAt DESC LIMIT 30")
    fun observeMemories(): Flow<List<AgentMemoryEntity>>

    @Query("SELECT * FROM agent_memories ORDER BY createdAt DESC LIMIT 25")
    suspend fun getRecentMemoriesOnce(): List<AgentMemoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMemory(memory: AgentMemoryEntity): Long

    @Query("DELETE FROM agent_memories WHERE id = :memoryId")
    suspend fun deleteMemory(memoryId: Long)

    @Query("DELETE FROM agent_memories")
    suspend fun clearAllMemories()
}

