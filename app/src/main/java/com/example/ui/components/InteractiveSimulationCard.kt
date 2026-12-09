package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AgentEmerald
import com.example.ui.theme.AgentEmeraldContainer
import com.example.ui.theme.CodeSurface
import com.example.ui.theme.CodeTextStyle
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.InkPrimary
import com.example.ui.theme.InkSecondary
import com.example.ui.theme.StudioHairline
import com.example.ui.theme.StudioHighestSlate
import com.example.ui.theme.StudioPanelSlate
import kotlin.math.PI
import kotlin.math.pow

@Composable
fun MarkdownTableView(
    headers: List<String>,
    rows: List<List<String>>,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("markdown_table")
    ) {
        // Header Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            headers.forEachIndexed { idx, header ->
                Text(
                    text = header.replace("`", ""),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = InkPrimary,
                    modifier = Modifier.weight(if (idx == 0 && headers.size == 2) 0.44f else 1f)
                )
                if (idx < headers.lastIndex) Spacer(Modifier.width(10.dp))
            }
        }
        HorizontalDivider(color = StudioHairline, thickness = 1.dp)

        // Data Rows
        rows.forEachIndexed { rowIdx, cells ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.Top
            ) {
                headers.indices.forEach { colIdx ->
                    val cellText = cells.getOrNull(colIdx).orEmpty()
                    val weight = if (colIdx == 0 && headers.size == 2) 0.44f else 1f
                    if (colIdx == 0 && (cellText.startsWith("`") || cellText.contains("(") || cellText.contains("#") || cellText.contains(";"))) {
                        val cleanCode = cellText.replace("`", "").trim()
                        Column(modifier = Modifier.weight(weight)) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = StudioHighestSlate.copy(alpha = 0.78f)
                            ) {
                                Text(
                                    text = cleanCode,
                                    style = CodeTextStyle,
                                    color = InkPrimary,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                    } else {
                        Text(
                            text = formatProseMarkdown(cellText),
                            style = MaterialTheme.typography.bodyMedium,
                            color = InkPrimary.copy(alpha = 0.9f),
                            modifier = Modifier.weight(weight)
                        )
                    }
                    if (colIdx < headers.lastIndex) Spacer(Modifier.width(10.dp))
                }
            }
            if (rowIdx < rows.lastIndex) {
                HorizontalDivider(color = StudioHairline.copy(alpha = 0.55f), thickness = 0.75.dp)
            }
        }
    }
}

@Composable
fun LiveSimulationCard(
    spec: LiveSimulationSpec,
    modifier: Modifier = Modifier
) {
    val inputMap = remember(spec) {
        mutableStateMapOf<String, String>().apply {
            spec.inputs.forEach { inp ->
                put(inp.key, formatCompactNumber(inp.defaultValue))
            }
        }
    }

    val numericValues = spec.inputs.map { inp ->
        inputMap[inp.key]?.trim()?.toDoubleOrNull() ?: 0.0
    }
    val computedResult = computeSimulationResult(spec.operation, numericValues)

    val renderedOutput = spec.outputLines.joinToString("\n") { template ->
        var line = template.replace("{result}", computedResult)
        spec.inputs.forEach { inp ->
            val shown = inputMap[inp.key]?.ifBlank { "0" } ?: "0"
            line = line.replace("{${inp.key}}", shown)
        }
        line
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_simulation_card")
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = StudioPanelSlate.copy(alpha = 0.92f),
            border = BorderStroke(1.dp, StudioHairline)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    spec.inputs.forEach { inp ->
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = inp.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = InkSecondary
                            )
                            Spacer(Modifier.height(6.dp))
                            OutlinedTextField(
                                value = inputMap[inp.key].orEmpty(),
                                onValueChange = { next ->
                                    if (next.length <= 12) {
                                        inputMap[inp.key] = next
                                    }
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                shape = RoundedCornerShape(12.dp),
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = InkPrimary),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = CodeSurface,
                                    unfocusedContainerColor = CodeSurface,
                                    focusedBorderColor = ElectricCyan,
                                    unfocusedBorderColor = StudioHairline,
                                    cursorColor = ElectricCyan
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = StudioHairline, thickness = 1.dp)
                Spacer(Modifier.height(12.dp))

                Text(
                    text = "Console output",
                    style = MaterialTheme.typography.labelLarge,
                    color = InkSecondary
                )
                Spacer(Modifier.height(8.dp))

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = AgentEmeraldContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, AgentEmerald.copy(alpha = 0.25f))
                ) {
                    Text(
                        text = renderedOutput,
                        style = CodeTextStyle,
                        color = AgentEmerald,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(AgentEmeraldContainer.copy(alpha = 0.2f))
                            .padding(14.dp)
                    )
                }
            }
        }

        if (spec.hint.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = spec.hint,
                style = MaterialTheme.typography.bodyMedium,
                color = InkPrimary.copy(alpha = 0.88f)
            )
        }
    }
}

