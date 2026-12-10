package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max

data class PendingFileAttachment(
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long
)

data class LoadedFilePayload(
    val displayName: String,
    val mimeType: String,
    val textContent: String? = null,
    val inlineBytes: ByteArray? = null,
    val bitmap: Bitmap? = null,
    val savedImagePath: String? = null
)

class WorkspaceRepository(
    private val context: Context,
    private val database: ElectronDatabase
) {
    private val chatDao = database.chatDao()
    private val plannerDao = database.plannerDao()
    private val workflowDao = database.workflowDao()
    private val memoryDao = database.memoryDao()

    val sessions: Flow<List<ChatSessionEntity>> = chatDao.observeSessions()
    val plans: Flow<List<TaskPlanWithSteps>> = plannerDao.observePlansWithSteps()
    val notes: Flow<List<SmartNoteEntity>> = plannerDao.observeNotes()
    val workflows: Flow<List<PromptWorkflowEntity>> = workflowDao.observeWorkflows()
    val memories: Flow<List<AgentMemoryEntity>> = memoryDao.observeMemories()

    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>> =
        chatDao.observeMessages(sessionId)

    suspend fun getMessagesOnce(sessionId: Long): List<ChatMessageEntity> =
        chatDao.getMessagesOnce(sessionId)

    suspend fun getRecentMessagesAcrossSessions(limit: Int = 10): List<ChatMessageEntity> =
        chatDao.getRecentMessagesAcrossSessions(limit).reversed()

    suspend fun getRecentMemoriesOnce(): List<AgentMemoryEntity> =
        memoryDao.getRecentMemoriesOnce()

    suspend fun saveMemoryFact(fact: String, topic: String = "Personal") {
        val cleanFact = fact.trim()
        if (cleanFact.length < 4) return
        val existing = memoryDao.getRecentMemoriesOnce()
        val isDuplicate = existing.any {
            it.fact.equals(cleanFact, ignoreCase = true) ||
                it.fact.lowercase().contains(cleanFact.lowercase())
        }
        if (!isDuplicate) {
            memoryDao.insertMemory(
                AgentMemoryEntity(
                    fact = cleanFact,
                    topic = topic.trim().ifBlank { "Personal" }
                )
            )
        }
    }

    suspend fun deleteMemory(memoryId: Long) {
        memoryDao.deleteMemory(memoryId)
    }

    suspend fun createSession(title: String, workflowTag: String = "General Studio"): Long {
        val now = System.currentTimeMillis()
        return chatDao.insertSession(
            ChatSessionEntity(
                title = title.ifBlank { "New Studio Session" },
                workflowTag = workflowTag,
                createdAt = now,
                updatedAt = now
            )
        )
    }

    suspend fun renameSession(sessionId: Long, newTitle: String) {
        chatDao.updateSessionTitle(sessionId, newTitle.trim(), System.currentTimeMillis())
    }

    suspend fun deleteSession(sessionId: Long) {
        chatDao.deleteSession(sessionId)
    }

    suspend fun addMessage(
        sessionId: Long,
        role: String,
        content: String,
        imagePath: String? = null
    ): Long {
        val now = System.currentTimeMillis()
        val id = chatDao.insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = role,
                content = content,
                imagePath = imagePath,
                createdAt = now
            )
        )
        chatDao.touchSession(sessionId, now)
        return id
    }

    suspend fun createTaskPlan(
        title: String,
        summary: String,
        category: String,
        priority: String,
        steps: List<Pair<String, String>>
    ): Long {
        val planId = plannerDao.insertPlan(
            TaskPlanEntity(
                title = title,
                summary = summary,
                category = category,
                priority = priority
            )
        )
        val entities = steps.mapIndexed { index, (stepTitle, detail) ->
            TaskStepEntity(
                planId = planId,
                orderIndex = index,
                title = stepTitle,
                detail = detail,
                isCompleted = false
            )
        }
        plannerDao.insertSteps(entities)
        return planId
    }

    suspend fun toggleStep(stepId: Long, isCompleted: Boolean) {
        plannerDao.updateStepCompletion(stepId, isCompleted)
    }

    suspend fun addStepToPlan(planId: Long, orderIndex: Int, title: String, detail: String = "") {
        plannerDao.insertSteps(
            listOf(
                TaskStepEntity(
                    planId = planId,
                    orderIndex = orderIndex,
                    title = title.trim(),
                    detail = detail.trim(),
                    isCompleted = false
                )
            )
        )
    }

    suspend fun deletePlan(planId: Long) {
        plannerDao.deletePlan(planId)
    }

    suspend fun saveNote(
        id: Long = 0L,
        title: String,
        content: String,
        tag: String,
        isPinned: Boolean = false,
        sourceSessionId: Long? = null
    ): Long {
        return plannerDao.upsertNote(
            SmartNoteEntity(
                id = id,
                title = title.trim().ifBlank { "Untitled Note" },
                content = content.trim(),
                tag = tag.trim().ifBlank { "Workspace" },
                isPinned = isPinned,
                sourceSessionId = sourceSessionId,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun toggleNotePin(noteId: Long, isPinned: Boolean) {
        plannerDao.toggleNotePin(noteId, isPinned, System.currentTimeMillis())
    }

    suspend fun deleteNote(noteId: Long) {
        plannerDao.deleteNote(noteId)
    }

    suspend fun saveWorkflow(workflow: PromptWorkflowEntity): Long {
        return if (workflow.id == 0L) {
            workflowDao.insertWorkflow(workflow)
        } else {
            workflowDao.updateWorkflow(workflow)
            workflow.id
        }
    }

    suspend fun deleteWorkflow(workflowId: Long) {
        workflowDao.deleteWorkflow(workflowId)
    }

    suspend fun ensureSeedWorkflows() {
        if (workflowDao.countWorkflows() > 0) return
        val defaults = listOf(
            PromptWorkflowEntity(
                title = "Code Architect",
                description = "Design clean, modular code with fenced syntax cards and edge-case checks.",
                category = "Engineering",
                iconKey = "code",
                promptTemplate = "Write clean, production-ready code for: ",
                systemHint = "Act as a staff software architect. Provide concise design notes followed by complete, syntax-clean fenced code blocks with language tags.",
                isBuiltIn = true
            ),
            PromptWorkflowEntity(
                title = "Screenshot & Bug Inspector",
                description = "Attach any UI photo or error screen to diagnose layout or code issues fast.",
                category = "Vision",
                iconKey = "vision",
                promptTemplate = "Inspect this image, identify any visual, UX, or code issues, and suggest exact fixes.",
                systemHint = "Focus on visual diagnostics: pinpoint concrete UI hierarchy, contrast, code errors, or hardware details visible in the image.",
                isBuiltIn = true
            ),
            PromptWorkflowEntity(
                title = "Multi-Step Sprint Planner",
                description = "Break down a complex project goal into milestones, risks, and actionable steps.",
                category = "Planning",
                iconKey = "plan",
                promptTemplate = "Break this goal into clear phased milestones with deliverables and quick wins: ",
                systemHint = "Structure responses into concise phases, checklists, and clear next actions suitable for converting into a task plan.",
                isBuiltIn = true
            ),
            PromptWorkflowEntity(
                title = "Debug & Refactor Coach",
                description = "Paste an error trace or messy function to get root cause + refactored code.",
                category = "Engineering",
                iconKey = "bug",
                promptTemplate = "Find the root cause and refactor this cleanly:\n",
                systemHint = "Explain the root cause in 2-3 bullets, then provide the improved code inside a language-tagged fenced code block.",
                isBuiltIn = true
            ),
            PromptWorkflowEntity(
                title = "Smart Note Synthesizer",
                description = "Condense raw ideas, transcripts, or docs into crisp bulleted studio notes.",
                category = "Notes",
                iconKey = "note",
                promptTemplate = "Distill the following into clean executive notes with key takeaways and open questions:\n",
                systemHint = "Format cleanly with short sections, bullet points, and highlighted decisions ready to pin as a smart note.",
                isBuiltIn = true
            ),
            PromptWorkflowEntity(
                title = "Voice Quick Brief",
                description = "Short, conversational, spoken-friendly answers optimized for Text-to-Speech.",
                category = "Voice",
                iconKey = "voice",
                promptTemplate = "Give me a crisp spoken summary about: ",
                systemHint = "Keep responses concise, natural to hear aloud, and free of long symbols or dense tables.",
                isBuiltIn = true
            )
        )
        workflowDao.insertAll(defaults)
    }

    /**
     * Copies an image Uri into private app storage (scaled down to <= 1280px max dimension)
     * so offline chat history renders thumbnails reliably and payloads remain lightweight (< 2MB).
     */
    suspend fun persistCompressedAttachment(uri: Uri): Pair<String, Bitmap>? =
        withContext(Dispatchers.IO) {
            try {
                val bitmap = decodeScaledBitmap(uri, maxDimension = 1280) ?: return@withContext null
                val dir = File(context.filesDir, "attachments").apply { mkdirs() }
                val outFile = File(dir, "att_${System.currentTimeMillis()}.jpg")
                FileOutputStream(outFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 86, fos)
                }
                outFile.absolutePath to bitmap
            } catch (_: Exception) {
                null
            }
        }

    private fun decodeScaledBitmap(uri: Uri, maxDimension: Int): Bitmap? {
        val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
        }
        val rawWidth = boundsOptions.outWidth
        val rawHeight = boundsOptions.outHeight
        if (rawWidth <= 0 || rawHeight <= 0) return null

        var sampleSize = 1
        while (max(rawWidth / sampleSize, rawHeight / sampleSize) > maxDimension * 2) {
            sampleSize *= 2
        }

        val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: return null

        val largest = max(decoded.width, decoded.height)
        return if (largest > maxDimension) {
            val scale = maxDimension.toFloat() / largest.toFloat()
            val scaled = Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true
            )
            if (scaled != decoded) decoded.recycle()
            scaled
        } else {
            decoded
        }
    }

    suspend fun inspectFileUri(uri: Uri): PendingFileAttachment? = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            var name = "Attached_File"
            var size = 0L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        val queried = cursor.getString(nameIdx)
                        if (!queried.isNullOrBlank()) name = queried
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
            val mime = resolver.getType(uri) ?: guessMimeTypeFromName(name)
            PendingFileAttachment(
                uri = uri,
                displayName = name,
                mimeType = mime,
                sizeBytes = size
            )
        } catch (_: Exception) {
            null
        }
    }

    suspend fun loadFilePayload(attachment: PendingFileAttachment): LoadedFilePayload? =
        withContext(Dispatchers.IO) {
            try {
                val mime = attachment.mimeType.lowercase()
                val lowerName = attachment.displayName.lowercase()

                // 1. If user picked an image via the file picker, handle it as a compressed visual attachment
                if (mime.startsWith("image/")) {
                    val saved = persistCompressedAttachment(attachment.uri) ?: return@withContext null
                    return@withContext LoadedFilePayload(
                        displayName = attachment.displayName,
                        mimeType = "image/jpeg",
                        bitmap = saved.second,
                        savedImagePath = saved.first
                    )
                }

                // 2. Text & code files -> read UTF-8 cleanly (up to 40,000 chars)
                val isTextFile = mime.startsWith("text/") ||
                    mime in setOf("application/json", "application/xml", "application/javascript") ||
                    lowerName.endsWith(".txt") || lowerName.endsWith(".md") ||
                    lowerName.endsWith(".json") || lowerName.endsWith(".csv") ||
                    lowerName.endsWith(".xml") || lowerName.endsWith(".html") ||
                    lowerName.endsWith(".kt") || lowerName.endsWith(".java") ||
                    lowerName.endsWith(".py") || lowerName.endsWith(".js") ||
                    lowerName.endsWith(".ts") || lowerName.endsWith(".c") ||
                    lowerName.endsWith(".cpp") || lowerName.endsWith(".gradle") ||
                    lowerName.endsWith(".yml") || lowerName.endsWith(".yaml") ||
                    lowerName.endsWith(".log") || lowerName.endsWith(".sql")

                if (isTextFile) {
                    val text = context.contentResolver.openInputStream(attachment.uri)?.use { stream ->
                        stream.bufferedReader(Charsets.UTF_8).readText().take(40_000)
                    }.orEmpty()
                    return@withContext LoadedFilePayload(
                        displayName = attachment.displayName,
                        mimeType = mime,
                        textContent = text
                    )
                }

                // 3. PDF / audio / supported inline media (cap at 6MB to stay well under 20MB limit)
                val maxBytes = 6 * 1024 * 1024
                val bytes = context.contentResolver.openInputStream(attachment.uri)?.use { stream ->
                    val buffer = stream.readBytes()
                    if (buffer.size <= maxBytes) buffer else buffer.copyOf(maxBytes)
                } ?: return@withContext null

                LoadedFilePayload(
                    displayName = attachment.displayName,
                    mimeType = mime.ifBlank { "application/octet-stream" },
                    inlineBytes = bytes
                )
            } catch (_: Exception) {
                null
            }
        }

    private fun guessMimeTypeFromName(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".txt") || lower.endsWith(".log") -> "text/plain"
            lower.endsWith(".md") -> "text/markdown"
            lower.endsWith(".csv") -> "text/csv"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".html") || lower.endsWith(".htm") -> "text/html"
            lower.endsWith(".xml") -> "application/xml"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            else -> "application/octet-stream"
        }
    }
}
