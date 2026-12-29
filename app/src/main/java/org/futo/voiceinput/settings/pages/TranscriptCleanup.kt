package org.futo.voiceinput.settings.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.futo.voiceinput.R
import org.futo.voiceinput.settings.CardHeading
import org.futo.voiceinput.settings.HARPER_ENABLED
import org.futo.voiceinput.settings.PageText
import org.futo.voiceinput.settings.S1_MINI_ENABLED
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.ScrollableList
import org.futo.voiceinput.settings.SettingsKey
import org.futo.voiceinput.settings.useDataStore
import org.futo.voiceinput.settings.useSelectedModel

@Composable
fun TranscriptCleanupScreen(navController: NavHostController = rememberNavController()) {
    val basicEnabled = useDataStore(HARPER_ENABLED).value
    val builtInCleanup = useSelectedModel()?.hasBuiltInCleanup == true
    val rewriteEnabled = useDataStore(S1_MINI_ENABLED).value && !builtInCleanup
    ScrollableList {
        ScreenTitle(stringResource(R.string.cleanup_title), showBack = true, navController = navController)
        PageText("Choose how to clean up your text after you stop recording. Both options work offline.")
        if (basicEnabled && rewriteEnabled) {
            PageText("For eligible English text, AI rewrite runs first, then Basic text cleanup. Personal vocabulary corrections run last.")
        }
        HarperOptions()
        S1MiniOptions(showTitle = false)
    }
}

@Composable
internal fun CleanupToggle(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
internal fun CleanupRadio(title: String, options: List<Pair<String, String>>, setting: SettingsKey<String>) {
    val value = useDataStore(setting)
    Column(Modifier.selectableGroup()) {
        CardHeading(title)
        options.forEach { (id, label) ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                    selected = value.value == id, role = Role.RadioButton,
                    onClick = { value.setValue(id) }
                ).padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RadioButton(selected = value.value == id, onClick = null)
                Text(label, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
