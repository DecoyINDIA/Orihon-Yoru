package com.orihon.yoru.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.orihon.yoru.R
import com.orihon.yoru.core.*
import com.orihon.yoru.data.YoruScene
import com.orihon.yoru.platform.ArtworkLoader
import com.orihon.yoru.platform.ClockPainter
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DecimalStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val clockLayouts = listOf(ClockLayout.INLINE, ClockLayout.STACKED, ClockLayout.DATE_ONLY, ClockLayout.NONE)
private val faceNames = listOf(
    "Fraunces Light", "Fraunces Soft", "Instrument Sans Medium", "Doto", "IBM Plex Mono", "Barlow Condensed",
)

/** Orihon's unified clock controls, adapted to Yoru's front-of-artwork clock. */
@Composable
internal fun ClockControls(
    clock: ClockSettings,
    enabled: Boolean,
    changeClock: (ClockSettings) -> Unit,
    previewClock: (ClockSettings) -> Unit,
    saveClock: () -> Unit,
) {
    var advanced by rememberSaveable { mutableStateOf(false) }

    SettingsChoice(stringResource(R.string.clock_layout), clockLayouts, clock.layout, { layout ->
        stringResource(when (layout) {
            ClockLayout.INLINE -> R.string.clock_single_line
            ClockLayout.STACKED -> R.string.clock_stacked
            ClockLayout.DATE_ONLY -> R.string.clock_date_only
            ClockLayout.NONE -> R.string.clock_none
        })
    }, enabled, { changeClock(clock.copy(layout = it)) }, Modifier.testTag("clock_layout"))
    if (clock.showsTime) {
        SettingsChoice(stringResource(R.string.clock_typeface), ClockFace.entries, clock.face, { faceNames[it.ordinal] },
            enabled, { changeClock(clock.copy(face = it)) })
        SwitchRow(stringResource(R.string.clock_show_date), checked = clock.showDate, enabled = enabled,
            onChange = { changeClock(clock.copy(showDate = it)) })
    }
    SettingsRow(stringResource(R.string.clock_advanced), expanded = advanced, onClick = { advanced = !advanced })
    if (!advanced || !clock.visible) {
        if (advanced) ResetClock(clock, enabled, changeClock)
        return
    }

    Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (clock.showsTime) {
            PaperSlider(stringResource(R.string.clock_size_percent, (clock.sizeScale * 100).roundToInt()),
                clock.sizeScale, enabled, { previewClock(clock.copy(sizeScale = it)) },
                ClockSettings.MIN_SIZE..ClockSettings.MAX_SIZE, 15, saveClock)
        }
        PaperSlider(stringResource(R.string.clock_vertical_percent, (clock.verticalFraction * 100).roundToInt()),
            clock.verticalFraction, enabled, { previewClock(clock.copy(verticalFraction = it)) },
            ClockSettings.MIN_TOP..ClockSettings.MAX_TOP, 0, saveClock)
        SettingsChoice(stringResource(R.string.clock_alignment), ClockAlignment.entries, clock.alignment, { alignment ->
            stringResource(when (alignment) {
                ClockAlignment.LEFT -> R.string.clock_left
                ClockAlignment.CENTRE -> R.string.clock_centre
                ClockAlignment.RIGHT -> R.string.clock_right
            })
        }, enabled, { changeClock(clock.copy(alignment = it)) })
        if (clock.showDate || clock.layout == ClockLayout.DATE_ONLY) {
            SettingsChoice(stringResource(R.string.clock_date_format), ClockDateFormat.entries, clock.dateFormat, { format ->
                stringResource(when (format) {
                    ClockDateFormat.LONG -> R.string.clock_date_long
                    ClockDateFormat.SHORT -> R.string.clock_date_short
                    ClockDateFormat.COMPACT -> R.string.clock_date_compact
                })
            }, enabled, { changeClock(clock.copy(dateFormat = it)) })
        }
        if (clock.showsTime) {
            SettingsChoice(stringResource(R.string.clock_time_format), HourFormat.entries, clock.hourFormat, { format ->
                stringResource(when (format) {
                    HourFormat.SYSTEM -> R.string.clock_time_system
                    HourFormat.H12 -> R.string.clock_time_12
                    HourFormat.H24 -> R.string.clock_time_24
                })
            }, enabled, { changeClock(clock.copy(hourFormat = it)) })
        }
        SettingsChoice(stringResource(R.string.clock_colour), ClockColour.entries, clock.colour, { colour ->
            stringResource(if (colour == ClockColour.AUTO) R.string.clock_colour_auto else R.string.clock_colour_lamplight)
        }, enabled, { changeClock(clock.copy(colour = it)) })
        if (DecimalStyle.of(LocalConfiguration.current.locales[0]).zeroDigit != '0') {
            SwitchRow(stringResource(R.string.clock_latin_numerals), checked = clock.latinDigits, enabled = enabled,
                onChange = { changeClock(clock.copy(latinDigits = it)) })
        }
        ResetClock(clock, enabled, changeClock)
    }
}

