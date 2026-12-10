package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.device.AgentToolAction
import com.example.device.AutonomousActionEngine
import com.example.ui.theme.CodeLanguagePalette
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.StudioHighestSlate
import com.example.ui.theme.SyntaxComment
import com.example.ui.theme.SyntaxNumber
import com.example.ui.theme.SyntaxPlain
import com.example.ui.theme.codePaletteForLanguage
import org.json.JSONObject

data class SimulationInputSpec(
    val key: String,
    val label: String,
    val defaultValue: Double
)

data class LiveSimulationSpec(
    val title: String,
    val inputs: List<SimulationInputSpec>,
    val operation: String,
    val outputLines: List<String>,
    val hint: String
)

sealed interface MessageSegment {
    data class Prose(val text: String) : MessageSegment
    data class CodeBlock(
        val language: String,
        val code: String,
        val isStreamingOpen: Boolean = false
    ) : MessageSegment
    data class TableBlock(
        val headers: List<String>,
        val rows: List<List<String>>
    ) : MessageSegment
    data class SimulationBlock(
        val spec: LiveSimulationSpec
    ) : MessageSegment
    data class ActionBlock(
        val action: AgentToolAction,
        val rawJson: String
    ) : MessageSegment
    data object ActionPending : MessageSegment
}

fun parseMessageSegments(rawText: String): List<MessageSegment> {
    if (rawText.isEmpty()) return emptyList()
    val segments = mutableListOf<MessageSegment>()
    val fenceRegex = Regex("```([a-zA-Z0-9_+#.-]*)\\s*\\n?([\\s\\S]*?)```")
    var cursor = 0

    for (match in fenceRegex.findAll(rawText)) {
        if (match.range.first > cursor) {
            appendProseAndTables(rawText.substring(cursor, match.range.first), segments)
        }
        val lang = match.groupValues[1].trim().ifBlank { "code" }
        val body = match.groupValues[2].trimEnd('\n')
        when {
            lang.equals("simulation", ignoreCase = true) -> {
                val parsed = parseSimulationSpec(body)
                if (parsed != null) {
                    segments.add(MessageSegment.SimulationBlock(parsed))
                }
            }
            lang.equals("action", ignoreCase = true) -> {
                val parsedAction = AutonomousActionEngine.parseActionJson(body)
                if (parsedAction != null) {
                    segments.add(MessageSegment.ActionBlock(action = parsedAction, rawJson = body))
                }
            }
            else -> {
                segments.add(MessageSegment.CodeBlock(language = lang, code = body))
            }
        }
        cursor = match.range.last + 1
    }

    if (cursor < rawText.length) {
        val tail = rawText.substring(cursor)
        val openFenceIdx = tail.indexOf("```")
        if (openFenceIdx >= 0) {
            appendProseAndTables(tail.substring(0, openFenceIdx), segments)
            val afterFence = tail.substring(openFenceIdx + 3)
            val newlineIdx = afterFence.indexOf('\n')
            val lang = if (newlineIdx >= 0) afterFence.substring(0, newlineIdx).trim().ifBlank { "code" } else afterFence.trim()
            val partialCode = if (newlineIdx >= 0) afterFence.substring(newlineIdx + 1) else ""
            when {
                lang.equals("action", ignoreCase = true) -> {
                    segments.add(MessageSegment.ActionPending)
                }
                lang.equals("simulation", ignoreCase = true) -> Unit
                else -> {
                    segments.add(
                        MessageSegment.CodeBlock(
                            language = lang.ifBlank { "code" },
                            code = partialCode,
                            isStreamingOpen = true
                        )
                    )
                }
            }
        } else {
            appendProseAndTables(tail, segments)
        }
    }
    return segments
}

