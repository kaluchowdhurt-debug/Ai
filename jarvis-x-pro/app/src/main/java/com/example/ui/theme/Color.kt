package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Core Sleek Dark Studio Palette (Electron-inspired)
val StudioObsidian = Color(0xFF0B0F17)
val StudioPanelSlate = Color(0xFF111827)
val StudioCardSlate = Color(0xFF161F30)
val StudioElevatedSlate = Color(0xFF1E293B)
val StudioHighestSlate = Color(0xFF263348)
val StudioHairline = Color(0xFF263348)
val StudioSubtleBorder = Color(0xFF334155)

// Electric Cyan & Semantic Accents
val ElectricCyan = Color(0xFF22D3EE)
val ElectricCyanDim = Color(0xFF0E7490)
val ElectricCyanContainer = Color(0xFF0B2F3B)
val ElectricInk = Color(0xFF04151D)

val SoftCobalt = Color(0xFF60A5FA)
val SoftCobaltContainer = Color(0xFF172554)

val AgentEmerald = Color(0xFF34D399)
val AgentEmeraldContainer = Color(0xFF063729)

val StudioCoral = Color(0xFFFB7185)
val StudioCoralContainer = Color(0xFF3F131F)

val StudioAmber = Color(0xFFFBBF24)

// Typography Ink Tokens
val InkPrimary = Color(0xFFF1F5F9)
val InkSecondary = Color(0xFF94A3B8)
val InkMuted = Color(0xFF64748B)

// Syntax Highlighting Tokens for Live Code Cards
val SyntaxKeyword = Color(0xFF38BDF8)
val SyntaxString = Color(0xFF34D399)
val SyntaxNumber = Color(0xFFFBBF24)
val SyntaxComment = Color(0xFF64748B)
val SyntaxType = Color(0xFFC084FC)
val SyntaxFunction = Color(0xFF60A5FA)
val SyntaxPlain = Color(0xFFE2E8F0)
val CodeSurface = Color(0xFF090D14)
val CodeHeaderSurface = Color(0xFF131B2A)

// Language-Specific Program Color Themes
data class CodeLanguagePalette(
    val displayName: String,
    val primaryAccent: Color,
    val secondaryAccent: Color,
    val headerSurface: Color,
    val cardSurface: Color,
    val borderColor: Color,
    val keywordColor: Color,
    val stringColor: Color,
    val typeColor: Color
)

private val PythonPalette = CodeLanguagePalette(
    displayName = "PYTHON",
    primaryAccent = Color(0xFFFFD43B),
    secondaryAccent = Color(0xFF4B8BBE),
    headerSurface = Color(0xFF101D2C),
    cardSurface = Color(0xFF091019),
    borderColor = Color(0xFF3776AB),
    keywordColor = Color(0xFFFFD43B),
    stringColor = Color(0xFF6EE7B7),
    typeColor = Color(0xFF60A5FA)
)

private val CppPalette = CodeLanguagePalette(
    displayName = "C++",
    primaryAccent = Color(0xFF659AD2),
    secondaryAccent = Color(0xFF38BDF8),
    headerSurface = Color(0xFF0E1B2E),
    cardSurface = Color(0xFF080E18),
    borderColor = Color(0xFF2B6CB0),
    keywordColor = Color(0xFF659AD2),
    stringColor = Color(0xFF34D399),
    typeColor = Color(0xFF93C5FD)
)

private val CPalette = CodeLanguagePalette(
    displayName = "C",
    primaryAccent = Color(0xFF5C9CE6),
    secondaryAccent = Color(0xFFA8C7FA),
    headerSurface = Color(0xFF0F1A2B),
    cardSurface = Color(0xFF080D16),
    borderColor = Color(0xFF3B82F6),
    keywordColor = Color(0xFF60A5FA),
    stringColor = Color(0xFF4ADE80),
    typeColor = Color(0xFF93C5FD)
)

private val JavaPalette = CodeLanguagePalette(
    displayName = "JAVA",
    primaryAccent = Color(0xFFF89820),
    secondaryAccent = Color(0xFFFB7185),
    headerSurface = Color(0xFF231710),
    cardSurface = Color(0xFF120C09),
    borderColor = Color(0xFFD97706),
    keywordColor = Color(0xFFF89820),
    stringColor = Color(0xFF6EE7B7),
    typeColor = Color(0xFFFDA4AF)
)

