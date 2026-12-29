package org.futo.voiceinput.settings.pages

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.futo.voiceinput.R
import org.futo.voiceinput.settings.ContentCard
import org.futo.voiceinput.settings.FORCE_SHOW_NOTICE
import org.futo.voiceinput.settings.InnerShape
import org.futo.voiceinput.settings.NavigationItem
import org.futo.voiceinput.settings.PrimaryButton
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.ScrollableList
import org.futo.voiceinput.settings.SettingsActivity
import org.futo.voiceinput.settings.SettingsCard
import org.futo.voiceinput.settings.SettingsDestination
import org.futo.voiceinput.settings.SettingsSeparator
import org.futo.voiceinput.settings.openImeOptions
import org.futo.voiceinput.settings.setSetting


@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Preview
fun TestScreen(
    voiceIntentResult: String = "Voice Intent Result",
    navController: NavHostController = rememberNavController()
) {
    var text by remember { mutableStateOf("") }

    LaunchedEffect(voiceIntentResult) {
        if ((text != voiceIntentResult) && (voiceIntentResult != "...")) {
            text = voiceIntentResult
        }
    }

    val context = LocalContext.current

    LaunchedEffect(text) {
        if (text.lowercase().trim() == "@force30days") {
            context.setSetting(FORCE_SHOW_NOTICE, true)
            navController.popBackStack("home", false, false)
        }
    }

    ScrollableList {
        ScreenTitle(title = stringResource(R.string.home_try), showBack = true, navController = navController)
        ContentCard {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text(stringResource(R.string.input_test_field)) },
                modifier = Modifier.fillMaxWidth(), minLines = 4, shape = InnerShape
            )
            PrimaryButton(stringResource(R.string.trigger_voice_input_intent),
                { (context as SettingsActivity).launchVoiceIntent() }, icon = painterResource(R.drawable.ph_microphone))
        }

        SettingsSeparator(stringResource(R.string.having_trouble))
        SettingsCard {
            NavigationItem(
                title = stringResource(R.string.open_input_method_settings),
                subtitle = stringResource(R.string.wrong_voice_input_text),
                navigate = { openImeOptions(context) },
                icon = painterResource(R.drawable.ph_keyboard)
            )
            NavigationItem(
                title = stringResource(R.string.help),
                navigate = { navController.navigate(SettingsDestination.Help.route) },
                icon = painterResource(R.drawable.ph_question)
            )
        }
    }
}