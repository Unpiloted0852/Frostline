package dev.frostline.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.composed
import kotlinx.coroutines.delay
import androidx.compose.ui.focus.onFocusEvent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.frostline.core.engine.Calculator
import dev.frostline.core.engine.Method
import kotlin.math.roundToInt

const val MIN_TEMP = -60
const val MAX_TEMP = 15

/** Temperature in whole degrees: a big readout, ± buttons for the last degree, a slider to get close. */
@Composable
fun TemperatureControl(
    tempC: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Something quiet beside the label, such as fetching the airfield's METAR. */
    labelAction: (@Composable () -> Unit)? = null,
) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Reported temperature", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    labelAction?.invoke()
                }
                Text(
                    Calculator.temp(tempC),
                    style = MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (tempC <= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            FilledTonalIconButton(onClick = { onChange((tempC - 1).coerceAtLeast(MIN_TEMP)) }) { Icon(Icons.Default.Remove, "Colder") }
            Spacer(Modifier.width(8.dp))
            FilledTonalIconButton(onClick = { onChange((tempC + 1).coerceAtMost(MAX_TEMP)) }) { Icon(Icons.Default.Add, "Warmer") }
        }
        Slider(
            value = tempC.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = MIN_TEMP.toFloat()..MAX_TEMP.toFloat(),
        )
    }
}

@Composable
fun MethodSelector(method: Method, onChange: (Method) -> Unit, modifier: Modifier = Modifier, options: List<Method> = Method.entries) {
    val labels = mapOf(Method.FIH_TABLE to "FIH table", Method.ICAO_FORMULA to "ICAO", Method.CENOR to "CENOR")
    val options = options.map { it to if (options.size == 2 && it == Method.ICAO_FORMULA) "ICAO formula" else labels.getValue(it) }
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { i, (m, label) ->
            SegmentedButton(
                selected = method == m,
                onClick = { onChange(m) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(label) }
        }
    }
}

/** One line of arithmetic per row, in a quiet monospaced block. */
@Composable
fun WorkSteps(steps: List<String>, visible: Boolean, modifier: Modifier = Modifier) {
    AnimatedVisibility(visible) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small, modifier = modifier.fillMaxWidth().padding(top = 8.dp)) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                steps.forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = modifier.padding(top = 4.dp, bottom = 6.dp))
}

/** A small rounded tag ("Advise ATC", "Inside the FAF"). */
@Composable
fun Tag(text: String, container: Color = MaterialTheme.colorScheme.secondaryContainer, content: Color = MaterialTheme.colorScheme.onSecondaryContainer) {
    Surface(color = container, contentColor = content, shape = MaterialTheme.shapes.extraSmall) {
        Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
    }
}

@Composable
fun Dot(color: Color) {
    Surface(color = color, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.size(8.dp)) {}
}

/**
 * Keeps a text field in sight above the keyboard: while it has focus, it scrolls itself into view
 * each time the keyboard's height changes (the keyboard slides in after the field gets focus).
 */
fun Modifier.keepVisibleWhileTyping(): Modifier = composed {
    val requester = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val keyboard = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(focused, keyboard) {
        if (!focused || keyboard == 0) return@LaunchedEffect
        // Let the list shrink for the keyboard first; a newer height cancels this and starts again.
        delay(120)
        requester.bringIntoView()
    }
    bringIntoViewRequester(requester).onFocusEvent { focused = it.isFocused }
}
