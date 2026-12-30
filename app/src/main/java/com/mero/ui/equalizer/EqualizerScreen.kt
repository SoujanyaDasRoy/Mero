package com.mero.ui.equalizer

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.Role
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mero.ui.components.pane
import com.mero.data.EqPresets
import com.mero.playback.equalizerResponseDb
import com.mero.playback.frequencyToFraction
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
            // The curve first: it is what answers every tap below it.
            // Lit by what is playing, not by a saved name: drag a dot and no preset claims the curve.
            val playing = EqPresets.presets.firstOrNull { bands == EqPresets.bands(it.name) }
            Column(Modifier.alpha(if (enabled) 1f else 0.45f)) {
                Card {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(playing?.name ?: "Your own", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Text(
                                if (!enabled) "Off: songs play as recorded" else playing?.about ?: "A curve you shaped",
                                fontSize = 13.sp,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        if (playing?.name != EqPresets.DEFAULT) {
                            TextButton(onClick = { onPresetChange(EqPresets.DEFAULT) }) { Text("Reset") }
                        }
                    }
                    Box(Modifier.padding(horizontal = 12.dp)) {
                        EqCurve(
                            bands = bands,
                            spectrum = spectrumLevels,
                            selectedIndex = selectedBand,
                            onSelect = onSelectBand,
                            onBandChange = onBandChange,
                            modifier = Modifier.fillMaxWidth().height(196.dp),
                        )
                        Text("+12 dB", Modifier.align(Alignment.TopEnd).padding(6.dp), fontSize = 10.sp, color = scheme.onSurfaceVariant)
                        Text("−12", Modifier.align(Alignment.BottomEnd).padding(6.dp), fontSize = 10.sp, color = scheme.onSurfaceVariant)
                    }
                    // Each name under the place its pitch is on the curve.
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 4.dp, bottom = 10.dp)) {
                        listOf(31f to "31", 125f to "125", 500f to "500", 2_000f to "2k", 8_000f to "8k").forEach { (hz, label) ->
                            Text(
                                label,
                                Modifier.offset(x = maxWidth * frequencyToFraction(hz) - 16.dp).width(32.dp),
                                fontSize = 11.sp,
                                textAlign = TextAlign.Center,
                                color = scheme.onSurfaceVariant,
                            )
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

                SectionLabel("Presets")
                // One row that scrolls sideways, so the curve stays in view while they are tried.
                val at = EqPresets.presets.indexOf(playing)
                val row = rememberLazyListState((at - 1).coerceAtLeast(0))
                // Reset and the output switching can light a card that is out of sight.
                LaunchedEffect(at) {
                    val shown = row.layoutInfo.visibleItemsInfo.any {
                        it.index == at && it.offset >= 0 && it.offset + it.size <= row.layoutInfo.viewportSize.width
                    }
                    if (at >= 0 && !shown) row.animateScrollToItem(at)
                }
                LazyRow(
                    state = row,
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(EqPresets.presets, key = { it.name }) { option ->
                        PresetCard(option.name, option == playing) { onPresetChange(option.name) }
                    }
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
            TextButton(onClick = onImport, Modifier.padding(start = 16.dp, top = 8.dp)) {
                Icon(Icons.Rounded.UploadFile, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import headphone profile")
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
            .background(MaterialTheme.colorScheme.surfaceContainer.pane())
            .padding(vertical = 8.dp),
        content = content,
    )
}

/** A preset drawn as the shape it puts on the sound, so it can be told apart before it is heard. */
@Composable
private fun PresetCard(name: String, lit: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val response = remember(name) { equalizerResponseDb(EqPresets.bands(name), sampleRate = 48_000, points = 48) }
    val line = if (lit) scheme.onPrimaryContainer else scheme.primary
    Column(
        Modifier
            .width(116.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(if (lit) scheme.primaryContainer else scheme.surfaceContainerHigh.pane())
            .selectable(lit, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(Modifier.fillMaxWidth().height(38.dp)) {
            val mid = size.height / 2f
            drawLine(line.copy(alpha = 0.25f), Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1.dp.toPx())
            val path = Path()
            response.forEachIndexed { i, db ->
                val x = size.width * i / (response.size - 1)
                val y = mid - (db / com.mero.playback.EqBand.MAX_GAIN_DB).coerceIn(-1f, 1f) * mid
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, line, style = Stroke(width = 2.dp.toPx()))
        }
        Text(
            name,
            fontSize = 12.sp,
            fontWeight = if (lit) FontWeight.Bold else FontWeight.Medium,
            color = if (lit) scheme.onPrimaryContainer else scheme.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun RowScope.RouteTile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, lit: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val content = if (lit) scheme.onPrimaryContainer else scheme.onSurface
    Column(
        Modifier
            .weight(1f)
            .clip(RoundedCornerShape(18.dp))
            .background(if (lit) scheme.primaryContainer else scheme.surfaceContainerHigh.pane())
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
