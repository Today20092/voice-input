package org.futo.voiceinput.settings.pages

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.futo.voiceinput.MULTILINGUAL_MODELS
import org.futo.voiceinput.R
import org.futo.voiceinput.settings.ALLOW_UNDERTRAINED_LANGUAGES
import org.futo.voiceinput.settings.BEAM_SEARCH
import org.futo.voiceinput.settings.DISALLOW_SYMBOLS
import org.futo.voiceinput.settings.DevOnlySettings
import org.futo.voiceinput.settings.MULTILINGUAL_MODEL_INDEX
import org.futo.voiceinput.settings.NavigationItem
import org.futo.voiceinput.settings.ENABLE_30S_LIMIT
import org.futo.voiceinput.settings.SettingsCard
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.ScrollableList
import org.futo.voiceinput.settings.SettingToggleDataStore
import org.futo.voiceinput.settings.SettingsViewModel
import org.futo.voiceinput.settings.UNOBTRUSIVE_RECOGNIZER
import org.futo.voiceinput.settings.isParakeetSelected
import org.futo.voiceinput.settings.openImeOptions
import org.futo.voiceinput.settings.useDataStore

@Composable
@Preview
fun AdvancedScreen(
    settingsViewModel: SettingsViewModel = viewModel(),
    navController: NavHostController = rememberNavController()
) {
    val context = LocalContext.current
    val parakeetSelected = isParakeetSelected()
    val (_, setMultilingualIdx) = useDataStore(
        key = MULTILINGUAL_MODEL_INDEX.key,
        default = MULTILINGUAL_MODEL_INDEX.default
    )

    ScrollableList {
        ScreenTitle(title = stringResource(id = R.string.advanced), showBack = true, navController = navController)

        SettingsCard {
            NavigationItem(
                title = "Model comparison",
                subtitle = "Compare speed and results on this phone",
                navigate = { context.startActivity(android.content.Intent(context, org.futo.voiceinput.benchmark.ModelComparisonActivity::class.java)) }
            )
            NavigationItem(
                title = stringResource(R.string.open_input_method_settings),
                navigate = { openImeOptions(context) }
            )
        }

        SettingsCard {
            SettingToggleDataStore(
                stringResource(R.string.unobtrusive_recognizer),
                UNOBTRUSIVE_RECOGNIZER,
                subtitle = stringResource(R.string.unobtrusive_recognizer_subtitle)
            )
            SettingToggleDataStore(stringResource(R.string.re_enable_30s_limit), ENABLE_30S_LIMIT)

            if (!parakeetSelected) {
                SettingToggleDataStore(
                    stringResource(R.string.suppress_non_speech_annotations),
                    DISALLOW_SYMBOLS,
                    subtitle = stringResource(R.string.suppress_non_speech_annotations_subtitle)
                )

                SettingToggleDataStore(stringResource(R.string.use_beam_search), BEAM_SEARCH, subtitle = stringResource(R.string.recommended))

                SettingToggleDataStore(
                    stringResource(R.string.allow_undertrained_languages),
                    ALLOW_UNDERTRAINED_LANGUAGES,
                    subtitle = stringResource(R.string.allow_undertrained_languages_subtitle),
                    onChanged = {
                        // Automatically change model to largest one
                        if(it) {
                            setMultilingualIdx(MULTILINGUAL_MODELS.size - 1)
                        }
                    }
                )
            }
        }

        S1MiniRuntimeOptions()
        DevOnlySettings()
    }
}
