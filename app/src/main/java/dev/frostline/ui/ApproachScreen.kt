package dev.frostline.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.delay
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.frostline.core.cifp.Cycle
import dev.frostline.data.AirportEntry
import dev.frostline.data.ChartEntry
import dev.frostline.data.FaaData
import dev.frostline.data.CenorData
import dev.frostline.data.CenorInstalled
import androidx.compose.material3.Checkbox
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.TextButton
import dev.frostline.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)

/** Find an airport, pick an approach, from the FAA's charts or CENOR's. */
@Composable
fun ApproachScreen(
    faa: FaaData,
    cenor: CenorData,
    prefs: Prefs,
    installed: Cycle?,
    onInstalled: (Cycle) -> Unit,
    onOpen: (Cycle, AirportEntry, ChartEntry) -> Unit,
    onOpenCenor: (String, AirportEntry, ChartEntry) -> Unit,
    contentPadding: PaddingValues,
) {
    var cenorSource by remember { mutableStateOf(prefs.cenorSource) }
    val toggle: @Composable () -> Unit = {
        SourceToggle(cenorSource) { cenorSource = it; prefs.cenorSource = it }
    }
    if (cenorSource) CenorApproaches(cenor, prefs, onOpenCenor, contentPadding, toggle)
    else FaaApproaches(faa, prefs, installed, onInstalled, onOpen, contentPadding, toggle)
}

