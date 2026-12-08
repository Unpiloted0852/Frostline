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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CloudDownload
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
import dev.frostline.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)

/** Find an airport, pick an approach. Downloads the FAA cycle first if there isn't one. */
@Composable
fun ApproachScreen(
    faa: FaaData,
    prefs: Prefs,
    installed: Cycle?,
    onInstalled: (Cycle) -> Unit,
    onOpen: (Cycle, AirportEntry, ChartEntry) -> Unit,
    contentPadding: PaddingValues,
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

    if (installed == null || installed.effective < current.effective) {
        LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(contentPadding).imePadding(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { DataCard(faa, installed, current, onInstalled) }
            if (installed != null) item { Text("You can keep using cycle ${installed.ident} until you update, but those charts are out of date.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            if (installed != null) item { AirportBrowser(airports, prefs, query, { query = it }, selected, { selected = it }, { c -> selected?.let { onOpen(installed, it, c) } }) }
        }
        return
    }

    LazyColumn(Modifier.fillMaxSize().consumeWindowInsets(contentPadding).imePadding(), contentPadding = pad, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(
                "FAA cycle ${installed.ident} · effective ${DATE.format(installed.effective)} to ${DATE.format(installed.expires.minusDays(1))}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item { AirportBrowser(airports, prefs, query, { query = it }, selected, { selected = it }, { c -> selected?.let { onOpen(installed, it, c) } }) }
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
) {
    if (selected != null) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onSelect(null) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to airports") }
                Column {
                    Text(selected.ident, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Text("${selected.name} · ${selected.city}, ${selected.state}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            placeholder = { Text("Airport: KATW, Appleton, Aspen…") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Search),
            modifier = Modifier.keepVisibleWhileTyping().fillMaxWidth(),
        )
        val q = query.trim().uppercase()
        val results = remember(q, airports) {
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
        if (q.isEmpty() && results.isNotEmpty()) SectionLabel("Recent", Modifier.padding(start = 4.dp, top = 4.dp))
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
                            Text("${a.city}, ${a.state} · ${a.charts.size} approach${if (a.charts.size == 1) "" else "es"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (a.military) Tag("Military")
                    }
                }
            }
        }
        if (q.isEmpty() && results.isEmpty()) {
            Text("Search by identifier, name or city.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
        }
    }
}
