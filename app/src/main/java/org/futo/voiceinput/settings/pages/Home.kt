package org.futo.voiceinput.settings.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import org.futo.voiceinput.BuildConfig
import org.futo.voiceinput.PersonalVocabulary
import org.futo.voiceinput.R
import org.futo.voiceinput.migration.ConditionalModelUpdate
import org.futo.voiceinput.openURI
import org.futo.voiceinput.settings.AUDIO_HISTORY_ENABLED
import org.futo.voiceinput.settings.AUDIO_HISTORY_RETENTION_HOURS
import org.futo.voiceinput.settings.CardShape
import org.futo.voiceinput.settings.CleanupPicture
import org.futo.voiceinput.settings.ConditionalUpdate
import org.futo.voiceinput.settings.ENABLE_MULTILINGUAL
import org.futo.voiceinput.settings.HARPER_ENABLED
import org.futo.voiceinput.settings.ModelPicture
import org.futo.voiceinput.settings.NavigationItem
import org.futo.voiceinput.settings.PERSONAL_DICTIONARY
import org.futo.voiceinput.settings.S1_MINI_ENABLED
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.ScrollableList
import org.futo.voiceinput.settings.SettingsCard
import org.futo.voiceinput.settings.SettingsDestination
import org.futo.voiceinput.settings.SettingsViewModel
import org.futo.voiceinput.settings.THEME_KEY
import org.futo.voiceinput.settings.VoiceToTextPicture
import org.futo.voiceinput.settings.cardColor
import org.futo.voiceinput.settings.isParakeetSelected
import org.futo.voiceinput.settings.useAutoStop
import org.futo.voiceinput.settings.useDataStore
import org.futo.voiceinput.settings.useSelectedModel
import org.futo.voiceinput.theme.ThemeOptions

@Composable
fun ShareFeedbackOption(title: String = stringResource(R.string.send_feedback)) {
    val context = LocalContext.current
    NavigationItem(
        title = title,
        subtitle = stringResource(R.string.send_feedback_subtitle),
        navigate = { context.openURI("https://github.com/Today20092/voice-input/issues/new") },
        icon = painterResource(R.drawable.ph_chat)
    )
}

@Composable
fun IssueTrackerOption(title: String = stringResource(R.string.issue_tracker)) {
    val context = LocalContext.current
    NavigationItem(
        title = title,
        navigate = { context.openURI("https://github.com/Today20092/voice-input/issues") },
        icon = painterResource(R.drawable.ph_list)
    )
}

@Composable
private fun HomeHero(modelReady: Boolean, onTry: () -> Unit, onGetModel: () -> Unit) {
    SettingsCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            VoiceToTextPicture()
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(if (modelReady) R.string.home_ready else R.string.home_needs_model),
                style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center
            )
            Text(
                stringResource(if (modelReady) R.string.home_private else R.string.home_needs_model_body),
                style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = if (modelReady) onTry else onGetModel,
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
            ) {
                Icon(
                    painterResource(if (modelReady) R.drawable.ph_microphone else R.drawable.ph_download),
                    contentDescription = null, modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (modelReady) R.string.home_try else R.string.home_get_model))
            }
        }
    }
}

