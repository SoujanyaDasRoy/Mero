package com.mero.ui.equalizer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.data.EqPresets
import com.mero.playback.equalizerResponseDb
import com.mero.ui.components.Tile
import com.mero.ui.components.clickableScaled
import kotlin.math.roundToInt

@Composable
fun EqualizerScreen(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onPresetChange: (String) -> Unit,
    bands: List<com.mero.playback.EqBand>,
    onBandChange: (Int, com.mero.playback.EqBand) -> Unit,
    selectedBand: Int,
    onSelectBand: (Int) -> Unit,
    spectrumLevels: FloatArray,
    hapticIntensity: Float,
    onHapticIntensityChange: (Float) -> Unit,
    outputRoute: com.mero.playback.OutputRoute,
    detectedRoute: com.mero.playback.OutputRoute,
    routeOverride: com.mero.playback.OutputRoute?,
    onRouteOverrideChange: (com.mero.playback.OutputRoute?) -> Unit,
    crossfeed: Float,
    onCrossfeedChange: (Float) -> Unit,
    speed: Float,
    onSpeedChange: (Float) -> Unit,
    preamp: Float,
    onPreampChange: (Float) -> Unit,
    toggles: Map<String, Boolean>,
    onToggle: (String, Boolean) -> Unit,
    onBack: () -> Unit,
    /** Opens a file of an AutoEq or Equalizer APO profile to load into the bands. */
    onImport: () -> Unit = {},
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
            }
            Text("Equalizer", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Medium)
            Switch(checked = enabled, onCheckedChange = onEnabledChange, modifier = Modifier.padding(end = 12.dp))
        }

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(bottom = contentPadding.calculateBottomPadding()),
        ) {
            SectionLabel("Presets")
            // Two to a row; the file tile takes the last free place.
            val last = EqPresets.presets.chunked(2).lastIndex
            EqPresets.presets.chunked(2).forEachIndexed { row, pair ->
                TileRow {
                    pair.forEach { option ->
                        // Lit by what is playing, not by a saved name: drag a dot and no preset claims the curve.
                        val lit = bands == EqPresets.bands(option.name)
                        PresetTile(option, lit, Modifier.weight(1f).fillMaxHeight()) { onPresetChange(option.name) }
                    }
                    if (row == last) {
                        Tile(
                            Icons.Rounded.UploadFile,
                            "Your headphones",
                            "Load their AutoEq file",
                            false,
                            Modifier.weight(1f).fillMaxHeight(),
                            onImport,
                        )
                    }
                }
            }

            Card {
                EqCurve(
                    bands = bands,
                    spectrum = spectrumLevels,
                    selectedIndex = selectedBand,
                    onSelect = onSelectBand,
                    onBandChange = onBandChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, start = 12.dp, end = 12.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    listOf("20", "100", "500", "2k", "8k", "20k").forEach {
                        Text(it, fontSize = 10.sp, color = scheme.onSurfaceVariant)
                    }
                }
                // Dragging a dot sets its level and pitch; width has no natural
                // gesture on a curve, so it gets the slider.
                bands.getOrNull(selectedBand)?.let { band ->
                    val span = com.mero.playback.EqBand.MAX_Q - com.mero.playback.EqBand.MIN_Q
                    LabelledSlider(
                        formatHz(band.frequencyHz) + "  " + formatDb(band.gainDb),
                        if (band.q < 1f) "Wide" else if (band.q > 3f) "Narrow" else "Medium width",
                        (band.q - com.mero.playback.EqBand.MIN_Q) / span,
                        onChange = { onBandChange(selectedBand, band.copy(q = com.mero.playback.EqBand.MIN_Q + it * span)) },
                    )
                }
            }

            // Each output keeps its own curve. A car looks like earbuds to
            // Android, so it can only be told apart by being told.
            SectionLabel("Tuned for")
            TileRow {
                RouteTile(Icons.Rounded.AutoMode, "Auto", routeOverride == null) { onRouteOverrideChange(null) }
                com.mero.playback.OutputRoute.entries.forEach { option ->
                    val icon = when (option) {
                        com.mero.playback.OutputRoute.Headphones -> Icons.Rounded.Headphones
                        com.mero.playback.OutputRoute.Speaker -> Icons.Rounded.Speaker
                        com.mero.playback.OutputRoute.Car -> Icons.Rounded.DirectionsCar
                    }
                    RouteTile(icon, option.label, routeOverride == option) { onRouteOverrideChange(option) }
                }
            }
            Text(
                if (routeOverride == null) "Now editing the " + detectedRoute.label.lowercase() + " sound."
                else "Pinned to the " + outputRoute.label.lowercase() + " sound.",
                Modifier.padding(start = 28.dp, end = 28.dp, top = 2.dp),
                fontSize = 12.sp,
                color = scheme.onSurfaceVariant,
            )

            SectionLabel("Extras")
            TileRow {
                ToggleTile(Icons.Rounded.VolumeUp, "Match level", "Fair comparing", "eqmatch", toggles, onToggle)
                ToggleTile(Icons.Rounded.GraphicEq, "Even volume", "All songs level", "norm", toggles, onToggle)
                ToggleTile(Icons.Rounded.FastForward, "Skip silence", "Trims gaps", "silence", toggles, onToggle)
            }

            Card {
                if (toggles["eqmatch"] != true) {
                    LabelledSlider("Preamp", "${kotlin.math.round((preamp * 24 - 12) * 10) / 10} dB", preamp, onPreampChange)
                }
                LabelledSlider(
                    "Crossfeed",
                    if (crossfeed == 0f) "Off" else "${(crossfeed * 100).roundToInt()}%",
                    crossfeed,
                    onCrossfeedChange,
                )
                LabelledSlider(
                    "Beat haptics",
                    if (hapticIntensity == 0f) "Off" else "${(hapticIntensity * 100).roundToInt()}%",
                    hapticIntensity,
                    onHapticIntensityChange,
                )
            }

            SectionLabel("Playback speed")
            TileRow {
                listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { option ->
                    val selected = option == speed
                    Text(
                        "${option.toString().removeSuffix(".0")}×",
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh)
                            .clickableScaled { onSpeedChange(option) }
                            .padding(vertical = 16.dp),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        Modifier.padding(start = 28.dp, top = 18.dp, bottom = 8.dp),
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** Tiles side by side, all as tall as the tallest. */
@Composable
private fun TileRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(vertical = 8.dp),
        content = content,
    )
}

/** A preset, drawn as the shape it puts on the sound. */
@Composable
private fun PresetTile(preset: EqPresets.Preset, lit: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val response = remember(preset.name) { equalizerResponseDb(EqPresets.bands(preset.name), sampleRate = 48_000, points = 48) }
    val line = if (lit) scheme.onPrimaryContainer else scheme.primary
    Column(
        modifier
            .clip(RoundedCornerShape(22.dp))
            .background(if (lit) scheme.primaryContainer else scheme.surfaceContainerHigh)
            .clickableScaled(onClick = onClick)
            .padding(14.dp),
    ) {
        Canvas(Modifier.fillMaxWidth().height(40.dp)) {
            val path = Path()
            response.forEachIndexed { index, db ->
                val x = size.width * index / (response.size - 1)
                val y = size.height / 2 - (db / PRESET_RANGE_DB).coerceIn(-1f, 1f) * size.height / 2
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, line, style = Stroke(width = 2.5.dp.toPx()))
        }
        Spacer(Modifier.height(10.dp))
        Text(preset.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (lit) scheme.onPrimaryContainer else scheme.onSurface)
        Text(preset.about, fontSize = 12.sp, lineHeight = 15.sp, color = (if (lit) scheme.onPrimaryContainer else scheme.onSurfaceVariant).copy(alpha = 0.85f))
    }
}

private const val PRESET_RANGE_DB = 10f

@Composable
private fun RowScope.RouteTile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, lit: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val content = if (lit) scheme.onPrimaryContainer else scheme.onSurface
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(18.dp))
            .background(if (lit) scheme.primaryContainer else scheme.surfaceContainerHigh)
            .clickableScaled(onClick = onClick)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = if (lit) scheme.onPrimaryContainer else scheme.primary)
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = content, maxLines = 1)
    }
}

