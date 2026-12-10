package com.example.device

import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object JarvisFiles {
    private const val MAX_TEXT_BYTES = 200_000
    private const val MAX_DOWNLOAD_BYTES = 50L * 1024L * 1024L

    private fun directory(context: Context): File = File(context.filesDir, "jarvis_files")

    private fun workspaceFile(context: Context, name: String): File? {
        if (name.isBlank() || name.toByteArray().size > 220 || name.startsWith('.') || name.endsWith(".new") || name.endsWith(".bak") ||
            name.any { it in "/\\" || it.isISOControl() }
        ) return null
        val root = directory(context)
        val file = File(root, name)
        return file.takeIf { it.canonicalFile.parentFile == root.canonicalFile }
    }

    suspend fun execute(context: Context, action: AgentToolAction, callbacks: JarvisHostCallbacks?): ToolExecutionResult {
        if (action.tool == "files.search") {
            val matches = withContext(Dispatchers.IO) {
                val query = action.param("query", "path")
                directory(context).listFiles()?.asSequence()
                    ?.filter { it.isFile && !it.name.startsWith('.') && !it.name.endsWith(".new") &&
                        !it.name.endsWith(".bak") && it.name.contains(query, ignoreCase = true) }
                    ?.sortedBy { it.name }?.take(40)?.map { "${it.name} · ${it.length()} B" }?.toList().orEmpty()
            }
            return action.completed(
                if (matches.isEmpty()) "No workspace files matched." else "Found workspace files.",
                matches.joinToString("\n")
            )
        }

        if (action.tool == "files.download") return download(context, action)
        val name = action.param("path", "filename", "name")
        if (name.isBlank() && action.tool != "files.write") {
            return if (callbacks?.onRequestFilePicker() == true) {
                action.needsConfirmation("Choose the file in the Android picker.")
            } else action.unavailable("The Android file picker needs the JARVIS app to be open.")
        }
        val file = workspaceFile(context, name)
            ?: return action.failed("Use a single workspace filename, without directory paths.")
        return when (action.tool) {
            "files.open" -> open(context, action, file)
            "files.read" -> withContext(Dispatchers.IO) {
                if (!file.isFile) return@withContext action.failed("No workspace file named ${file.name}.")
                val buffer = CharArray(3500)
                val length = file.bufferedReader().use { it.read(buffer) }
                val excerpt = if (length > 0) String(buffer, 0, length) else ""
                val truncated = if (file.length() > excerpt.toByteArray().size) " Showing the first $length characters." else ""
                action.completed("Read ${file.name} (${file.length()} bytes).$truncated", excerpt)
            }
            "files.write" -> withContext(Dispatchers.IO) { write(action, file) }
            else -> action.unavailable("No workspace file handler is registered.")
        }
    }

    private fun open(context: Context, action: AgentToolAction, file: File): ToolExecutionResult {
        if (!file.isFile) return action.failed("No workspace file named ${file.name}.")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: "application/octet-stream"
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, type)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
            action.completed("Android accepted the request to open ${file.name}.")
        } catch (_: android.content.ActivityNotFoundException) {
            action.unavailable("Install an Android viewer for $type, or use Read File for text.")
        }
    }

    private fun write(action: AgentToolAction, file: File): ToolExecutionResult {
        val content = (action.params["content"] ?: action.params["text"])?.toByteArray()
            ?: return action.failed("Provide the content to save.")
        if (content.size > MAX_TEXT_BYTES) return action.failed("Workspace text writes are limited to 200 KB.")
        if (file.exists() && action.param("overwrite") != "true") {
            return action.needsConfirmation("${file.name} exists. Request an overwrite explicitly or choose another name.")
        }
        file.parentFile?.mkdirs()
        val atomic = AtomicFile(file)
        val stream = atomic.startWrite()
        try {
            stream.write(content)
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            atomic.failWrite(stream)
            throw error
        }
        return if (file.length() == content.size.toLong() && file.readBytes().contentEquals(content)) {
            action.completed("Saved ${file.name} (${content.size} bytes).")
        } else action.failed("Could not verify the saved file.")
    }

    private suspend fun download(context: Context, action: AgentToolAction): ToolExecutionResult {
        val url = JarvisHttp.url(action.param("url")) ?: return action.failed("Provide a public HTTPS download URL.")
        val name = action.param("path", "filename").ifBlank {
            url.pathSegments.lastOrNull()?.takeIf { it.isNotBlank() && '.' in it } ?: "download.bin"
        }
        val target = workspaceFile(context, name) ?: return action.failed("Use a single workspace filename.")
        if (target.exists()) return action.needsConfirmation("${target.name} already exists. Choose a different download filename.")
        return JarvisHttp.get(url) { response, cancelled ->
            if (!response.isSuccessful) throw IOException("Download server returned HTTP ${response.code}.")
            val body = response.body ?: throw IOException("The server returned no file.")
            if (body.contentLength() > MAX_DOWNLOAD_BYTES) throw IOException("Download exceeds 50 MB.")
            val dir = directory(context).apply { mkdirs() }
            val temporary = File.createTempFile(".download-", ".partial", dir)
            try {
                var size = 0L
                body.byteStream().use { input ->
                    temporary.outputStream().use { output ->
                        val buffer = ByteArray(16_384)
                        while (true) {
                            if (cancelled()) throw InterruptedIOException("Download cancelled.")
                            val count = input.read(buffer)
                            if (count == -1) break
                            size += count
                            if (size > MAX_DOWNLOAD_BYTES) throw IOException("Download exceeds 50 MB.")
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }
                if (cancelled()) throw InterruptedIOException("Download cancelled.")
                if (body.contentLength() >= 0 && size != body.contentLength()) throw IOException("Incomplete download.")
                if (target.exists() || !temporary.renameTo(target) || !target.isFile || target.length() != size) {
                    throw IOException("Could not verify the downloaded file.")
                }
                action.completed("Downloaded ${target.name} ($size bytes) into workspace.")
            } finally {
                temporary.delete()
            }
        }
    }
}