private val KotlinPalette = CodeLanguagePalette(
    displayName = "KOTLIN",
    primaryAccent = Color(0xFFA97BFF),
    secondaryAccent = Color(0xFFF88909),
    headerSurface = Color(0xFF1B142C),
    cardSurface = Color(0xFF0E0A17),
    borderColor = Color(0xFF7F52FF),
    keywordColor = Color(0xFFC084FC),
    stringColor = Color(0xFF34D399),
    typeColor = Color(0xFFFDBA74)
)

private val JavaScriptPalette = CodeLanguagePalette(
    displayName = "JAVASCRIPT",
    primaryAccent = Color(0xFFF7DF1E),
    secondaryAccent = Color(0xFFFBBF24),
    headerSurface = Color(0xFF221E0E),
    cardSurface = Color(0xFF121008),
    borderColor = Color(0xFFCA8A04),
    keywordColor = Color(0xFFF7DF1E),
    stringColor = Color(0xFF6EE7B7),
    typeColor = Color(0xFFFDE047)
)

private val TypeScriptPalette = CodeLanguagePalette(
    displayName = "TYPESCRIPT",
    primaryAccent = Color(0xFF3178C6),
    secondaryAccent = Color(0xFF60A5FA),
    headerSurface = Color(0xFF0E1B2B),
    cardSurface = Color(0xFF080E17),
    borderColor = Color(0xFF3178C6),
    keywordColor = Color(0xFF60A5FA),
    stringColor = Color(0xFF34D399),
    typeColor = Color(0xFF38BDF8)
)

private val HtmlPalette = CodeLanguagePalette(
    displayName = "HTML",
    primaryAccent = Color(0xFFFF6B4A),
    secondaryAccent = Color(0xFFFDBA74),
    headerSurface = Color(0xFF261410),
    cardSurface = Color(0xFF140B09),
    borderColor = Color(0xFFE34F26),
    keywordColor = Color(0xFFFF6B4A),
    stringColor = Color(0xFFFDE047),
    typeColor = Color(0xFFFDBA74)
)

private val CssPalette = CodeLanguagePalette(
    displayName = "CSS",
    primaryAccent = Color(0xFF38BDF8),
    secondaryAccent = Color(0xFFC084FC),
    headerSurface = Color(0xFF0E1D2D),
    cardSurface = Color(0xFF08101A),
    borderColor = Color(0xFF0284C7),
    keywordColor = Color(0xFF38BDF8),
    stringColor = Color(0xFFF472B6),
    typeColor = Color(0xFFC084FC)
)

private val SqlPalette = CodeLanguagePalette(
    displayName = "SQL",
    primaryAccent = Color(0xFF34D399),
    secondaryAccent = Color(0xFF2DD4BF),
    headerSurface = Color(0xFF0C221C),
    cardSurface = Color(0xFF071310),
    borderColor = Color(0xFF10B981),
    keywordColor = Color(0xFF34D399),
    stringColor = Color(0xFFFBBF24),
    typeColor = Color(0xFF5EEAD4)
)

private val ShellPalette = CodeLanguagePalette(
    displayName = "SHELL",
    primaryAccent = Color(0xFF4ADE80),
    secondaryAccent = Color(0xFF22C55E),
    headerSurface = Color(0xFF0C2014),
    cardSurface = Color(0xFF07120B),
    borderColor = Color(0xFF16A34A),
    keywordColor = Color(0xFF4ADE80),
    stringColor = Color(0xFF86EFAC),
    typeColor = Color(0xFF34D399)
)

private val RustPalette = CodeLanguagePalette(
    displayName = "RUST",
    primaryAccent = Color(0xFFF97316),
    secondaryAccent = Color(0xFFFDBA74),
    headerSurface = Color(0xFF24150E),
    cardSurface = Color(0xFF130B07),
    borderColor = Color(0xFFEA580C),
    keywordColor = Color(0xFFFB923C),
    stringColor = Color(0xFF6EE7B7),
    typeColor = Color(0xFFFED7AA)
)

private val GoPalette = CodeLanguagePalette(
    displayName = "GO",
    primaryAccent = Color(0xFF00ADD8),
    secondaryAccent = Color(0xFF67E8F9),
    headerSurface = Color(0xFF0B2028),
    cardSurface = Color(0xFF071116),
    borderColor = Color(0xFF0891B2),
    keywordColor = Color(0xFF22D3EE),
    stringColor = Color(0xFF34D399),
    typeColor = Color(0xFFA5F3FC)
)