private fun appendProseAndTables(rawChunk: String, out: MutableList<MessageSegment>) {
    val lines = rawChunk.lines()
    val proseBuffer = mutableListOf<String>()
    var i = 0

    fun flushProse() {
        val joined = proseBuffer.joinToString("\n").trim()
        if (joined.isNotEmpty()) {
            out.add(MessageSegment.Prose(joined))
        }
        proseBuffer.clear()
    }

    while (i < lines.size) {
        val current = lines[i].trim()
        val next = lines.getOrNull(i + 1)?.trim().orEmpty()
        if (isTableRow(current) && isTableDivider(next)) {
            flushProse()
            val headers = splitTableCells(current)
            val rows = mutableListOf<List<String>>()
            i += 2
            while (i < lines.size && isTableRow(lines[i].trim())) {
                rows.add(splitTableCells(lines[i].trim()))
                i++
            }
            if (headers.isNotEmpty() && rows.isNotEmpty()) {
                out.add(MessageSegment.TableBlock(headers = headers, rows = rows))
            }
        } else {
            proseBuffer.add(lines[i])
            i++
        }
    }
    flushProse()
}

private fun isTableRow(line: String): Boolean {
    return line.contains("|") && line.count { it == '|' } >= 2
}

private fun isTableDivider(line: String): Boolean {
    if (!line.contains("|") || !line.contains("-")) return false
    val stripped = line.replace("|", "").replace("-", "").replace(":", "").replace(" ", "")
    return stripped.isEmpty()
}

private fun splitTableCells(line: String): List<String> {
    return line.trim()
        .removePrefix("|")
        .removeSuffix("|")
        .split("|")
        .map { it.trim() }
}

private fun parseSimulationSpec(rawJson: String): LiveSimulationSpec? {
    return try {
        val obj = JSONObject(rawJson.trim())
        val title = obj.optString("title", "Live simulation").ifBlank { "Live simulation" }
        val operation = obj.optString("operation", "add").trim().lowercase()
        val hint = obj.optString("hint", "Numbers change karke dekho, output automatically calculate hoga.")
        val inputsArr = obj.optJSONArray("inputs") ?: return null
        val inputs = (0 until inputsArr.length()).mapNotNull { idx ->
            val item = inputsArr.optJSONObject(idx) ?: return@mapNotNull null
            val key = item.optString("key", "").trim()
            val label = item.optString("label", key).trim()
            val def = item.optDouble("default", 0.0)
            if (key.isNotEmpty()) SimulationInputSpec(key, label, def) else null
        }
        if (inputs.isEmpty()) return null
        val outArr = obj.optJSONArray("outputLines")
        val outputLines = if (outArr != null && outArr.length() > 0) {
            (0 until outArr.length()).map { outArr.optString(it, "") }.filter { it.isNotBlank() }
        } else {
            listOf("Result: {result}")
        }
        LiveSimulationSpec(
            title = title,
            inputs = inputs.take(3),
            operation = operation,
            outputLines = outputLines,
            hint = hint
        )
    } catch (_: Exception) {
        null
    }
}

private val CODE_KEYWORDS = setOf(
    "fun", "val", "var", "class", "object", "interface", "data", "sealed", "enum", "struct",
    "return", "if", "else", "when", "switch", "case", "default", "break", "continue",
    "for", "while", "do", "try", "catch", "finally", "throw", "throws",
    "import", "package", "private", "public", "protected", "internal", "static", "final",
    "abstract", "override", "suspend", "extends", "implements", "this", "super", "new",
    "void", "int", "long", "float", "double", "char", "bool", "boolean", "byte", "short",
    "true", "false", "null", "nil", "nullptr",
    "include", "define", "using", "namespace", "std", "cout", "cin", "endl", "printf", "scanf",
    "template", "typename", "virtual", "const", "constexpr", "auto", "sizeof", "typedef",
    "def", "lambda", "elif", "pass", "yield", "with", "as", "in", "not", "and", "or", "is",
    "from", "None", "True", "False", "self", "print", "range", "len",
    "async", "await", "let", "function", "export", "typeof", "instanceof",
    "fn", "mut", "pub", "match", "impl", "trait", "mod", "use", "crate",
    "func", "defer", "go", "chan", "map", "echo",
    "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET",
    "DELETE", "CREATE", "TABLE", "ALTER", "DROP", "JOIN", "LEFT", "INNER", "ON",
    "GROUP", "ORDER", "BY", "LIMIT", "AS", "AND", "OR"
)

