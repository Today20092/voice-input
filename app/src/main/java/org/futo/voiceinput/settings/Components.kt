package org.futo.voiceinput.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.CenterVertically
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.futo.voiceinput.R
import org.futo.voiceinput.theme.Typography
import kotlin.math.roundToLong

@Composable
fun ScreenTitle(title: String, showBack: Boolean = false, navController: NavHostController = rememberNavController(), onBack: (() -> Unit)? = null) {
    val navigateBack = stringResource(R.string.navigate_back)
    val rowModifier = if(showBack) {
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = navigateBack) { if (onBack != null) onBack() else navController.navigateUp() }
    } else {
        Modifier.fillMaxWidth()
    }
    Row(modifier = rowModifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalAlignment = CenterVertically) {
        if(showBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            Spacer(modifier = Modifier.width(14.dp))
        }
        Text(title, style = Typography.headlineMedium, modifier = Modifier.semantics { heading() })
    }
}

/** A label above a card or a group of rows. */
@Composable
fun SettingsSeparator(text: String) {
    Text(text, style = Typography.labelLarge,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp).semantics { heading() })
}

val CardShape = RoundedCornerShape(22.dp)

/** Card fill. Themes with one colour for page and surface get a slight tint, so cards stay visible. */
@Composable
fun cardColor(): Color {
    val colors = MaterialTheme.colorScheme
    return if (colors.surface == colors.background) lerp(colors.surface, colors.onSurface, 0.05f) else colors.surface
}

/** A group of related rows, with a line between them. It takes no space when it has no rows. */
@Composable
fun SettingsCard(content: @Composable () -> Unit) {
    val line = MaterialTheme.colorScheme.outlineVariant
    var dividers by remember { mutableStateOf(emptyList<Int>()) }
    var empty by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = CardShape, color = cardColor(), contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Layout(content, Modifier.drawWithContent {
            drawContent()
            dividers.forEach { drawRect(line, Offset(0f, it.toFloat()), Size(size.width, 1.dp.toPx())) }
        }) { measurables, constraints ->
            val rows = measurables.map { it.measure(constraints.copy(minHeight = 0)) }.filter { it.height > 0 }
            val tops = rows.runningFold(0) { y, row -> y + row.height }
            dividers = tops.drop(1).dropLast(1)
            empty = rows.isEmpty()
            layout(constraints.maxWidth, tops.last()) {
                rows.forEachIndexed { index, row -> row.placeRelative(0, tops[index]) }
            }
        }
    }
    if (!empty) Spacer(Modifier.height(12.dp))
}

@Composable
@Preview
fun Tip(text: String = "This is an example tip", onDismiss: (() -> Unit)? = null) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp), shape = RoundedCornerShape(16.dp)
    ) {
        Column {
            Text(
                text,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = Typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            if (onDismiss != null) {
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text(stringResource(R.string.dismiss))
                }
            }
        }
    }
}