private fun computeSimulationResult(operation: String, values: List<Double>): String {
    val a = values.getOrElse(0) { 0.0 }
    val b = values.getOrElse(1) { 0.0 }
    val c = values.getOrElse(2) { 0.0 }

    when (operation) {
        "even_odd" -> {
            val n = a.toLong()
            return if (n % 2L == 0L) "Even" else "Odd"
        }
        "prime_check" -> {
            val n = a.toLong()
            if (n < 2L) return "Not Prime"
            var i = 2L
            while (i * i <= n) {
                if (n % i == 0L) return "Not Prime"
                i++
            }
            return "Prime"
        }
        "table", "multiplication_table" -> {
            val n = a.toLong()
            return (1..10).joinToString("\n") { k -> "$n x $k = ${n * k}" }
        }
        "fibonacci" -> {
            val count = a.toInt().coerceIn(1, 15)
            val seq = mutableListOf<Long>()
            var f0 = 0L
            var f1 = 1L
            repeat(count) {
                seq.add(f0)
                val next = f0 + f1
                f0 = f1
                f1 = next
            }
            return seq.joinToString(", ")
        }
        "reverse_number" -> {
            val n = a.toLong()
            val sign = if (n < 0) "-" else ""
            val rev = kotlin.math.abs(n).toString().reversed().trimStart('0').ifEmpty { "0" }
            return "$sign$rev"
        }
    }

    val result: Double? = when (operation) {
        "add", "sum", "plus" -> values.sum()
        "subtract", "sub", "minus" -> a - b
        "multiply", "mul", "product" -> a * b
        "divide", "div" -> if (b == 0.0) null else a / b
        "power", "pow" -> a.pow(b.coerceIn(-10.0, 20.0))
        "percent", "percentage" -> if (b == 0.0) null else (a / b) * 100.0
        "celsius_to_fahrenheit", "c_to_f" -> (a * 9.0 / 5.0) + 32.0
        "fahrenheit_to_celsius", "f_to_c" -> (a - 32.0) * 5.0 / 9.0
        "circle_area" -> PI * a * a
        "rectangle_area" -> a * b
        "simple_interest", "si" -> (a * b * c) / 100.0
        "bmi" -> if (b <= 0.0) null else a / (b * b)
        "average", "avg" -> if (values.isEmpty()) 0.0 else values.sum() / values.size
        "discount" -> a - (a * b / 100.0)
        "factorial" -> {
            val n = a.toInt().coerceIn(0, 20)
            var fact = 1L
            for (i in 2..n) fact *= i
            fact.toDouble()
        }
        "sum_to_n" -> {
            val n = a.toInt().coerceIn(0, 100000)
            (n.toLong() * (n.toLong() + 1L) / 2L).toDouble()
        }
        else -> values.sum()
    }

    return if (result == null) "Error (division by 0)" else formatCompactNumber(result)
}

private fun formatCompactNumber(v: Double): String {
    if (v.isNaN() || v.isInfinite()) return "0"
    val asLong = v.toLong()
    return if (v == asLong.toDouble()) {
        asLong.toString()
    } else {
        String.format("%.2f", v).trimEnd('0').trimEnd('.')
    }
}