private val TOKEN_REGEX = Regex(
    "(//[^\\n]*|#(?:!|[^\\n]*)|/\\*[\\s\\S]*?\\*/|<!--([\\s\\S]*?)-->)|" +
        "(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*'|`(?:\\\\.|[^`\\\\])*`)|" +
        "(@[A-Za-z_][A-Za-z0-9_]*|#include|#define)|" +
        "(\\b\\d+(?:\\.\\d+)?\\b)|" +
        "(</?[A-Za-z][A-Za-z0-9:-]*)|" +
        "(\\b[A-Z][A-Za-z0-9_]*\\b)|" +
        "(\\b[A-Za-z_][A-Za-z0-9_]*\\b)"
)

fun highlightCodeSyntax(
    code: String,
    language: String = "code"
): AnnotatedString = highlightCodeSyntax(code, codePaletteForLanguage(language))

fun highlightCodeSyntax(
    code: String,
    palette: CodeLanguagePalette
): AnnotatedString = buildAnnotatedString {
    append(code)
    addStyle(SpanStyle(color = SyntaxPlain), 0, code.length)

    for (match in TOKEN_REGEX.findAll(code)) {
        val start = match.range.first
        val end = match.range.last + 1
        val value = match.value
        val color: Color? = when {
            match.groups[3] != null -> palette.secondaryAccent
            match.groups[1] != null -> SyntaxComment
            match.groups[2] != null -> palette.stringColor
            match.groups[4] != null -> SyntaxNumber
            match.groups[5] != null -> palette.primaryAccent
            value in CODE_KEYWORDS -> palette.keywordColor
            match.groups[6] != null -> palette.typeColor
            else -> null
        }
        if (color != null) {
            val isBold = value in CODE_KEYWORDS || match.groups[3] != null || match.groups[5] != null
            val weight = if (isBold) FontWeight.SemiBold else FontWeight.Normal
            addStyle(SpanStyle(color = color, fontWeight = weight), start, end)
        }
    }
}

fun formatProseMarkdown(raw: String): AnnotatedString = buildAnnotatedString {
    val lines = raw.lines()
    lines.forEachIndexed { lineIdx, line ->
        val trimmed = line.trimStart()
        val isHeading = trimmed.startsWith("### ") || trimmed.startsWith("## ") || trimmed.startsWith("# ")
        val cleanLine = when {
            trimmed.startsWith("### ") -> trimmed.removePrefix("### ")
            trimmed.startsWith("## ") -> trimmed.removePrefix("## ")
            trimmed.startsWith("# ") -> trimmed.removePrefix("# ")
            trimmed.startsWith("- ") -> "• " + trimmed.removePrefix("- ")
            trimmed.startsWith("* ") -> "• " + trimmed.removePrefix("* ")
            else -> line
        }

        val lineStart = length
        appendInlineStyled(cleanLine)
        if (isHeading) {
            addStyle(
                SpanStyle(
                    color = InkPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                ),
                lineStart,
                length
            )
        }
        if (lineIdx < lines.lastIndex) append('\n')
    }
}

private fun AnnotatedString.Builder.appendInlineStyled(text: String) {
    val inlineRegex = Regex("(\\*\\*[^*]+\\*\\*|`[^`]+`)")
    var idx = 0
    for (m in inlineRegex.findAll(text)) {
        if (m.range.first > idx) {
            append(text.substring(idx, m.range.first))
        }
        val token = m.value
        if (token.startsWith("**") && token.endsWith("**")) {
            val start = length
            append(token.substring(2, token.length - 2))
            addStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = InkPrimary), start, length)
        } else if (token.startsWith("`") && token.endsWith("`")) {
            val start = length
            append(" " + token.substring(1, token.length - 1) + " ")
            addStyle(
                SpanStyle(
                    fontFamily = JetBrainsMonoFamily,
                    color = ElectricCyan,
                    background = StudioHighestSlate
                ),
                start,
                length
            )
        }
        idx = m.range.last + 1
    }
    if (idx < text.length) {
        append(text.substring(idx))
    }
}
