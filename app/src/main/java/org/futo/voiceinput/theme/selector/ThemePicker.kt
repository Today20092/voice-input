package org.futo.voiceinput.theme.selector

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.futo.voiceinput.R
import org.futo.voiceinput.settings.ChoiceBox
import org.futo.voiceinput.settings.ThemePicture
import org.futo.voiceinput.theme.ThemeOption
import org.futo.voiceinput.theme.ThemeOptionKeys
import org.futo.voiceinput.theme.ThemeOptions
import org.futo.voiceinput.theme.UixThemeWrapper
import org.futo.voiceinput.theme.presets.VoiceInputTheme

/** A small app page in the theme's own colours, with its name below. */
@Composable
fun ThemePreview(theme: ThemeOption, isSelected: Boolean = false, onClick: () -> Unit = { }) {
    val context = LocalContext.current
    ChoiceBox(isSelected, onClick) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemePicture(remember(theme.key) { theme.obtainColors(context) })
            Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(theme.name), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (isSelected) Icon(painterResource(R.drawable.ph_check), contentDescription = null,
                    modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
fun ThemePicker(selected: String, onSelected: (ThemeOption) -> Unit) {
    val context = LocalContext.current
    val isInspecting = LocalInspectionMode.current
    val options = remember {
        ThemeOptionKeys.mapNotNull { ThemeOptions[it] }
            .filter { it.available(context) && !(isInspecting && it.dynamic) }
    }

    LazyVerticalGrid(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        columns = GridCells.Adaptive(minSize = 150.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(options, key = { it.key }) { option ->
            ThemePreview(option, isSelected = option.key == selected) { onSelected(option) }
        }
    }
}

@Preview
@Composable
private fun ThemePickerPreview() {
    UixThemeWrapper(VoiceInputTheme.obtainColors(LocalContext.current)) { ThemePicker(VoiceInputTheme.key) {} }
}
