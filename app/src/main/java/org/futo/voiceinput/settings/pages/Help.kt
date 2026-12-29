package org.futo.voiceinput.settings.pages

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.futo.voiceinput.R
import org.futo.voiceinput.settings.NavigationItem
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.ScrollableList
import org.futo.voiceinput.settings.SettingsCard
import org.futo.voiceinput.settings.SettingsDestination
import org.futo.voiceinput.settings.SettingsSeparator
import org.futo.voiceinput.settings.openImeOptions

private enum class KeyboardSupport(@DrawableRes val icon: Int) {
    Yes(R.drawable.ph_check), Maybe(R.drawable.ph_warning), No(R.drawable.ph_cross)
}

private data class KeyboardEntry(@StringRes val name: Int, @StringRes val note: Int, val support: KeyboardSupport)

private val KEYBOARDS = listOf(
    KeyboardEntry(R.string.heliboard, R.string.keyboard_works, KeyboardSupport.Yes),
    KeyboardEntry(R.string.aosp_keyboard, R.string.keyboard_works, KeyboardSupport.Yes),
    KeyboardEntry(R.string.anysoftkeyboard, R.string.keyboard_works, KeyboardSupport.Yes),
    KeyboardEntry(R.string.unexpected_keyboard, R.string.keyboard_works, KeyboardSupport.Yes),
    KeyboardEntry(R.string.florisboard, R.string.keyboard_untested, KeyboardSupport.Maybe),
    KeyboardEntry(R.string.grammarly_keyboard, R.string.keyboard_privacy, KeyboardSupport.Maybe),
    KeyboardEntry(R.string.microsoft_swiftkey, R.string.keyboard_swiftkey, KeyboardSupport.Maybe),
    KeyboardEntry(R.string.gboard, R.string.keyboard_no, KeyboardSupport.No),
    KeyboardEntry(R.string.samsung_keyboard_one_ui_5, R.string.keyboard_no, KeyboardSupport.No),
    KeyboardEntry(R.string.typewise, R.string.keyboard_no, KeyboardSupport.No),
    KeyboardEntry(R.string.simple_keyboard, R.string.keyboard_no, KeyboardSupport.No)
)

@Composable
private fun KeyboardRow(entry: KeyboardEntry) {
    val colors = MaterialTheme.colorScheme
    val tint: Color = when (entry.support) {
        KeyboardSupport.Yes -> colors.primary
        KeyboardSupport.Maybe -> colors.onSurfaceVariant
        KeyboardSupport.No -> colors.error
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = 7.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(painterResource(entry.support.icon), contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(entry.name), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(entry.note), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun HelpText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
@Preview
fun HelpScreen(navController: NavHostController = rememberNavController()) {
    val context = LocalContext.current

    ScrollableList {
        ScreenTitle(title = stringResource(R.string.help), showBack = true, navController = navController)

        SettingsCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.help_how_title), style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() })
                HelpText(stringResource(R.string.help_how_1))
                HelpText(stringResource(R.string.help_how_2))
                HelpText(stringResource(R.string.help_how_3))
            }
        }

        SettingsCard {
            Column(Modifier.padding(16.dp)) {
                Text(stringResource(R.string.help_keyboards_title), style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(bottom = 6.dp).semantics { heading() })
                KEYBOARDS.forEach { KeyboardRow(it) }
                Spacer(Modifier.height(6.dp))
                HelpText(stringResource(R.string.help_futo_keyboard_external))
                Spacer(Modifier.height(6.dp))
                HelpText(stringResource(R.string.help_paragraph_5))
            }
        }

        SettingsCard {
            NavigationItem(
                title = stringResource(R.string.help_wrong_title),
                subtitle = stringResource(R.string.wrong_voice_input_text),
                navigate = { openImeOptions(context) },
                icon = painterResource(R.drawable.ph_keyboard)
            )
        }

        SettingsSeparator(stringResource(R.string.help_report_title))
        SettingsCard {
            NavigationItem(
                title = stringResource(R.string.diagnostics),
                subtitle = stringResource(R.string.diagnostics_subtitle),
                navigate = { navController.navigate(SettingsDestination.Diagnostics.route) },
                icon = painterResource(R.drawable.ph_bug)
            )
            ShareFeedbackOption()
            IssueTrackerOption()
        }
    }
}
