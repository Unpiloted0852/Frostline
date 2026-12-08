package dev.frostline.ui

import android.content.Intent
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.animation.AnimatedVisibility
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import dev.frostline.core.chart.AltitudeKind
import dev.frostline.core.cifp.Cycle
import dev.frostline.core.engine.Calculator
import dev.frostline.core.engine.Method
import dev.frostline.core.plan.AltimeterSource
import dev.frostline.core.plan.PlanInput
import dev.frostline.core.plan.PlannedAltitude
import dev.frostline.core.rules.Fact
import dev.frostline.core.rules.Scope
import dev.frostline.data.AirportEntry
import dev.frostline.data.ChartEntry
import dev.frostline.data.ChartResult
import dev.frostline.data.Metar
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.clip
import dev.frostline.data.ChartWork
import dev.frostline.data.FaaData
import dev.frostline.data.CenorData
import dev.frostline.core.rules.Rules
import dev.frostline.data.OpenChart
import kotlinx.coroutines.delay

private enum class SourceChoice { FIELD, REMOTE, OTHER }

/** One approach, corrected: the inputs, what Table 4.4 asks for, the marked-up chart, and every altitude. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChartScreen(
    faa: FaaData,
    cenor: CenorData,
    /** The FAA cycle, for an FAA chart. */
    cycle: Cycle?,
    /** The CENOR edition, for a CENOR chart. */
    cenorEdition: String?,
    entry: AirportEntry,
    chart: ChartEntry,
    tempC: Int,
    onTemp: (Int) -> Unit,
    method: Method,
    onMethod: (Method) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    BackHandler(onBack = onBack)

    var open by remember { mutableStateOf<OpenChart?>(null) }
    var openError by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<ChartResult?>(null) }
    var working by remember { mutableStateOf(false) }
    var evalError by remember { mutableStateOf<String?>(null) }

    var choice by remember { mutableStateOf(SourceChoice.FIELD) }
    var otherElevation by remember { mutableStateOf("") }
    var remote by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var mountainousOverride by remember { mutableStateOf<Boolean?>(null) }
    var highOverride by remember { mutableStateOf<Boolean?>(null) }
    var fullScreen by remember { mutableStateOf(false) }
    var showOriginal by remember { mutableStateOf(false) }

    LaunchedEffect(chart) {
        try {
            val o = if (cenorEdition != null) ChartWork.openCenor(cenor, cenorEdition, entry, chart, context.cacheDir)
            else ChartWork.open(faa, cycle!!, entry, chart, context.cacheDir)
            if (o.fieldElevationFt == null) choice = SourceChoice.OTHER
            open = o
        } catch (e: Exception) {
            openError = e.message ?: e.toString()
        }
    }

    val o = open
    val isCenor = o?.rules == Rules.CENOR
    // FAA charts are worked with the FIH table or the ICAO formula; CENOR's own method is for CENOR charts.
    val chartMethod = if (method == Method.CENOR) Method.FIH_TABLE else method
    val source: AltimeterSource? = when {
        o == null -> null
        choice == SourceChoice.FIELD -> o.fieldElevationFt?.let { AltimeterSource(entry.ident, it, false) }
        choice == SourceChoice.REMOTE -> remote?.let { AltimeterSource(it.first, it.second, true) }
        else -> otherElevation.toIntOrNull()?.let { AltimeterSource("Other source", it, true) }
    }
    val input = source?.let { PlanInput(tempC, chartMethod, it, choice == SourceChoice.REMOTE, mountainousOverride, highOverride, o?.rules ?: Rules.AFMAN) }

    LaunchedEffect(o, input) {
        if (o == null || input == null) return@LaunchedEffect
        delay(180) // let the slider settle
        working = true
        try {
            result = ChartWork.evaluate(o, input)
            evalError = null
        } catch (e: Exception) {
            evalError = e.message ?: e.toString()
        } finally {
            working = false
        }
    }
    val note = result?.reading?.remoteAltimeter?.takeIf { cycle != null && !isCenor }
    LaunchedEffect(note?.ident) {
        note?.ident?.let { id -> cycle?.let { remote = ChartWork.sourceElevation(faa, it, id) } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(chart.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text("${entry.ident} · ${entry.name}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    result?.let { r -> IconButton(onClick = { shareChart(context, r) }) { Icon(Icons.Default.Share, "Share the corrected chart") } }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        if (o == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (openError != null) Text("Couldn't open the chart: $openError", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(24.dp))
                else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Reading the chart…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            return@Scaffold
        }

        LazyColumn(
            // Edge to edge, the window doesn't shrink for the keyboard: make room for it here so
            // the field being typed in scrolls into view above it.
            Modifier.fillMaxSize().consumeWindowInsets(padding).imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Inputs
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                    Column(Modifier.padding(16.dp)) {
                        var metar by remember { mutableStateOf<String?>(null) }
                        var metarError by remember { mutableStateOf(false) }
                        var fetching by remember { mutableStateOf(false) }
                        val scope = rememberCoroutineScope()
                        val station = entry.icao.ifBlank { null }
                        TemperatureControl(tempC, onTemp, labelAction = station?.let { icao ->
                            {
                                // Rarely needed, so a small link rather than a button.
                                Text(
                                    if (fetching) "· …" else "· METAR",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .padding(start = 4.dp)
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .clickable(enabled = !fetching) {
                                            fetching = true
                                            scope.launch {
                                                try {
                                                    val m = Metar.temperature(icao)
                                                    onTemp(m.tempC.coerceIn(MIN_TEMP, MAX_TEMP))
                                                    val old = if (m.ageMinutes > 90) " · ${m.ageMinutes / 60} h old" else ""
                                                    metar = "$icao METAR ${m.time}: ${Calculator.temp(m.tempC)}$old"
                                                    metarError = m.ageMinutes > 90
                                                } catch (e: Exception) {
                                                    metar = e.message ?: "No METAR for $icao"
                                                    metarError = true
                                                } finally {
                                                    fetching = false
                                                }
                                            }
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                        })
                        metar?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall,
                                color = if (metarError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (isCenor) {
                            Text(
                                "CENOR Altitude Correction Chart, interpolated as in CENOR's worked example. Corrections round up to 20 ft; altitudes to fly round up to the next 100 ft, except the DA/MDA.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            MethodSelector(chartMethod, onMethod, options = listOf(Method.FIH_TABLE, Method.ICAO_FORMULA))
                        }
                        Spacer(Modifier.height(12.dp))
                        Text("Altimeter setting from", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            o.fieldElevationFt?.let { e ->
                                FilterChip(choice == SourceChoice.FIELD, { choice = SourceChoice.FIELD }, label = { Text("${entry.ident} · ${Calculator.ft(e)} ft") })
                            }
                            if (note != null) {
                                val r = remote
                                FilterChip(
                                    choice == SourceChoice.REMOTE,
                                    { if (r != null) choice = SourceChoice.REMOTE },
                                    enabled = r != null,
                                    label = { Text(if (r != null) "${r.first} · ${Calculator.ft(r.second)} ft (remote)" else "${note.ident} (remote)") },
                                )
                            }
                            FilterChip(choice == SourceChoice.OTHER, { choice = SourceChoice.OTHER }, label = { Text("Other") })
                        }
                        if (choice == SourceChoice.OTHER) {
                            OutlinedTextField(
                                value = otherElevation,
                                onValueChange = { v -> otherElevation = v.filter { it.isDigit() || it == '-' }.take(6) },
                                label = { Text("Altimeter source elevation") },
                                suffix = { Text("ft") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.keepVisibleWhileTyping().fillMaxWidth(),
                            )
                        }
                        if (choice == SourceChoice.REMOTE && note != null) {
                            Text(
                                "The chart's remote altimeter note is applied to the DA/MDA first, then the result is corrected from ${remote?.first}'s elevation (AFMAN 11-202V3 4.52.2).",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        if (o.fieldElevationFt == null) {
                            Text(
                                if (isCenor) "Frostline couldn't read the aerodrome elevation (AD ELEV) on this chart: enter it above."
                                else "This airport isn't in the FAA coded data and its elevation isn't printed where Frostline could read it: enter it above.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }

            val r = result
            if (r == null || input == null) {
                item {
                    if (evalError != null) Text("Couldn't work the chart: $evalError", color = MaterialTheme.colorScheme.error)
                    else if (input == null) Text("Choose the altimeter source to see corrections.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                return@LazyColumn
            }
            val plan = r.plan

            // What Table 4.4 asks for, and the facts behind it (which the pilot can overrule)
            item {
                DecisionCard(plan.decision.scope, plan.decision.reasons, working, plan.input.rules.label) {
                    if (isCenor) {
                        Text(
                            "CENOR applies one rule to every approach: at an aerodrome temperature of 0°C or colder, correct all procedure altitudes below the transition level, the MSA and the emergency safe altitude. Field elevation: ${o.fieldElevationSource}.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        return@DecisionCard
                    }
                    FactRow("Designated mountainous area (14 CFR 95)", plan.facts.mountainous, mountainousOverride) { mountainousOverride = it }
                    FactRow("Procedure turn or intermediate altitude 3,000 ft or more above the source", plan.facts.highIntermediate, highOverride) { highOverride = it }
                    plan.facts.snowflakeTempC?.let {
                        Text("Cold temperature airport: snowflake ${Calculator.temp(it)}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            plan.warnings.forEach { w -> item { Warning(w) } }

            // The chart
            item {
                Column {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(!showOriginal, { showOriginal = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Corrected") }
                        SegmentedButton(showOriginal, { showOriginal = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Original") }
                    }
                    Spacer(Modifier.height(8.dp))
                    val bmp = if (showOriginal) o.original else r.annotated
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        color = Color.White,
                        modifier = Modifier.fillMaxWidth().clickable { fullScreen = true },
                    ) {
                        Box {
                            ChartImage(bmp, Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height))
                            Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalIconButton(onClick = { shareChart(context, r) }) {
                                    Icon(Icons.Default.Share, "Share the corrected chart")
                                }
                                FilledTonalIconButton(onClick = { fullScreen = true }) {
                                    Icon(Icons.Default.OpenInFull, "Full screen")
                                }
                            }
                        }
                    }
                }
            }

            // Every altitude
            // The same altitude printed in the plan view and the profile is one line here.
            fun grouped(list: List<PlannedAltitude>) = list.sortedWith(altitudeOrder)
                .groupBy { listOf(it.found.feet, it.baseFt, it.role, it.found.kind, it.found.minimumsLine, it.correctedFt, it.why) }
                .values.toList()
            val corrected = grouped(plan.altitudes.filter { it.corrected })
            val rest = grouped(plan.altitudes.filter { !it.corrected })
            item { SectionLabel("Corrected · ${corrected.size}", Modifier.padding(start = 4.dp, top = 8.dp)) }
            if (corrected.isEmpty() && plan.altitudes.isNotEmpty()) item { Text("Nothing on this chart needs correcting at ${Calculator.temp(tempC)}.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(corrected) { AltitudeCard(it.first(), it.size) }
            if (rest.isNotEmpty()) {
                item { SectionLabel("Not corrected · ${rest.size}", Modifier.padding(start = 4.dp, top = 8.dp)) }
                items(rest) { AltitudeCard(it.first(), it.size) }
            }
            item {
                Text(
                    if (isCenor) "Frostline reads the altitudes from the CENOR chart. Compare the list with the chart before you fly it."
                    else "Frostline reads the altitudes from the chart and checks them against the FAA's coded procedure. " +
                        "Compare the list with the chart before you fly it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }

    val r = result
    if (fullScreen && o != null) {
        ChartViewer(if (showOriginal || r == null) o.original else r.annotated) { fullScreen = false }
    }
}

private val roleOrder = dev.frostline.core.plan.Role.entries
private val altitudeOrder = compareBy<PlannedAltitude>(
    { roleOrder.indexOf(it.role) },
    { it.found.kind.ordinal },
    { if (it.role == dev.frostline.core.plan.Role.MINIMUM) it.found.feet else -it.found.feet },
)

@Composable
private fun DecisionCard(scope: Scope, reasons: List<String>, working: Boolean, rulesLabel: String, facts: @Composable () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val (title, container, content) = when (scope) {
        Scope.ALL -> Triple("Correct all altitudes", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        Scope.INSIDE_FAF_OR_BELOW_1000 -> Triple("Correct inside the FAF and below 1,000 ft", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
        Scope.NONE -> Triple("No correction required", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
    }
    Card(colors = CardDefaults.cardColors(containerColor = container, contentColor = content)) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (working) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = content)
            }
            Text(rulesLabel, style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.height(6.dp))
            reasons.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp)) }
            AnimatedVisibility(open) {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider(color = content.copy(alpha = 0.2f))
                    facts()
                }
            }
            TextButton(onClick = { open = !open }, colors = ButtonDefaults.textButtonColors(contentColor = content)) {
                Text(if (open) "Hide the facts" else "The facts behind this")
                Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
            }
        }
    }
}

@Composable
private fun FactRow(title: String, fact: Fact, override: Boolean?, onOverride: (Boolean?) -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        val found = when (fact.value) { true -> "Yes"; false -> "No"; null -> "Unknown" }
        Text(if (override == null) "$found: ${fact.source}" else "Set by you (Frostline found: ${found.lowercase()})", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(override == null, { onOverride(null) }, label = { Text("As found") })
            FilterChip(override == true, { onOverride(true) }, label = { Text("Yes") })
            FilterChip(override == false, { onOverride(false) }, label = { Text("No") })
        }
    }
}

@Composable
private fun Warning(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Default.WarningAmber, null)
            Spacer(Modifier.width(10.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun AltitudeCard(a: PlannedAltitude, places: Int) {
    var open by remember { mutableStateOf(false) }
    val calc = a.calculation
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
        Column(Modifier.clickable(enabled = calc != null) { open = !open }.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Tag(a.role.label)
                        if (a.found.kind != AltitudeKind.CHARTED) Text(a.found.minimumsLine ?: a.found.kind.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        if (places > 1) Text("$places places on the chart", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(a.found.context, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    if (a.corrected) {
                        Text(Calculator.ft(a.correctedFt!!), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = CorrectionRed)
                        Text(
                            buildString {
                                append(Calculator.ft(a.found.feet))
                                if (a.baseFt != a.found.feet) append(" → ${Calculator.ft(a.baseFt)}")
                                append(" + ${Calculator.ft(calc!!.correctionFt)}")
                            },
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            Calculator.ft(a.found.feet),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(a.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            if (a.adviseAtc) Row(Modifier.padding(top = 6.dp)) { Tag("Advise ATC", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer) }
            if (calc != null) {
                val steps = buildList {
                    if (a.baseFt != a.found.feet) add("Remote altimeter note: ${Calculator.ft(a.found.feet)} → ${Calculator.ft(a.baseFt)} ft")
                    addAll(calc.steps)
                }
                WorkSteps(steps, open)
            }
        }
    }
}

@Composable
private fun ChartImage(bitmap: Bitmap, modifier: Modifier) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Image(image, "Approach chart", modifier, contentScale = ContentScale.Fit, filterQuality = FilterQuality.High)
}

/** The chart full screen: pinch to zoom, drag to pan, double-tap to zoom in or back out. */
@Composable
private fun ChartViewer(bitmap: Bitmap, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        var scale by remember { mutableFloatStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.fillMaxSize().background(Color.White)) {
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { p ->
                            if (scale > 1.5f) { scale = 1f; offset = Offset.Zero } else {
                                val s = 3f
                                val content = (p - offset) / scale
                                scale = s
                                offset = clamp(p - content * s, s, size.width.toFloat(), size.height.toFloat())
                            }
                        })
                    }
                    .pointerInput(Unit) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val s = (scale * zoom).coerceIn(1f, 10f)
                            val content = (centroid - offset) / scale
                            scale = s
                            offset = clamp(centroid - content * s + pan, s, size.width.toFloat(), size.height.toFloat())
                        }
                    },
            ) {
                ChartImage(
                    bitmap,
                    Modifier.fillMaxSize().graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = scale; scaleY = scale
                        translationX = offset.x; translationY = offset.y
                    },
                )
            }
            FilledTonalIconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(12.dp)) {
                Icon(Icons.Default.Close, "Close")
            }
        }
    }
}

private fun clamp(o: Offset, scale: Float, w: Float, h: Float) =
    Offset(o.x.coerceIn(w - w * scale, 0f), o.y.coerceIn(h - h * scale, 0f))

/** Sends the corrected chart's PDF to another app. */
private fun shareChart(context: android.content.Context, r: ChartResult) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", r.annotatedPdf)
    val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share corrected chart"))
}
