package dev.frostline.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.FlightLand
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.IconButton
import androidx.compose.ui.platform.LocalContext
import android.app.Activity
import dev.frostline.Updater
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import dev.frostline.FrostlineApp
import dev.frostline.core.cifp.Cycle
import dev.frostline.data.AirportEntry
import dev.frostline.data.ChartEntry

/** An approach being worked: an FAA chart ([cycle]) or a CENOR chart ([cenorEdition]). */
private data class Opened(val cycle: Cycle?, val cenorEdition: String?, val airport: AirportEntry, val chart: ChartEntry)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FrostlineRoot(app: FrostlineApp) {
    val prefs = app.prefs
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var tempC by remember { mutableIntStateOf(prefs.tempC) }
    var method by remember { mutableStateOf(prefs.method) }
    var installed by remember { mutableStateOf(app.faa.installedCycle()) }
    var opened by remember { mutableStateOf<Opened?>(null) }
    var managing by rememberSaveable { mutableStateOf(false) }

    val setTemp: (Int) -> Unit = { tempC = it; prefs.tempC = it }
    val setMethod: (dev.frostline.core.engine.Method) -> Unit = { method = it; prefs.method = it }

    opened?.let { o ->
        ChartScreen(app.faa, app.cenor, o.cycle, o.cenorEdition, o.airport, o.chart, tempC, setTemp, method, setMethod, onBack = { opened = null })
        return
    }

    if (managing) {
        ManageScreen(app, onBack = { managing = false; installed = app.faa.installedCycle() })
        return
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Frostline", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary) },
                actions = {
                    IconButton(onClick = { managing = true }) {
                        Icon(Icons.Default.Storage, "Downloads & history")
                    }
                    val activity = LocalContext.current as? Activity
                    IconButton(onClick = { activity?.let { Updater.checkNow(it) } }) {
                        Icon(Icons.Default.SystemUpdate, "Check for updates")
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(tab == 0, { tab = 0 }, icon = { Icon(Icons.Default.Calculate, null) }, label = { Text("Calculator") })
                NavigationBarItem(tab == 1, { tab = 1 }, icon = { Icon(Icons.Default.FlightLand, null) }, label = { Text("Approaches") })
            }
        },
    ) { padding ->
        when (tab) {
            0 -> CalculatorScreen(prefs, tempC, setTemp, method, setMethod, padding)
            else -> ApproachScreen(
                app.faa, app.cenor, prefs, installed, { installed = it },
                { c, a, ch -> opened = Opened(c, null, a, ch) },
                { e, a, ch -> opened = Opened(null, e, a, ch) },
                padding,
            )
        }
    }
}
