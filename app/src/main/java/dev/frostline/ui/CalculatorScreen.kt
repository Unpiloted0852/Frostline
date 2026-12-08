package dev.frostline.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.frostline.core.engine.CalcInput
import dev.frostline.core.engine.Calculation
import dev.frostline.core.engine.Calculator
import dev.frostline.core.engine.Method
import dev.frostline.data.Prefs

/** The basic tool: temperature, altimeter source elevation and published altitudes in; corrected altitudes out. */
@Composable
fun CalculatorScreen(prefs: Prefs, tempC: Int, onTemp: (Int) -> Unit, method: Method, onMethod: (Method) -> Unit, contentPadding: PaddingValues) {
    var source by remember { mutableStateOf(prefs.calcSourceElevation) }
    val altitudes = remember { mutableStateListOf(*prefs.calcAltitudes.toTypedArray()) }
    fun saveAlts() { prefs.calcAltitudes = altitudes.toList() }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    LazyColumn(
        state = listState,
        // Edge to edge, the window doesn't shrink for the keyboard: make room for it here so the
        // field being typed in scrolls into view above it.
        modifier = Modifier.fillMaxSize().consumeWindowInsets(contentPadding).imePadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                Column(Modifier.padding(16.dp)) {
                    TemperatureControl(tempC, onTemp)
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = source,
                        onValueChange = { v -> source = v.filter { it.isDigit() || it == '-' }.take(6); prefs.calcSourceElevation = source },
                        label = { Text("Altimeter source elevation") },
                        supportingText = { Text("Usually the airport elevation; a remote source's elevation if you set its altimeter") },
                        suffix = { Text("ft") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                        modifier = Modifier.keepVisibleWhileTyping().fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    MethodSelector(method, onMethod)
                    Text(
                        when (method) {
                            Method.FIH_TABLE -> "DoD FIH chart, read the way AFMAN 11-202V3 does it: colder row, next column up, 5,000 ft blocks first."
                            Method.ICAO_FORMULA -> "ICAO Doc 8168 / ESDU 77022 formula, solved exactly, rounded up to 10 ft."
                            Method.CENOR -> "CENOR FLIP Altitude Correction Chart, interpolated as in its worked example. Correction up to the next 20 ft; altitude to fly up to the next 100 ft (a DA/MDA is not rounded further)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
        item { SectionLabel("Published altitudes", Modifier.padding(start = 4.dp, top = 8.dp)) }
        val sourceFt = source.toIntOrNull()
        itemsIndexed(altitudes) { i, text ->
            AltitudeRow(
                text = text,
                onText = { altitudes[i] = it.filter(Char::isDigit).take(5); saveAlts() },
                // Item 0 is the conditions card, 1 the section label: row i is item 2 + i. Wait for
                // the keyboard to open, then put the row at the top, clear of it.
                onFocused = { scope.launch { delay(350); listState.animateScrollToItem(2 + i) } },
                onRemove = if (altitudes.size > 1) ({ altitudes.removeAt(i); saveAlts() }) else null,
                calc = sourceFt?.let { s -> text.toIntOrNull()?.let { Calculator.calculate(CalcInput(tempC, s, it, method)) } },
                other = sourceFt?.let { s -> text.toIntOrNull()?.let { Calculator.calculate(CalcInput(tempC, s, it, if (method == Method.FIH_TABLE) Method.ICAO_FORMULA else Method.FIH_TABLE)) } },
            )
        }
        item {
            TextButton(onClick = { altitudes.add(""); saveAlts() }) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(6.dp))
                Text("Add an altitude")
            }
        }
        if (sourceFt == null) item {
            Text("Enter the altimeter source elevation to see corrections.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
private fun AltitudeRow(text: String, onText: (String) -> Unit, onFocused: () -> Unit, onRemove: (() -> Unit)?, calc: Calculation?, other: Calculation?) {
    var open by remember { mutableStateOf(false) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Column(Modifier.clickable(enabled = calc != null) { open = !open }.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text,
                    onValueChange = onText,
                    placeholder = { Text("MSL") },
                    suffix = { Text("ft") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(140.dp).onFocusChanged { if (it.isFocused) onFocused() },
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                    when {
                        calc == null -> {}
                        calc.problem != null -> Text(calc.problem!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.End)
                        else -> {
                            Text(
                                Calculator.ft(calc.correctedFt),
                                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (calc.correctionFt > 0) CorrectionRed else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                when {
                                    calc.correctionFt <= 0 -> "no correction"
                                    calc.flownFt != null && calc.flownFt != calc.input.publishedFt + calc.correctionFt ->
                                        "+${Calculator.ft(calc.correctionFt)} ft, up to 100"
                                    else -> "+${Calculator.ft(calc.correctionFt)} ft"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Default.Close, "Remove", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (calc != null) {
                val steps = buildList {
                    addAll(calc.steps)
                    if (other != null && other.problem == null) {
                        val name = if (other.input.method == Method.FIH_TABLE) "FIH table" else "ICAO formula"
                        // (CENOR is compared with the FIH table.)
                        add("")
                        add("$name for comparison: +${Calculator.ft(other.correctionFt)} → ${Calculator.ft(other.correctedFt)} ft")
                    }
                }
                WorkSteps(steps, open)
                if (!open) Text("Tap to show the work", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}