@Composable
private fun SourceToggle(cenor: Boolean, onChange: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        SegmentedButton(!cenor, { onChange(false) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("FAA (US)") }
        SegmentedButton(cenor, { onChange(true) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("CENOR (Europe)") }
    }
}

/** Find an airport, pick an approach. Downloads the FAA cycle first if there isn't one. */
@Composable
private fun FaaApproaches(
    faa: FaaData,
    prefs: Prefs,
    installed: Cycle?,
    onInstalled: (Cycle) -> Unit,
    onOpen: (Cycle, AirportEntry, ChartEntry) -> Unit,
    contentPadding: PaddingValues,
    toggle: @Composable () -> Unit,
) {
    val current = remember { faa.currentCycle() }
    var airports by remember { mutableStateOf<List<AirportEntry>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<AirportEntry?>(null) }

    LaunchedEffect(installed) {
        airports = if (installed == null) emptyList() else withContext(Dispatchers.IO) { faa.airports(installed) }
    }
    BackHandler(enabled = selected != null) { selected = null }

    val pad = PaddingValues(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp)
    val listState = rememberLazyListState()
    val listScope = rememberCoroutineScope()
    // The search box is in the list's last item: once the keyboard is up, bring that item to the top.
    val reveal: () -> Unit = { listScope.launch { delay(350); listState.animateScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)) } }

    if (installed == null || installed.effective < current.effective) {
        LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(contentPadding).imePadding(), state = listState, contentPadding = pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { toggle() }
            item { DataCard(faa, installed, current, onInstalled) }
            if (installed != null) item { Text("You can keep using cycle ${installed.ident} until you update, but those charts are out of date.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (installed != null) item { AirportBrowser(airports, prefs, query, { query = it }, selected, { selected = it }, { c -> selected?.let { onOpen(installed, it, c) } }, "Airport: KATW, Appleton, Aspen…", reveal) }
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(contentPadding).imePadding(), state = listState, contentPadding = pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { toggle() }
        item {
            Text(
                "FAA cycle ${installed.ident} · effective ${DATE.format(installed.effective)} to ${DATE.format(installed.expires.minusDays(1))}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item { AirportBrowser(airports, prefs, query, { query = it }, selected, { selected = it }, { c -> selected?.let { onOpen(installed, it, c) } }, "Airport: KATW, Appleton, Aspen…", reveal) }
    }
}

/** CENOR FLIP: choose the volumes, download them, then find an airport and pick an approach. */
@Composable
private fun CenorApproaches(
    cenor: CenorData,
    prefs: Prefs,
    onOpen: (String, AirportEntry, ChartEntry) -> Unit,
    contentPadding: PaddingValues,
    toggle: @Composable () -> Unit,
) {
    var installed by remember { mutableStateOf(cenor.installed()) }
    var current by remember { mutableStateOf<String?>(null) }
    var airports by remember { mutableStateOf<List<AirportEntry>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<AirportEntry?>(null) }
    var editing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { current = runCatching { cenor.currentEdition() }.getOrNull() }
    LaunchedEffect(installed) {
        val i = installed
        airports = if (i == null) emptyList() else withContext(Dispatchers.IO) { cenor.airports(i.edition) }
    }
    BackHandler(enabled = selected != null) { selected = null }

    val pad = PaddingValues(start = 16.dp, end = 16.dp, top = contentPadding.calculateTopPadding() + 8.dp, bottom = contentPadding.calculateBottomPadding() + 24.dp)
    val listState = rememberLazyListState()
    val listScope = rememberCoroutineScope()
    // The search box is in the list's last item: once the keyboard is up, bring that item to the top.
    val reveal: () -> Unit = { listScope.launch { delay(350); listState.animateScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)) } }
    val i = installed
    val upcoming = remember(installed) { cenor.upcoming() }
    // Out of date by the cover's own dates, which needs no connection.
    val expired = i != null && CenorData.isExpired(i)
    val newer = current?.takeIf { c -> i != null && c > i.edition && (upcoming == null || upcoming.edition < c) }
    val outdated = i != null && (newer != null || (expired && upcoming == null && current != null && current != i.edition))
    LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(contentPadding).imePadding(), state = listState, contentPadding = pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { toggle() }
        if (i == null || i.volumes.isEmpty() || outdated || editing) {
            item {
                CenorCard(cenor, prefs, i, current, outdated) { installed = cenor.installed(); editing = false }
            }
        }
        if (i != null && i.volumes.isNotEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "CENOR edition ${i.edition}${i.validity?.let { " · $it" } ?: ""} · Volume ${i.volumes.sorted().joinToString(", ") { roman(it) }}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (outdated || expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (!editing && !outdated) TextButton(onClick = { editing = true }) { Text("Volumes") }
                }
            }
            if (expired) item {
                Text(
                    "This edition ran out on ${CenorData.lastDay(i)?.let { DATE.format(it) }}." +
                        if (current == null) " Connect to the internet to get the current one." else "",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            upcoming?.let { u ->
                item {
                    Text(
                        "Edition ${u.edition} is downloaded and takes over on ${CenorData.effective(u.edition)?.let { DATE.format(it) }}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { AirportBrowser(airports, prefs, query, { query = it }, selected, { selected = it }, { c -> selected?.let { onOpen(i.edition, it, c) } }, "Airport: ENDU, Bardufoss, Krzesiny…", reveal) }
        }
    }
}

private fun roman(v: String) = when (v) { "I" -> "1"; "II" -> "2"; "III" -> "3"; else -> v }

@Composable
private fun CenorCard(cenor: CenorData, prefs: Prefs, installed: CenorInstalled?, current: String?, outdated: Boolean, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var chosen by remember { mutableStateOf(installed?.volumes?.takeIf { it.isNotEmpty() && !outdated } ?: prefs.cenorVolumes) }
    var phase by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(if (outdated) "New CENOR edition" else "Get the CENOR charts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "CENOR FLIP instrument procedures from the German Military AIS${current?.let { ", edition $it" } ?: ""}. " +
                    "Choose the volumes you fly from; each is downloaded once and its approach charts kept.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            CenorData.VOLUMES.forEach { v ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = phase == null) { chosen = if (v.id in chosen) chosen - v.id else chosen + v.id },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(v.id in chosen, { chosen = if (it) chosen + v.id else chosen - v.id }, enabled = phase == null)
                    Column {
                        Text("Volume ${roman(v.id)}", style = MaterialTheme.typography.bodyLarge)
                        Text("${v.countries} · about ${v.approxMb} MB", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            val p = phase
            if (p != null) {
                Text(p, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            } else {
                Button(
                    enabled = chosen.isNotEmpty() && current != null,
                    onClick = {
                        error = null
                        phase = "Starting…"
                        prefs.cenorVolumes = chosen
                        scope.launch {
                            try {
                                val edition = current!!
                                installed?.takeIf { it.edition == edition }?.volumes?.filter { it !in chosen }?.forEach { cenor.remove(it) }
                                cenor.install(edition, chosen) { name, f -> phase = name; progress = f }
                                onDone()
                            } catch (e: Exception) {
                                error = e.message ?: e.toString()
                            } finally {
                                phase = null
                            }
                        }
                    },
                ) {
                    Icon(Icons.Default.CloudDownload, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (current == null) "Checking the DFS…" else "Download edition $current")
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
        }
    }
}

@Composable
private fun DataCard(faa: FaaData, installed: Cycle?, current: Cycle, onInstalled: (Cycle) -> Unit) {
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }
    var error by remember { mutableStateOf<String?>(null) }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(if (installed == null) "Get the FAA charts" else "New FAA cycle", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text(
                "Frostline needs the FAA's coded procedures (CIFP) and the list of approach charts for cycle ${current.ident}, " +
                    "effective ${DATE.format(current.effective)}. About 25 MB to download; charts themselves are fetched as you open them.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(12.dp))
            val p = phase
            if (p != null) {
                Text(p, style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            } else {
                Button(onClick = {
                    error = null
                    phase = "Starting…"
                    scope.launch {
                        try {
                            faa.install(current) { name, f -> phase = name; progress = f }
                            onInstalled(current)
                        } catch (e: Exception) {
                            error = e.message ?: e.toString()
                        } finally {
                            phase = null
                        }
                    }
                }) {
                    Icon(Icons.Default.CloudDownload, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Download cycle ${current.ident}")
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
        }
    }
}

@Composable
private fun AirportBrowser(
    airports: List<AirportEntry>,
    prefs: Prefs,
    query: String,
    onQuery: (String) -> Unit,
    selected: AirportEntry?,
    onSelect: (AirportEntry?) -> Unit,
    onChart: (ChartEntry) -> Unit,
    placeholder: String,
    onSearchFocused: () -> Unit,
) {
    fun place(a: AirportEntry) = listOf(a.city, a.state).filter { it.isNotBlank() }.joinToString(", ")
    if (selected != null) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onSelect(null) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to airports") }
                Column {
                    Text(selected.ident, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text(listOf(selected.name, place(selected)).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                selected.charts.forEachIndexed { i, c ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth().clickable { prefs.touchAirport(selected.ident); onChart(c) }.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(c.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text(placeholder) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth().onFocusChanged { if (it.isFocused) onSearchFocused() },
        )
        val q = query.trim().uppercase()
        var history by remember { mutableIntStateOf(0) }
        val results = remember(q, airports, history) {
            if (q.isEmpty()) {
                val recent = prefs.recentAirports
                recent.mapNotNull { r -> airports.firstOrNull { it.ident == r } }
            } else {
                val exact = airports.filter { it.icao == q || it.faaId == q }
                val starts = airports.filter { (it.icao.startsWith(q) || it.faaId.startsWith(q)) && it !in exact }
                val named = if (q.length >= 3) airports.filter {
                    it !in exact && it !in starts && (it.name.uppercase().contains(q) || it.city.uppercase().contains(q))
                } else emptyList()
                (exact + starts + named).take(60)
            }
        }
        if (q.isEmpty() && results.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("Recent", Modifier.padding(start = 4.dp, top = 4.dp).weight(1f))
                TextButton(onClick = { prefs.clearRecentAirports(); history++ }) { Text("Clear") }
            }
        }
        if (q.isNotEmpty() && results.isEmpty()) {
            Text("No airport with approach charts matches “$query”.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
        }
        if (results.isNotEmpty()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                results.forEachIndexed { i, a ->
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().clickable { onSelect(a) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(a.ident, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(64.dp))
                        Column(Modifier.weight(1f)) {
                            Text(a.name, style = MaterialTheme.typography.bodyMedium)
                            Text("${place(a).ifBlank { a.ident }} · ${a.charts.size} approach${if (a.charts.size == 1) "" else "es"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (a.military) Tag("Military")
                        if (q.isEmpty()) IconButton(onClick = { prefs.forgetAirport(a.ident); history++ }) {
                            Icon(Icons.Default.Close, "Remove ${a.ident} from recent", tint = MaterialTheme.colorScheme.outline)
                        }
                    }
                }
            }
        }
        if (q.isEmpty() && results.isEmpty()) {
            Text("Search by identifier, name or city.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
        }
    }
}