@Composable
fun SettingItem(
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    icon: (@Composable () -> Unit)? = null,
    disabled: Boolean = false,
    content: @Composable () -> Unit
) {
    Row(
        verticalAlignment = CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(0.dp, 60.dp)
            .clickable(enabled = !disabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        icon?.invoke()
        Column(modifier = Modifier.weight(1f).alpha(if (disabled) 0.5f else 1.0f)) {
            Text(title, style = Typography.titleSmall)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = Typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        content()
    }
}

/** The icon at the start of a row. */
@Composable
fun RowIcon(painter: Painter) {
    Icon(painter, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
}

@Composable
fun NavigationItem(
    title: String, navigate: () -> Unit, icon: Painter? = null, subtitle: String? = null, value: String? = null
) {
    SettingItem(
        title = title,
        subtitle = subtitle,
        onClick = navigate,
        icon = icon?.let { { RowIcon(it) } }
    ) {
        if (value != null) {
            Text(value, style = Typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SettingToggleRaw(
    title: String,
    enabled: Boolean,
    setValue: (Boolean) -> Unit,
    subtitle: String? = null,
    disabled: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
    onChanged: ((Boolean) -> Unit)? = null,
) {
    SettingItem(
        title = title,
        subtitle = subtitle,
        onClick = {
            if (!disabled) {
                setValue(!enabled)
                onChanged?.invoke(!enabled)
            }
        },
        icon = icon
    ) {
        Switch(checked = enabled, onCheckedChange = {
            if (!disabled) {
                setValue(!enabled)
                onChanged?.invoke(!enabled)
            }
        }, enabled = !disabled)
    }
}

@Composable
fun SettingToggleDataStoreItem(
    title: String,
    dataStoreItem: DataStoreItem<Boolean>,
    subtitle: String? = null,
    disabledSubtitle: String? = null,
    disabled: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
    onChanged: ((Boolean) -> Unit)? = null,
) {
    val (enabled, setValue) = dataStoreItem

    val subtitleValue = if (!enabled && disabledSubtitle != null) {
        disabledSubtitle
    } else {
        subtitle
    }

    SettingToggleRaw(title, enabled, { setValue(it) }, subtitleValue, disabled, icon, onChanged)
}

@Composable
fun SettingToggleDataStore(
    title: String,
    setting: SettingsKey<Boolean>,
    subtitle: String? = null,
    disabledSubtitle: String? = null,
    disabled: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
    onChanged: ((Boolean) -> Unit)? = null,
) {
    SettingToggleDataStoreItem(
        title, useDataStore(setting.key, setting.default), subtitle, disabledSubtitle, disabled, icon, onChanged)
}

@Composable
fun SettingSliderDataStore(
    title: String,
    setting: SettingsKey<Long>,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    valueLabel: @Composable (Long) -> String,
    subtitle: String? = null,
    icon: Painter? = null
) {
    val (value, setValue) = useDataStore(setting)
    val stepSize = if(steps > 0) {
        (valueRange.endInclusive - valueRange.start) / (steps + 1)
    } else {
        1.0f
    }

    fun roundedValue(rawValue: Float): Long {
        val steppedValue = if(steps > 0) {
            valueRange.start + (((rawValue - valueRange.start) / stepSize).roundToLong() * stepSize)
        } else {
            rawValue
        }

        return steppedValue
            .coerceIn(valueRange.start, valueRange.endInclusive)
            .roundToLong()
    }

    val clampedValue = value.coerceIn(valueRange.start.roundToLong(), valueRange.endInclusive.roundToLong())
    val label = valueLabel(clampedValue)

    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            icon?.let { RowIcon(it) }
            Column(Modifier.weight(1f)) {
                Text(title, style = Typography.titleSmall)
                subtitle?.let {
                    Text(it, style = Typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(label, style = Typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            value = clampedValue.toFloat(),
            onValueChange = { setValue(roundedValue(it)) },
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
            modifier = Modifier.semantics { contentDescription = title; stateDescription = label }
        )
    }
}

@Composable
fun<T> SettingRadio(
    title: String,
    options: List<T>,
    optionNames: List<String>,
    setting: SettingsKey<T>,
    onChanged: (() -> Unit)? = null,
    disabled: Boolean = false,
    normalizeValue: (T) -> T = { it }
) {
    val (value, setValue) = useDataStore(key = setting.key, default = setting.default)
    SettingRadio(
        title = title,
        options = options,
        optionNames = optionNames,
        value = normalizeValue(value),
        onSelect = {
            setValue(it)
            onChanged?.invoke()
        },
        disabled = disabled
    )
}

@Composable
fun<T> SettingRadio(
    title: String,
    options: List<T>,
    optionNames: List<String>,
    value: T,
    onSelect: (T) -> Unit,
    disabled: Boolean = false
) {
    SettingsSeparator(title)
    SettingsCard {
        options.zip(optionNames).forEach {
            SettingItem(
                title = it.second,
                onClick = { if(!disabled) onSelect(it.first) },
                disabled = disabled,
                icon = { RadioButton(selected = value == it.first, onClick = {
                    if(!disabled) onSelect(it.first)
                }, enabled = !disabled) }
            ) { }
        }
    }
}

@Composable
fun ScrollableList(content: @Composable () -> Unit) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
    ) {
        content()
    }
}

@Composable
fun SettingListLazy(content: LazyListScope.() -> Unit) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
    ) {
        content()
    }
}


