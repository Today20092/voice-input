package org.futo.voiceinput.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Alignment.Companion.CenterVertically
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import kotlin.math.roundToLong
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.futo.voiceinput.R
import org.futo.voiceinput.theme.Typography
import org.futo.voiceinput.theme.UixThemeAuto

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

/** Corners of a box or a choice inside a card. */
val InnerShape = RoundedCornerShape(14.dp)

/** Card fill. Themes with one colour for page and surface get a slight tint, so cards stay visible. */
@Composable
fun cardColor(): Color = cardColor(MaterialTheme.colorScheme)

fun cardColor(colors: ColorScheme): Color =
    if (colors.surface == colors.background) lerp(colors.surface, colors.onSurface, 0.05f) else colors.surface

/** One whole page: the theme, the background and the safe edges. Every activity starts with it. */
@Composable
fun AppPage(content: @Composable () -> Unit) {
    UixThemeAuto {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}

/** The look of every card. Pages use [SettingsCard] for rows and [ContentCard] for text and controls. */
@Composable
fun CardSurface(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val text = MaterialTheme.colorScheme.onSurface
    if (onClick == null) Surface(modifier, CardShape, cardColor(), text, content = content)
    else Surface(onClick, modifier, shape = CardShape, color = cardColor(), contentColor = text, content = content)
}

/** A card with text, fields and buttons under each other. */
@Composable
fun ContentCard(content: @Composable ColumnScope.() -> Unit) {
    CardSurface(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/** A box inside a card, for an example or one item. */
@Composable
fun InnerBox(
    modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.background, content: @Composable () -> Unit
) = Surface(modifier, InnerShape, color, content = content)

/** One of a few choices shown next to each other. */
@Composable
fun ChoiceBox(selected: Boolean, onSelect: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.clip(InnerShape).selectable(selected, role = Role.RadioButton, onClick = onSelect),
        shape = InnerShape,
        color = if (selected) colors.secondaryContainer else colors.background,
        contentColor = if (selected) colors.onSecondaryContainer else colors.onBackground,
        border = BorderStroke(2.dp, if (selected) colors.primary else Color.Transparent),
        content = content
    )
}

@Composable
fun CardHeading(text: String) {
    Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
fun BodyText(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** [BodyText] on the page itself, in line with the page title. */
@Composable
fun PageText(text: String) = BodyText(text, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp))

/** Extra text that stays closed until someone asks for it. */
@Composable
fun MoreDetails(title: String, content: @Composable ColumnScope.() -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton(
            onClick = { expanded = !expanded },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            contentPadding = PaddingValues(vertical = 8.dp),
            shape = InnerShape,
            modifier = Modifier.fillMaxWidth().semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
        ) {
            Text(title, Modifier.weight(1f))
            Icon(if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null)
        }
        if (expanded) Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)

@Composable
private fun ButtonLabel(text: String, icon: Painter?) {
    if (icon != null) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
    }
    Text(text, textAlign = TextAlign.Center)
}

/** The main action of a page or card. It fills the width unless [modifier] says otherwise. */
@Composable
fun PrimaryButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier.fillMaxWidth(), enabled: Boolean = true, icon: Painter? = null
) = Button(onClick, modifier.heightIn(min = 48.dp), enabled, contentPadding = ButtonPadding) { ButtonLabel(text, icon) }

/** Any other action with a button shape. [danger] marks one that removes something. */
@Composable
fun SecondaryButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier.fillMaxWidth(), enabled: Boolean = true,
    icon: Painter? = null, danger: Boolean = false
) = OutlinedButton(
    onClick, modifier.heightIn(min = 48.dp), enabled, contentPadding = ButtonPadding,
    colors = ButtonDefaults.outlinedButtonColors(
        contentColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
) { ButtonLabel(text, icon) }

/** A quiet action. [danger] marks one that removes something. */
@Composable
fun TextAction(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, danger: Boolean = false
) = TextButton(
    onClick, modifier, enabled,
    colors = ButtonDefaults.textButtonColors(
        contentColor = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
) { ButtonLabel(text, null) }

/** The buttons at the end of a page, the main one first. */
@Composable
fun PageActions(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/** Where the person is in a task of a few steps. */
@Composable
fun StepBar(step: Int, steps: Int) {
    Row(Modifier.semantics { contentDescription = "Step $step of $steps" }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(steps) { index ->
            Box(Modifier.size(44.dp, 5.dp).background(
                if (index < step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape))
        }
    }
}

/** A page with one message and one main action, such as a setup step. It sits in the middle when it fits. */
@Composable
fun MessagePage(
    icon: Painter, title: String, step: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
        ) {
            step?.invoke()
            Box(Modifier.size(96.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text(title, Modifier.semantics { heading() }, style = Typography.headlineSmall, textAlign = TextAlign.Center)
            content()
        }
    }
}

/** Centred text for a [MessagePage]. */
@Composable
fun MessageText(text: String) {
    Text(text, Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A group of related rows, with a line between them. It takes no space when it has no rows. */
@Composable
fun SettingsCard(content: @Composable () -> Unit) {
    val line = MaterialTheme.colorScheme.outlineVariant
    var dividers by remember { mutableStateOf(emptyList<Int>()) }
    var empty by remember { mutableStateOf(false) }
    CardSurface(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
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

/** A short note. [error] marks something that went wrong; screen readers then say it at once. */
@Composable
@Preview
fun Tip(text: String = "This is an example tip", onDismiss: (() -> Unit)? = null, error: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    InnerBox(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            .then(if (error) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
        color = if (error) colors.errorContainer else colors.primaryContainer
    ) {
        Column {
            Text(text, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = Typography.bodyMedium)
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
    // Saved settings load just after a page returns, so it is short at first and Android cuts the scroll position.
    // This puts the page back once it is long enough again, unless someone already scrolls.
    var saved by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(scrollState) {
        val target = saved
        if (target > 0) withTimeoutOrNull(1000) {
            snapshotFlow { scrollState.maxValue in target until Int.MAX_VALUE || scrollState.isScrollInProgress }.first { it }
            if (!scrollState.isScrollInProgress) scrollState.scrollTo(target)
        }
        snapshotFlow { scrollState.value }.collect { saved = it }
    }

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


