package org.futo.voiceinput.settings.pages

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import kotlinx.coroutines.launch
import org.futo.voiceinput.R
import org.futo.voiceinput.settings.AutoStopPicture
import org.futo.voiceinput.settings.ENABLE_SOUND
import org.futo.voiceinput.settings.EndOfSpeechProfile
import org.futo.voiceinput.settings.MANUAL_STOP_DRAIN_MS
import org.futo.voiceinput.settings.PREFER_BT_MIC
import org.futo.voiceinput.settings.REQUEST_AUDIO_FOCUS
import org.futo.voiceinput.settings.RowIcon
import org.futo.voiceinput.settings.ScreenTitle
import org.futo.voiceinput.settings.ScrollableList
import org.futo.voiceinput.settings.SettingSliderDataStore
import org.futo.voiceinput.settings.SettingToggleDataStore
import org.futo.voiceinput.settings.SettingsCard
import org.futo.voiceinput.settings.SettingsViewModel
import org.futo.voiceinput.settings.setAutoStop
import org.futo.voiceinput.settings.useAutoStop

@Composable
private fun StopChoice(title: String, label: String, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = modifier.clip(shape).selectable(selected, role = Role.RadioButton, onClick = onSelect),
        shape = shape,
        color = if (selected) colors.secondaryContainer else colors.background,
        contentColor = if (selected) colors.onSecondaryContainer else colors.onBackground,
        border = BorderStroke(2.dp, if (selected) colors.primary else Color.Transparent)
    ) {
        Column(
            Modifier.heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center)
            Text(label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
        }
    }
}

/** When a recording ends: after a silence, or only when the user stops it (null). */
@Composable
private fun AutoStopCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current = useAutoStop()
    val labels = mapOf(
        EndOfSpeechProfile.Fast to R.string.end_of_speech_fast,
        EndOfSpeechProfile.Balanced to R.string.end_of_speech_balanced,
        EndOfSpeechProfile.Patient to R.string.end_of_speech_patient
    )
    val choices: List<EndOfSpeechProfile?> = EndOfSpeechProfile.entries + null
    val columns = if (LocalDensity.current.fontScale > 1.3f) 2 else 4
    SettingsCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.auto_stop_title), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            AutoStopPicture(current?.seconds)
            Text(
                current?.let { pluralStringResource(R.plurals.recording_summary_auto, it.seconds, it.seconds) }
                    ?: stringResource(R.string.recording_summary_tap),
                style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                choices.chunked(columns).forEach { row ->
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { choice ->
                            StopChoice(
                                title = choice?.let { stringResource(R.string.seconds_short, it.seconds) }
                                    ?: stringResource(R.string.auto_stop_tap),
                                label = stringResource(choice?.let(labels::getValue) ?: R.string.auto_stop_tap_label),
                                selected = choice == current,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            ) { scope.launch { context.setAutoStop(choice) } }
                        }
                    }
                }
            }
            Text(stringResource(R.string.auto_stop_hold_tip), style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
@Preview
fun InputScreen(
    settingsViewModel: SettingsViewModel = viewModel(),
    navController: NavHostController = rememberNavController()
) {
    ScrollableList {
        ScreenTitle(title = stringResource(id = R.string.recording_options), showBack = true, navController = navController)

        AutoStopCard()

        SettingsCard {
            SettingToggleDataStore(stringResource(R.string.request_audio_focus), REQUEST_AUDIO_FOCUS,
                icon = { RowIcon(painterResource(R.drawable.ph_pause)) })
            SettingToggleDataStore(stringResource(R.string.prefer_bt_device), PREFER_BT_MIC,
                icon = { RowIcon(painterResource(R.drawable.ph_bluetooth)) })
            SettingToggleDataStore(stringResource(R.string.sounds), ENABLE_SOUND,
                icon = { RowIcon(painterResource(R.drawable.ph_speaker)) })
        }

        SettingsCard {
            SettingSliderDataStore(
                title = stringResource(R.string.manual_stop_drain),
                subtitle = stringResource(R.string.manual_stop_drain_info),
                setting = MANUAL_STOP_DRAIN_MS,
                valueRange = 0f..1500f,
                steps = 14,
                valueLabel = { stringResource(R.string.manual_stop_drain_value, it / 1000f) },
                icon = painterResource(R.drawable.ph_scissors)
            )
        }
    }
}