@Composable
private fun RowScope.ToggleTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    about: String,
    key: String,
    toggles: Map<String, Boolean>,
    onToggle: (String, Boolean) -> Unit,
) {
    val on = toggles[key] == true
    Tile(icon, label, about, on, Modifier.weight(1f).fillMaxHeight()) { onToggle(key, !on) }
}

@Composable
private fun LabelledSlider(label: String, value: String, position: Float, onChange: (Float) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(value, fontSize = 13.sp, color = scheme.onSurfaceVariant)
        }
        Slider(
            value = position,
            onValueChange = onChange,
            colors = SliderDefaults.colors(
                thumbColor = scheme.primary,
                activeTrackColor = scheme.primary,
                inactiveTrackColor = scheme.outlineVariant,
            ),
        )
    }
}

/** 1 kHz rather than 1000 Hz — the way anyone adjusting an equalizer reads it. */
private fun formatHz(hz: Float): String =
    if (hz >= 1_000f) {
        val k = hz / 1_000f
        if (k >= 10f) "${k.roundToInt()} kHz" else "${(k * 10).roundToInt() / 10f} kHz"
    } else {
        "${hz.roundToInt()} Hz"
    }

private fun formatDb(db: Float): String {
    val rounded = (db * 10).roundToInt() / 10f
    return if (rounded > 0) "+$rounded dB" else "$rounded dB"
}
