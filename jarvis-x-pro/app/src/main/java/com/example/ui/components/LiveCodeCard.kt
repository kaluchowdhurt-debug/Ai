package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.CodeLanguagePalette
import com.example.ui.theme.CodeTextStyle
import com.example.ui.theme.InkMuted
import com.example.ui.theme.MonoBadgeStyle
import com.example.ui.theme.codePaletteForLanguage
import kotlinx.coroutines.delay

@Composable
fun LiveCodeCard(
    language: String,
    code: String,
    isStreamingOpen: Boolean = false,
    onCopied: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    var copiedRecently by remember { mutableStateOf(false) }
    var showExpanded by remember { mutableStateOf(false) }

    val palette = remember(language) { codePaletteForLanguage(language) }
    val highlighted = remember(code, palette) { highlightCodeSyntax(code, palette) }
    val lineCount = remember(code) { code.lines().size.coerceAtLeast(1) }

    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(1800L)
            copiedRecently = false
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_code_card"),
        shape = RoundedCornerShape(16.dp),
        color = palette.cardSurface.copy(alpha = 0.94f),
        border = BorderStroke(1.25.dp, palette.borderColor.copy(alpha = 0.72f))
    ) {
        Column {
            // Language-themed sleek program header bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.headerSurface)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(palette.primaryAccent)
                    )
                    Spacer(Modifier.width(5.dp))
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(palette.secondaryAccent.copy(alpha = 0.75f))
                    )
                    Spacer(Modifier.width(10.dp))
                    Surface(
                        color = palette.primaryAccent.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(0.75.dp, palette.primaryAccent.copy(alpha = 0.4f))
                    ) {
                        Text(
                            text = palette.displayName,
                            style = MonoBadgeStyle,
                            color = palette.primaryAccent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isStreamingOpen) "writing…" else "$lineCount ln",
                        style = MonoBadgeStyle,
                        color = palette.secondaryAccent.copy(alpha = 0.75f)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(code))
                            copiedRecently = true
                            onCopied()
                        },
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("copy_code_button")
                    ) {
                        Icon(
                            imageVector = if (copiedRecently) Icons.Rounded.Check else Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.action_copy_code),
                            tint = if (copiedRecently) AgentEmerald else palette.primaryAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = { showExpanded = true },
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("expand_code_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.OpenInFull,
                            contentDescription = stringResource(R.string.action_expand_code),
                            tint = palette.secondaryAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            HorizontalDivider(color = palette.borderColor.copy(alpha = 0.4f), thickness = 1.dp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            ) {
                val lineNumbers = remember(lineCount) {
                    (1..lineCount).joinToString("\n")
                }
                Text(
                    text = lineNumbers,
                    style = CodeTextStyle,
                    color = palette.primaryAccent.copy(alpha = 0.42f),
                    modifier = Modifier.padding(end = 12.dp)
                )
                SelectionContainer {
                    Text(
                        text = highlighted,
                        style = CodeTextStyle
                    )
                }
            }
        }
    }

    if (showExpanded) {
        ExpandedCodeSheet(
            palette = palette,
            code = code,
            highlighted = highlighted,
            onCopy = {
                clipboard.setText(AnnotatedString(code))
                onCopied()
            },
            onDismiss = { showExpanded = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpandedCodeSheet(
    palette: CodeLanguagePalette,
    code: String,
    highlighted: AnnotatedString,
    onCopy: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.cardSurface,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.headerSurface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Program View",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.width(10.dp))
                    Surface(
                        color = palette.primaryAccent.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = palette.displayName,
                            style = MonoBadgeStyle,
                            color = palette.primaryAccent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
                Row {
                    IconButton(onClick = onCopy) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.action_copy_code),
                            tint = palette.primaryAccent
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close code inspector",
                            tint = InkMuted
                        )
                    }
                }
            }
            HorizontalDivider(color = palette.borderColor.copy(alpha = 0.45f))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 240.dp, max = 520.dp)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                SelectionContainer {
                    Text(
                        text = highlighted,
                        style = CodeTextStyle
                    )
                }
            }
        }
    }
}