@Composable
private fun HomeTile(
    title: String, value: String, modifier: Modifier, onClick: () -> Unit, picture: @Composable () -> Unit
) {
    Surface(
        onClick = onClick, modifier = modifier, shape = CardShape,
        color = cardColor(), contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(Modifier.padding(16.dp)) {
            picture()
            Spacer(Modifier.height(10.dp))
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun cleanupSummary(): String {
    val basic = useDataStore(HARPER_ENABLED).value
    val builtIn = useSelectedModel()?.hasBuiltInCleanup == true
    val rewrite = useDataStore(S1_MINI_ENABLED).value && !builtIn
    return stringResource(when {
        basic && rewrite -> R.string.cleanup_summary_both
        basic -> R.string.cleanup_summary_basic
        rewrite -> R.string.cleanup_summary_rewrite
        builtIn -> R.string.cleanup_summary_built_in
        else -> R.string.summary_off
    })
}

@Composable
private fun recordingSummary(): String = useAutoStop()
    ?.let { pluralStringResource(R.plurals.recording_summary_auto, it.seconds, it.seconds) }
    ?: stringResource(R.string.recording_summary_tap)

@Composable
private fun wordsSummary(): String {
    val count = PersonalVocabulary.count(useDataStore(PERSONAL_DICTIONARY).value)
    return if (count == 0) stringResource(R.string.words_summary_empty)
        else pluralStringResource(R.plurals.words_summary, count, count)
}

@Composable
private fun historySummary(): String {
    val hours = useDataStore(AUDIO_HISTORY_RETENTION_HOURS).value
    return when {
        !useDataStore(AUDIO_HISTORY_ENABLED).value -> stringResource(R.string.summary_off)
        hours % 24 == 0 -> pluralStringResource(R.plurals.history_summary_days, hours / 24, hours / 24)
        else -> pluralStringResource(R.plurals.history_summary_hours, hours, hours)
    }
}

@Composable
@Preview
fun HomeScreen(
    settingsViewModel: SettingsViewModel = viewModel(),
    navController: NavHostController = rememberNavController()
) {
    fun open(destination: SettingsDestination) = navController.navigate(destination.route)
    val isMultilingual = useDataStore(ENABLE_MULTILINGUAL)
    val model = useModelSummary()
    // Two narrow tiles cannot hold large text, so they stack.
    val stackTiles = LocalDensity.current.fontScale > 1.3f

    ScrollableList {
        ScreenTitle(stringResource(R.string.home_title))

        ConditionalUnpaidNoticeWithNav(navController)
        SettingsCard {
            ConditionalUpdate(onlyWhenAvailable = true)
            ConditionalModelUpdate()
        }

        HomeHero(
            modelReady = model?.needsAttention != true,
            onTry = { open(SettingsDestination.Testing) },
            onGetModel = { open(SettingsDestination.Models) }
        )

        val modelTile: @Composable (Modifier) -> Unit = { modifier ->
            HomeTile(stringResource(R.string.model), model?.label.orEmpty(), modifier,
                { open(SettingsDestination.Models) }) { ModelPicture() }
        }
        val cleanupTile: @Composable (Modifier) -> Unit = { modifier ->
            HomeTile(stringResource(R.string.cleanup_title), cleanupSummary(), modifier,
                { open(SettingsDestination.TranscriptCleanup) }) { CleanupPicture() }
        }
        if (stackTiles) Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            modelTile(Modifier.fillMaxWidth())
            cleanupTile(Modifier.fillMaxWidth())
        } else Row(
            Modifier.padding(horizontal = 16.dp).height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            modelTile(Modifier.weight(1f).fillMaxHeight())
            cleanupTile(Modifier.weight(1f).fillMaxHeight())
        }
        Spacer(Modifier.height(12.dp))

        SettingsCard {
            if (!isParakeetSelected()) {
                NavigationItem(
                    title = stringResource(R.string.languages),
                    subtitle = if (isMultilingual.value) {
                        stringResource(R.string.multilingual_enabled_english_will_be_slower)
                    } else null,
                    navigate = { open(SettingsDestination.Languages) },
                    icon = painterResource(R.drawable.ph_translate)
                )
            }
            NavigationItem(
                title = stringResource(R.string.recording_options),
                subtitle = recordingSummary(),
                navigate = { open(SettingsDestination.Input) },
                icon = painterResource(R.drawable.ph_record)
            )
            NavigationItem(
                title = stringResource(R.string.personal_dictionary),
                subtitle = wordsSummary(),
                navigate = { open(SettingsDestination.PersonalDictionary) },
                icon = painterResource(R.drawable.ph_words)
            )
            NavigationItem(
                title = stringResource(R.string.audio_history),
                subtitle = historySummary(),
                navigate = { open(SettingsDestination.AudioHistory) },
                icon = painterResource(R.drawable.ph_history)
            )
            NavigationItem(
                title = stringResource(R.string.theme),
                subtitle = ThemeOptions[useDataStore(THEME_KEY).value]?.let { stringResource(it.name) },
                navigate = { open(SettingsDestination.Themes) },
                icon = painterResource(R.drawable.ph_palette)
            )
        }

        /* The FUTO Keyboard provider page stays hidden until a compatible upstream keyboard release
           is verified. See GitHub issue #16. */
        SettingsCard {
            NavigationItem(
                title = stringResource(R.string.help),
                navigate = { open(SettingsDestination.Help) },
                icon = painterResource(R.drawable.ph_question)
            )
            NavigationItem(
                title = stringResource(R.string.advanced),
                navigate = { open(SettingsDestination.Advanced) },
                icon = painterResource(R.drawable.ph_gear)
            )
            NavigationItem(
                title = stringResource(R.string.about),
                value = BuildConfig.VERSION_NAME,
                navigate = { open(SettingsDestination.Credits) },
                icon = painterResource(R.drawable.ph_info)
            )
        }
        Spacer(modifier = Modifier.height(20.dp))
    }
}