private val CSharpPalette = CodeLanguagePalette(
    displayName = "C#",
    primaryAccent = Color(0xFFC084FC),
    secondaryAccent = Color(0xFF818CF8),
    headerSurface = Color(0xFF1E132B),
    cardSurface = Color(0xFF100A17),
    borderColor = Color(0xFF9333EA),
    keywordColor = Color(0xFFC084FC),
    stringColor = Color(0xFF34D399),
    typeColor = Color(0xFFA5B4FC)
)

private val DartPalette = CodeLanguagePalette(
    displayName = "DART",
    primaryAccent = Color(0xFF40C4FF),
    secondaryAccent = Color(0xFF22D3EE),
    headerSurface = Color(0xFF0B1F2E),
    cardSurface = Color(0xFF071119),
    borderColor = Color(0xFF0284C7),
    keywordColor = Color(0xFF40C4FF),
    stringColor = Color(0xFF6EE7B7),
    typeColor = Color(0xFF7DD3FC)
)

private val SwiftPalette = CodeLanguagePalette(
    displayName = "SWIFT",
    primaryAccent = Color(0xFFFF6D3F),
    secondaryAccent = Color(0xFFFCA5A5),
    headerSurface = Color(0xFF261410),
    cardSurface = Color(0xFF140B08),
    borderColor = Color(0xFFF05138),
    keywordColor = Color(0xFFFF7A50),
    stringColor = Color(0xFF6EE7B7),
    typeColor = Color(0xFFFDA4AF)
)

private val PhpPalette = CodeLanguagePalette(
    displayName = "PHP",
    primaryAccent = Color(0xFFA5B4FC),
    secondaryAccent = Color(0xFF818CF8),
    headerSurface = Color(0xFF16182C),
    cardSurface = Color(0xFF0B0C18),
    borderColor = Color(0xFF6366F1),
    keywordColor = Color(0xFFA5B4FC),
    stringColor = Color(0xFF6EE7B7),
    typeColor = Color(0xFFC7D2FE)
)

private val DataFormatPalette = CodeLanguagePalette(
    displayName = "JSON",
    primaryAccent = Color(0xFFF472B6),
    secondaryAccent = Color(0xFF38BDF8),
    headerSurface = Color(0xFF241322),
    cardSurface = Color(0xFF130A12),
    borderColor = Color(0xFFDB2777),
    keywordColor = Color(0xFFF472B6),
    stringColor = Color(0xFF34D399),
    typeColor = Color(0xFF38BDF8)
)

private val DefaultCodePalette = CodeLanguagePalette(
    displayName = "CODE",
    primaryAccent = ElectricCyan,
    secondaryAccent = SoftCobalt,
    headerSurface = CodeHeaderSurface,
    cardSurface = CodeSurface,
    borderColor = ElectricCyanDim,
    keywordColor = SyntaxKeyword,
    stringColor = SyntaxString,
    typeColor = SyntaxType
)

fun codePaletteForLanguage(language: String): CodeLanguagePalette {
    val norm = language.trim().lowercase()
    return when (norm) {
        "python", "py" -> PythonPalette
        "cpp", "c++", "cc", "cxx", "hpp" -> CppPalette
        "c", "h" -> CPalette
        "java" -> JavaPalette
        "kotlin", "kt", "kts" -> KotlinPalette
        "javascript", "js", "jsx", "mjs" -> JavaScriptPalette
        "typescript", "ts", "tsx" -> TypeScriptPalette
        "html", "htm", "xml", "svg" -> HtmlPalette.copy(displayName = norm.uppercase())
        "css", "scss", "sass", "less" -> CssPalette.copy(displayName = norm.uppercase())
        "sql", "mysql", "postgres", "postgresql", "sqlite" -> SqlPalette.copy(displayName = norm.uppercase())
        "bash", "sh", "shell", "zsh", "cmd", "powershell", "ps1" -> ShellPalette.copy(displayName = norm.uppercase())
        "rust", "rs" -> RustPalette
        "go", "golang" -> GoPalette
        "cs", "csharp", "c#" -> CSharpPalette
        "dart", "flutter" -> DartPalette
        "swift" -> SwiftPalette
        "php" -> PhpPalette
        "json", "yaml", "yml", "toml" -> DataFormatPalette.copy(displayName = norm.uppercase())
        else -> DefaultCodePalette.copy(
            displayName = norm.ifBlank { "code" }.uppercase()
        )
    }
}
