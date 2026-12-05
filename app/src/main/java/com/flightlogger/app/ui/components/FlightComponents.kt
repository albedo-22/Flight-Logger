package com.flightlogger.app.ui.components

import android.app.TimePickerDialog
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flightlogger.app.domain.logic.FlightTimeCalculator
import com.flightlogger.app.domain.logic.RoleMapper
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRule
import com.flightlogger.app.domain.model.RuleTransition
import com.flightlogger.app.ui.theme.LocalFlightColors
import com.flightlogger.app.ui.theme.LocalIsDarkTheme
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Locale

@Composable
private fun flightTextFieldColors() = OutlinedTextFieldDefaults.colors(
    errorTextColor = MaterialTheme.colorScheme.error,
    errorBorderColor = MaterialTheme.colorScheme.error,
    errorLabelColor = MaterialTheme.colorScheme.error,
    errorTrailingIconColor = MaterialTheme.colorScheme.error,
    errorCursorColor = MaterialTheme.colorScheme.error
)

@Composable
fun FlightTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 4,
    isError: Boolean = false,
    supportingText: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = {
            Text(
                text = label,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        },
        placeholder = placeholder?.let {
            {
                Text(
                    text = it,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        isError = isError,
        supportingText = supportingText,
        trailingIcon = trailingIcon,
        visualTransformation = visualTransformation,
        keyboardOptions = keyboardOptions,
        colors = flightTextFieldColors(),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    )
}

fun sanitizeUtcClockInput(raw: String): String {
    val normalized = raw.replace('.', ':').replace(',', ':')
    val colonIndex = normalized.indexOf(':')
    return if (colonIndex >= 0) {
        val before = normalized.substring(0, colonIndex).filter { it.isDigit() }.take(2)
        val after = normalized.substring(colonIndex + 1).filter { it.isDigit() }.take(2)
        "$before:$after"
    } else {
        val digits = normalized.filter { it.isDigit() }.take(4)
        if (digits.length <= 2) {
            digits
        } else {
            "${digits.substring(0, 2)}:${digits.substring(2)}"
        }
    }
}

fun sanitizeDurationInput(raw: String): String {
    val normalized = raw.replace(',', '.')
    var separator: Char? = null
    val before = StringBuilder()
    val after = StringBuilder()

    for (ch in normalized) {
        when {
            ch.isDigit() -> {
                when (separator) {
                    null -> if (before.length < 4) before.append(ch)
                    ':' -> if (after.length < 2) after.append(ch)
                    '.' -> if (after.length < 2) after.append(ch)
                }
            }
            (ch == '.' || ch == ':') && separator == null -> {
                separator = ch
                if (ch == ':' && before.length > 3) {
                    val trimmed = before.substring(0, 3)
                    before.clear()
                    before.append(trimmed)
                }
            }
        }
    }

    return if (separator != null) {
        "$before$separator$after"
    } else {
        before.toString()
    }
}

private fun showNativeTimePicker(
    context: Context,
    isDarkTheme: Boolean,
    initialHour: Int,
    initialMinute: Int,
    onTimeSelected: (hour: Int, minute: Int) -> Unit
) {
    val themeResId = if (isDarkTheme) {
        android.R.style.Theme_Material_Dialog_Alert
    } else {
        android.R.style.Theme_Material_Light_Dialog_Alert
    }
    TimePickerDialog(
        context,
        themeResId,
        { _, hourOfDay, minute -> onTimeSelected(hourOfDay, minute) },
        initialHour.coerceIn(0, 23),
        initialMinute.coerceIn(0, 59),
        true
    ).show()
}

@Composable
fun UtcClockTimeTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    isError: Boolean = false
) {
    val context = LocalContext.current
    val isDarkTheme = LocalIsDarkTheme.current
    var tfv by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }

    LaunchedEffect(value) {
        if (value != tfv.text) {
            tfv = TextFieldValue(value, TextRange(value.length))
        }
    }

    OutlinedTextField(
        value = tfv,
        onValueChange = { incoming ->
            val sanitized = sanitizeUtcClockInput(incoming.text)
            val delta = (sanitized.length - incoming.text.length).coerceAtLeast(0)
            val cursor = (incoming.selection.end + delta).coerceIn(0, sanitized.length)
            tfv = TextFieldValue(text = sanitized, selection = TextRange(cursor))
            if (sanitized != value) {
                onValueChange(sanitized)
            }
        },
        label = {
            Text(
                text = label,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        },
        placeholder = placeholder?.let {
            {
                Text(
                    text = it,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        trailingIcon = {
            IconButton(
                onClick = {
                    val normalized = FlightTimeCalculator.normalizeClockHhmm(tfv.text)
                    val (initHour, initMinute) = if (normalized != null) {
                        val parts = normalized.split(":")
                        parts[0].toInt() to parts[1].toInt()
                    } else {
                        val nowUtc = LocalTime.now(ZoneOffset.UTC)
                        nowUtc.hour to nowUtc.minute
                    }
                    showNativeTimePicker(
                        context = context,
                        isDarkTheme = isDarkTheme,
                        initialHour = initHour,
                        initialMinute = initMinute
                    ) { hour, minute ->
                        val formatted = String.format(Locale.US, "%02d:%02d", hour, minute)
                        tfv = TextFieldValue(formatted, TextRange(formatted.length))
                        onValueChange(formatted)
                    }
                }
            ) {
                Icon(
                    imageVector = Icons.Default.Schedule,
                    contentDescription = "Selecionar horário",
                    modifier = Modifier.size(20.dp)
                )
            }
        },
        singleLine = true,
        isError = isError,
        colors = flightTextFieldColors(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
    )
}

@Composable
fun FormSectionLabel(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(top = 4.dp)
    )
}

@Composable
fun StatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = containerColor
    ) {
        Text(
            text = text,
            color = contentColor,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun ToggleableDurationChip(
    label: String,
    duration: DurationValue,
    modifier: Modifier = Modifier
) {
    var showDecimal by remember { mutableStateOf(false) }
    val display = FlightTimeCalculator.formatDurationDisplay(duration, showDecimal)
    val suffix = if (showDecimal) "h" else ""

    Surface(
        modifier = modifier.clickable { showDecimal = !showDecimal },
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "$display$suffix",
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun DualDurationTextField(
    duration: DurationValue,
    onDurationChange: (DurationValue) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false
) {
    val context = LocalContext.current
    val isDarkTheme = LocalIsDarkTheme.current
    val initialText = if (duration.isEmpty) {
        ""
    } else {
        FlightTimeCalculator.formatDurationDisplay(duration, showDecimal = false)
    }
    var text by remember { mutableStateOf(initialText) }
    var lastSubmitted by remember { mutableStateOf(duration) }
    var baselineDuration by remember { mutableStateOf(duration) }

    LaunchedEffect(duration) {
        if (duration != lastSubmitted) {
            lastSubmitted = duration
            baselineDuration = duration
            text = if (duration.isEmpty) {
                ""
            } else {
                FlightTimeCalculator.formatDurationDisplay(duration, showDecimal = false)
            }
        }
    }

    FlightTextField(
        value = text,
        onValueChange = { raw ->
            val sanitized = sanitizeDurationInput(raw)
            text = sanitized
            if (sanitized.isEmpty()) {
                baselineDuration = DurationValue()
            }
            val parsed = FlightTimeCalculator.parseDurationInputPreservingDual(sanitized, baselineDuration)
            if (parsed != null) {
                lastSubmitted = parsed
                onDurationChange(parsed)
            }
        },
        label = label,
        isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        trailingIcon = {
            IconButton(
                onClick = {
                    val totalMinutes = FlightTimeCalculator.parseDurationText(text)?.minutes
                        ?: duration.minutes
                        ?: duration.originalDecimal?.let { FlightTimeCalculator.decimalToMinutes(it) }
                        ?: 0
                    showNativeTimePicker(
                        context = context,
                        isDarkTheme = isDarkTheme,
                        initialHour = (totalMinutes / 60).coerceIn(0, 23),
                        initialMinute = (totalMinutes % 60).coerceIn(0, 59)
                    ) { hour, minute ->
                        val formatted = String.format(Locale.US, "%02d:%02d", hour, minute)
                        text = formatted
                        val parsed = FlightTimeCalculator.parseDurationInputPreservingDual(formatted, baselineDuration)
                        if (parsed != null) {
                            lastSubmitted = parsed
                            onDurationChange(parsed)
                        }
                    }
                }
            ) {
                Icon(
                    imageVector = Icons.Default.Schedule,
                    contentDescription = "Selecionar tempo",
                    modifier = Modifier.size(20.dp)
                )
            }
        },
        modifier = modifier
    )
}

@Composable
fun CivStatusBadge(isCivRegistered: Boolean, modifier: Modifier = Modifier) {
    val flightColors = LocalFlightColors.current
    val bg = if (isCivRegistered) flightColors.successContainer else flightColors.warningContainer
    val fg = if (isCivRegistered) flightColors.onSuccessContainer else flightColors.onWarningContainer
    val icon = if (isCivRegistered) Icons.Default.Verified else Icons.Default.PendingActions
    val label = if (isCivRegistered) "CIV Cadastrado" else "Pendente CIV"

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = bg
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
                softWrap = false
            )
            if (isCivRegistered) {
                Spacer(modifier = Modifier.width(3.dp))
                Icon(Icons.Default.Lock, contentDescription = null, tint = fg, modifier = Modifier.size(12.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoleDropdownField(
    selectedRoleName: String,
    onRoleSelected: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier
    ) {
        OutlinedTextField(
            value = selectedRoleName,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = {
                Text(
                    text = "Função a bordo (CIV)",
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            RoleMapper.codeOptions.forEach { (code, name) ->
                DropdownMenuItem(
                    text = { Text("$name ($code)") },
                    onClick = {
                        onRoleSelected(name)
                        expanded = false
                    }
                )
            }
        }
    }
}

@Composable
fun RuleTransitionsEditor(
    initialRule: FlightRule,
    transitions: List<RuleTransition>,
    onInitialRuleChange: (FlightRule) -> Unit,
    onTransitionsChange: (List<RuleTransition>) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "Mudanças de Regra (VFR ↔ IFR)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Regra inicial:", style = MaterialTheme.typography.bodySmall)
            FilterChip(
                selected = initialRule == FlightRule.VFR,
                onClick = { onInitialRuleChange(FlightRule.VFR) },
                label = { Text("VFR") }
            )
            FilterChip(
                selected = initialRule == FlightRule.IFR,
                onClick = { onInitialRuleChange(FlightRule.IFR) },
                label = { Text("IFR") }
            )
        }

        transitions.forEachIndexed { index, transition ->
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                UtcClockTimeTextField(
                    value = transition.timeUtc,
                    onValueChange = { raw ->
                        val updated = transitions.toMutableList()
                        updated[index] = transition.copy(timeUtc = raw)
                        onTransitionsChange(updated)
                    },
                    label = "Hora UTC",
                    placeholder = "18:16",
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = transition.toRule == FlightRule.IFR,
                    onClick = {
                        val updated = transitions.toMutableList()
                        val next = if (transition.toRule == FlightRule.IFR) FlightRule.VFR else FlightRule.IFR
                        updated[index] = transition.copy(toRule = next)
                        onTransitionsChange(updated)
                    },
                    label = {
                        Text(
                            text = if (transition.toRule == FlightRule.IFR) "→ IFR" else "→ VFR",
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                )
                IconButton(
                    onClick = {
                        val updated = transitions.toMutableList()
                        updated.removeAt(index)
                        onTransitionsChange(updated)
                    }
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Remover mudança")
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = {
                val lastRule = transitions.lastOrNull()?.toRule ?: initialRule
                val nextRule = if (lastRule == FlightRule.VFR) FlightRule.IFR else FlightRule.VFR
                onTransitionsChange(transitions + RuleTransition(timeUtc = "", toRule = nextRule))
            },
            colors = ButtonDefaults.outlinedButtonColors()
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Adicionar mudança de regra")
        }
    }
}

fun formatMinutesDisplay(minutes: Int, showDecimal: Boolean): String {
    return if (showDecimal) {
        "${FlightTimeCalculator.formatDecimal1(FlightTimeCalculator.minutesToDecimal1(minutes))} h"
    } else {
        FlightTimeCalculator.formatMinutesToHhmm(minutes)
    }
}

@Composable
fun InfoLine(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun MultilineInfoBlock(label: String, value: String, valueColor: Color = MaterialTheme.colorScheme.onSurface) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = valueColor
        )
    }
}