@Composable
private fun ResetClock(clock: ClockSettings, enabled: Boolean, changeClock: (ClockSettings) -> Unit) {
    if (clock != ClockSettings()) {
        PaperAction(onClick = { changeClock(ClockSettings()) }, enabled = enabled, style = PaperActionStyle.LINK) {
            Text(stringResource(R.string.clock_reset))
        }
    }
}

/** A Home-screen preview: the scene as the live wallpaper renders it, with the clock drawn over it. */
@Composable
internal fun ClockPreview(scene: YoruScene?, clock: ClockSettings, modifier: Modifier) {
    val context = LocalContext.current
    val loader = remember { ArtworkLoader(context) }
    val painter = remember { ClockPainter(context) }
    val window = LocalWindowInfo.current.containerSize
    val aspect = if (window.width > 0 && window.height > 0) {
        (minOf(window.width, window.height).toFloat() / maxOf(window.width, window.height)).coerceIn(.4f, .8f)
    } else 9f / 20f
    val renderWidth = 360
    val renderHeight = (renderWidth / aspect).roundToInt()
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            val current = Instant.now()
            delay((nextMinute(current).toEpochMilli() - current.toEpochMilli()).coerceAtLeast(1L))
            now = ZonedDateTime.now()
        }
    }
    val base by produceState<Pair<Bitmap, Int>?>(null, scene?.id, renderHeight) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val art = loader.render(scene?.takeIf { it.available }, renderWidth, renderHeight)
                art to painter.autoColour(art, renderWidth, renderHeight)
            }.getOrNull()
        }
    }
    val composite by produceState<Bitmap?>(null, base, clock, now) {
        val source = base ?: return@produceState
        value = withContext(Dispatchers.Default) {
            source.first.copy(Bitmap.Config.ARGB_8888, true).also { frame ->
                painter.draw(android.graphics.Canvas(frame), clock, now, source.second)
            }
        }
    }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, maxHeight * aspect)
        Box(Modifier.width(width).aspectRatio(aspect).paper(PaperLeaf, PaperLevel.LEAF, grain = false)
            .testTag("clock_preview")) {
            composite?.let {
                Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize().padding(end = 2.dp, bottom = 2.dp))
            }
        }
    }
}

@Composable
internal fun SettingsHeading(title: String) {
    HorizontalDivider(Modifier.padding(top = 16.dp), color = PaperInk.copy(alpha = .2f))
    Text(title, Modifier.padding(top = 12.dp, bottom = 4.dp).semantics { heading() },
        style = MaterialTheme.typography.titleMedium)
}

@Composable
internal fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    expanded: Boolean? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val state = expanded?.let { stringResource(if (it) R.string.setting_expanded else R.string.setting_collapsed) }
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { if (state != null) stateDescription = state }
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) PaperInk else PaperMuted)
            if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium, color = PaperMuted)
        }
        val rotation = when (expanded) {
            true -> 180f
            false -> 0f
            null -> if (LocalLayoutDirection.current == LayoutDirection.Rtl) 90f else -90f
        }
        PaperIcon(R.drawable.settings_expand, modifier = Modifier.rotate(rotation), tint = PaperMuted)
    }
}

@Composable
internal fun <T> SettingsChoice(
    title: String, choices: List<T>, selectedValue: T, label: @Composable (T) -> String,
    enabled: Boolean, onChoose: (T) -> Unit, modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        SettingsRow(title, value = label(selectedValue), expanded = expanded, enabled = enabled, modifier = modifier,
            onClick = { expanded = true })
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, containerColor = PaperLeaf) {
            choices.forEach { option ->
                DropdownMenuItem(text = { Text(label(option)) }, onClick = { onChoose(option); expanded = false },
                    leadingIcon = { RadioButton(selected = option == selectedValue, onClick = null) },
                    modifier = Modifier.semantics { selected = option == selectedValue })
            }
        }
    }
}

@Composable
internal fun SwitchRow(title: String, checked: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true,
                       onChange: (Boolean) -> Unit) {
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked, onCheckedChange = null, enabled = enabled)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaperSlider(label: String, value: Float, enabled: Boolean, onChange: (Float) -> Unit,
                        range: ClosedFloatingPointRange<Float>, steps: Int, onFinished: () -> Unit) {
    val slider = remember(range, steps) { SliderState(value, steps, trackRange = range) }
    slider.value = value
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Slider(state = slider, enabled = enabled, onValueChange = onChange,
            onValueChangeFinished = onFinished, modifier = Modifier.semantics { contentDescription = label })
    }
}

