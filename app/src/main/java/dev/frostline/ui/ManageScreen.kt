package dev.frostline.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.frostline.FrostlineApp
import dev.frostline.data.CenorData
import dev.frostline.data.CenorUpdateWorker
import androidx.compose.material3.Switch
import java.time.format.DateTimeFormatter
import dev.frostline.data.FaaStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)

/** What a removal will take away, asked before it happens. */
private data class Confirm(val title: String, val text: String, val action: () -> Unit)

/** Downloaded chart data and the airport search history: see what's kept, remove what isn't wanted. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageScreen(app: FrostlineApp, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val corrected = remember { File(context.cacheDir, "charts") }
    // Bumped after every change, so the sizes below are read again.
    var version by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    var faaCycle by remember { mutableStateOf(app.faa.installedCycle()) }
    var faaStorage by remember { mutableStateOf<FaaStorage?>(null) }
    var cenor by remember { mutableStateOf(app.cenor.installed()) }
    var cenorVolumes by remember { mutableStateOf<Map<String, Pair<Int, Long>>>(emptyMap()) }
    var correctedFiles by remember { mutableStateOf(0 to 0L) }
    var recent by remember { mutableStateOf(app.prefs.recentAirports) }
    var upcoming by remember { mutableStateOf(app.cenor.upcoming()) }
    var autoUpdate by remember { mutableStateOf(app.prefs.cenorAutoUpdate) }

    LaunchedEffect(version) {
        withContext(Dispatchers.IO) {
            faaCycle = app.faa.installedCycle()
            faaStorage = faaCycle?.let { app.faa.storage(it) }
            cenor = app.cenor.installed()
            cenorVolumes = app.cenor.volumeStorage()
            upcoming = app.cenor.upcoming()
            val files = corrected.listFiles().orEmpty().filter { it.isFile }
            correctedFiles = files.size to files.sumOf { it.length() }
        }
        recent = app.prefs.recentAirports
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Downloads & history") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Section("FAA charts") {
                    val c = faaCycle
                    val s = faaStorage
                    if (c == null) {
                        Empty("No FAA cycle downloaded.")
                    } else {
                        Line(
                            "Cycle ${c.ident}",
                            "Procedures and chart list · ${size(s?.dataBytes)}",
                            "Delete",
                        ) {
                            confirm = Confirm(
                                "Delete FAA cycle ${c.ident}?",
                                "The procedures, the chart list and every saved chart are removed. You'll need to download the cycle again (about 25 MB) to open FAA approaches.",
                            ) { app.faa.deleteAll() }
                        }
                        Divider()
                        Line(
                            "Saved charts",
                            if (s == null || s.charts == 0) "None yet: charts are saved as you open them"
                            else "${s.charts} chart${if (s.charts == 1) "" else "s"} · ${size(s.chartBytes)}",
                            if (s != null && s.charts > 0) "Delete" else null,
                        ) {
                            confirm = Confirm("Delete saved FAA charts?", "They are downloaded again from the FAA when you next open them.") { app.faa.deleteCharts() }
                        }
                    }
                }
            }
            item {
                Section("CENOR charts") {
                    val i = cenor
                    if (i == null || i.volumes.isEmpty()) {
                        Empty("No CENOR volumes downloaded.")
                    } else {
                        Text(
                            "Edition ${i.edition}${i.validity?.let { " · $it" } ?: ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        i.volumes.sorted().forEachIndexed { n, v ->
                            if (n > 0) Divider()
                            val countries = CenorData.VOLUMES.firstOrNull { it.id == v }?.countries ?: ""
                            val (plates, bytes) = cenorVolumes[v] ?: (0 to 0L)
                            Line(
                                "Volume ${roman(v)}",
                                "$countries · $plates approach chart${if (plates == 1) "" else "s"} · ${size(bytes)}",
                                "Remove",
                            ) {
                                confirm = Confirm("Remove CENOR Volume ${roman(v)}?", "Its approach charts are deleted. You can download the volume again from the Approaches tab.") { app.cenor.remove(v) }
                            }
                        }
                        if (i.volumes.size > 1) {
                            Divider()
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = {
                                    confirm = Confirm("Remove all CENOR charts?", "Every volume of edition ${i.edition} is deleted.") { app.cenor.removeAll() }
                                }) { Text("Remove all") }
                            }
                        }
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) {
                    upcoming?.let { u ->
                        Text(
                            "Edition ${u.edition} is downloaded and takes over on ${CenorData.effective(u.edition)?.let { DATE.format(it) }}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                        )
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Update CENOR automatically", style = MaterialTheme.typography.bodyLarge)
                            Text("Downloads each new edition on Wi-Fi, with the volumes you have. It takes over on its effective date.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(autoUpdate, { on ->
                            autoUpdate = on
                            app.prefs.cenorAutoUpdate = on
                            CenorUpdateWorker.schedule(context, on)
                        })
                    }
                }
            }
            item {
                Section("Corrected charts") {
                    val (n, bytes) = correctedFiles
                    Line(
                        "Marked-up copies",
                        if (n == 0) "None kept" else "$n file${if (n == 1) "" else "s"} · ${size(bytes)} · made again when needed",
                        if (n > 0) "Clear" else null,
                    ) { corrected.listFiles()?.forEach { it.delete() }; version++ }
                }
            }
            item {
                Section("Search history") {
                    if (recent.isEmpty()) {
                        Empty("No recent airports.")
                    } else {
                        recent.forEachIndexed { n, ident ->
                            if (n > 0) Divider()
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(ident, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                IconButton(onClick = { app.prefs.forgetAirport(ident); recent = app.prefs.recentAirports }) {
                                    Icon(Icons.Default.Close, "Remove $ident", tint = MaterialTheme.colorScheme.outline)
                                }
                            }
                        }
                        Divider()
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { app.prefs.clearRecentAirports(); recent = emptyList() }) { Text("Clear history") }
                        }
                    }
                }
            }
        }
    }

    confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(c.title) },
            text = { Text(c.text) },
            confirmButton = {
                TextButton(onClick = { c.action(); confirm = null; version++ }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column {
        SectionLabel(title, Modifier.padding(start = 4.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest)) { content() }
    }
}

@Composable
private fun Line(title: String, detail: String, button: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (button != null) TextButton(onClick = onClick) { Text(button, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun Empty(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
}

@Composable
private fun Divider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

private fun roman(v: String) = when (v) { "I" -> "1"; "II" -> "2"; "III" -> "3"; else -> v }

private fun size(bytes: Long?): String = when {
    bytes == null -> "…"
    bytes >= 1_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    else -> "${(bytes + 999) / 1000} KB"
}
