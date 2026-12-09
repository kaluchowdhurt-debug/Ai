package com.example.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.StudioHighestSlate
import com.example.ui.theme.SyntaxComment
import com.example.ui.theme.SyntaxKeyword
import com.example.ui.theme.SyntaxNumber
import com.example.ui.theme.SyntaxPlain
import com.example.ui.theme.SyntaxString
import com.example.ui.theme.SyntaxType

sealed interface MessageSegment {
    data class Prose(val text: String) : MessageSegment
    data class CodeBlock(
        val language: String,
        val code: String,
        val isStreamingOpen: Boolean = false
    ) : MessageSegment
}

fun parseMessageSegments(rawText: String): List<MessageSegment> {
    if (rawText.isEmpty()) return emptyList()
    val segments = mutableListOf<MessageSegment>()
    val fenceRegex = Regex("```([a-zA-Z0-9_+#.-]*)\\s*\\n?([\\s\\S]*?)```")
    var cursor = 0

    for (match in fenceRegex.findAll(rawText)) {
        if (match.range.first > cursor) {
            val prose = rawText.substring(cursor, match.range.first).trim()
            if (prose.isNotEmpty()) segments.add(MessageSegment.Prose(prose))
        }
        val lang = match.groupValues[1].ifBlank { "code" }
        val body = match.groupValues[2].trimEnd('\n')
        segments.add(MessageSegment.CodeBlock(language = lang, code = body))
        cursor = match.range.last + 1
    }

    if (cursor < rawText.length) {
        val tail = rawText.substring(cursor)
        val openFenceIdx = tail.indexOf("```")
        if (openFenceIdx >= 0) {
            val before = tail.substring(0, openFenceIdx).trim()
            if (before.isNotEmpty()) segments.add(MessageSegment.Prose(before))
            val afterFence = tail.substring(openFenceIdx + 3)
            val newlineIdx = afterFence.indexOf('\n')
            val lang = if (newlineIdx >= 0) afterFence.substring(0, newlineIdx).trim().ifBlank { "code" } else "code"
            val partialCode = if (newlineIdx >= 0) afterFence.substring(newlineIdx + 1) else ""
            segments.add(
                MessageSegment.CodeBlock(
                    language = lang,
                    code = partialCode,
                    isStreamingOpen = true
                )
            )
        } else {
            val prose = tail.trim()
            if (prose.isNotEmpty()) segments.add(MessageSegment.Prose(prose))
        }
    }
    return segments
}

private val CODE_KEYWORDS = setOf(
    "fun", "val", "var", "class", "object", "interface", "data", "sealed",
    "return", "if", "else", "when", "for", "while", "try", "catch", "finally",
    "import", "package", "private", "public", "override", "suspend", "true", "false", "null",
    "def", "async", "await", "const", "let", "function", "export", "from", "new",
    "SELECT", "FROM", "WHERE", "INSERT", "UPDATE", "DELETE", "CREATE", "TABLE", "ORDER", "BY"
)

private val TOKEN_REGEX = Regex(
    "(//[^\\n]*|#[^\\n]*|/\\*[\\s\\S]*?\\*/)|" +
        "(\"(?:\\\\.|[^\"\\\\])*\"|'(?:\\\\.|[^'\\\\])*')|" +
        "(@[A-Za-z_][A-Za-z0-9_]*)|" +
        "(\\b\\d+(?:\\.\\d+)?\\b)|" +
        "(\\b[A-Z][A-Za-z0-9_]*\\b)|" +
        "(\\b[A-Za-z_][A-Za-z0-9_]*\\b)"
)

fun highlightCodeSyntax(code: String): AnnotatedString = buildAnnotatedString {
    append(code)
    addStyle(SpanStyle(color = SyntaxPlain), 0, code.length)

    for (match in TOKEN_REGEX.findAll(code)) {
        val start = match.range.first
        val end = match.range.last + 1
        val value = match.value
        val color: Color? = when {
            match.groups[1] != null -> SyntaxComment
            match.groups[2] != null -> SyntaxString
            match.groups[3] != null -> ElectricCyan
            match.groups[4] != null -> SyntaxNumber
            value in CODE_KEYWORDS -> SyntaxKeyword
            match.groups[5] != null -> SyntaxType
            else -> null
        }
        if (color != null) {
            val weight = if (value in CODE_KEYWORDS) FontWeight.SemiBold else FontWeight.Normal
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
                SpanStyle(color = ElectricCyan, fontWeight = FontWeight.SemiBold),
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
            addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), start, length)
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
