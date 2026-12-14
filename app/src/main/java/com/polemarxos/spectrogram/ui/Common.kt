package com.polemarxos.spectrogram.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.polemarxos.spectrogram.dsp.Notes
import kotlin.math.ln
import kotlin.math.pow

val AppColors = darkColorScheme(
    primary = Color(0xFFFFC94A),
    onPrimary = Color(0xFF2A1F00),
    primaryContainer = Color(0xFF4A3A00),
    onPrimaryContainer = Color(0xFFFFE08A),
    secondary = Color(0xFF7FD4FF),
    secondaryContainer = Color(0xFF1C3A4D),
    onSecondaryContainer = Color(0xFFCDEBFF),
    tertiary = Color(0xFFFF7A9C),
    background = Color(0xFF0E1116),
    surface = Color(0xFF0E1116),
    surfaceContainer = Color(0xFF181C23),
    surfaceContainerLow = Color(0xFF14181E),
    surfaceContainerHigh = Color(0xFF1F242C),
    surfaceContainerHighest = Color(0xFF272D36),
    error = Color(0xFFFF6B6B),
)

@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    ElevatedCard(modifier.fillMaxWidth(), colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
fun LabelRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(8.dp))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choice(label: String?, options: List<T>, selected: T, text: (T) -> String = { it.toString() }, onSelect: (T) -> Unit) {
    Column {
        if (label != null) Text(label, style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o -> FilterChip(selected = o == selected, onClick = { onSelect(o) }, label = { Text(text(o)) }) }
        }
    }
}

@Composable
fun SwitchRow(label: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked, onChange)
    }
}

/** Slider over a fixed list of values. */
@Composable
fun StepSlider(label: String, values: List<Double>, value: Double, format: (Double) -> String, onChange: (Double) -> Unit) {
    val idx = values.indices.minBy { kotlin.math.abs(values[it] - value) }
    LabelRow(label, format(values[idx]))
    Slider(value = idx.toFloat(), onValueChange = { onChange(values[it.toInt().coerceIn(0, values.lastIndex)]) },
        valueRange = 0f..values.lastIndex.toFloat(), steps = (values.size - 2).coerceAtLeast(0))
}

/** Frequency range on a logarithmic slider. */
@Composable
fun FrequencyRange(label: String, low: Double, high: Double, max: Double = 20000.0, onChange: (Double, Double) -> Unit) {
    val min = 20.0
    fun toPos(f: Double) = (ln(f / min) / ln(max / min)).toFloat().coerceIn(0f, 1f)
    fun toHz(p: Float): Double {
        val f = min * (max / min).pow(p.toDouble())
        val step = when { f < 100 -> 5.0; f < 1000 -> 10.0; f < 5000 -> 50.0; else -> 100.0 }
        return (Math.round(f / step) * step).coerceIn(min, max)
    }
    LabelRow(label, "${Notes.hz(low)} – ${Notes.hz(high)}")
    RangeSlider(value = toPos(low)..toPos(high), onValueChange = { r ->
        val lo = toHz(r.start); val hi = toHz(r.endInclusive)
        if (hi > lo * 1.05) onChange(lo, hi)
    })
}

fun secondsText(s: Double): String = when {
    s < 60 -> "${s.toInt()} s"
    s % 60 == 0.0 -> "${(s / 60).toInt()} min"
    else -> "${(s / 60).toInt()} min ${(s % 60).toInt()} s"
}
