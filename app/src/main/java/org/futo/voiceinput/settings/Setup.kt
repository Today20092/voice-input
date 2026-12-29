package org.futo.voiceinput.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import org.futo.voiceinput.R


/** Where the person is in the two setup steps. */
@Composable
private fun SetupStep(step: Int) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(2) { index ->
                Box(Modifier.size(44.dp, 5.dp).background(
                    if (index < step) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape))
            }
        }
        BodyText(stringResource(if (step == 1) R.string.step_1_of_2 else R.string.step_2_of_2))
    }
}

fun openImeOptions(context: Context) {
    // TODO: look into direct boot to get rid of direct boot warning?
    val intent = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)

    intent.flags = (Intent.FLAG_ACTIVITY_NEW_TASK
            or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            or Intent.FLAG_ACTIVITY_NO_HISTORY
            or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)

    context.startActivity(intent)
    // TODO: I believe some keyboards seem to poll repeatedly to see if it got enabled yet,
    // to exit settings and go back to the app, not requiring the user to press back
}

// TODO: May wish to have a skip option
@Composable
@Preview
fun SetupEnableIME(onClick: () -> Unit = { }) {
    val context = LocalContext.current

    val launchImeOptions = {
        openImeOptions(context)
        onClick()
    }

    MessagePage(painterResource(R.drawable.ph_keyboard), stringResource(R.string.setup_ime_title), { SetupStep(1) }) {
        MessageText(stringResource(R.string.enable_ime_body, stringResource(R.string.voice_input_method)))
        PrimaryButton(stringResource(R.string.open_input_method_settings), launchImeOptions)
    }
}

@Composable
@Preview
fun SetupEnableMic(onClick: () -> Unit = { }) {
    val context = LocalContext.current

    var askedCount by remember { mutableStateOf(0) }
    val askMicAccess = {
        if (askedCount++ >= 2) {
            val packageName = context.packageName
            val myAppSettings = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse(
                    "package:$packageName"
                )
            )
            myAppSettings.addCategory(Intent.CATEGORY_DEFAULT)
            myAppSettings.flags = Intent.FLAG_ACTIVITY_NEW_TASK
            context.startActivity(myAppSettings)
        } else {
            (context as SettingsActivity).requestPermission()
        }
        onClick()
    }

    MessagePage(painterResource(R.drawable.ph_microphone), stringResource(R.string.setup_mic_title), { SetupStep(2) }) {
        MessageText(stringResource(R.string.grant_microphone_body))
        PrimaryButton(stringResource(R.string.grant_microphone_permission), askMicAccess)
    }
}

@Composable
@Preview
fun SetupBlacklistedKeyboardWarning(
    info: BlacklistedInputMethod = BlacklistedInputMethod(
        "sample",
        "Example Keyboard is not compatible",
        "Let me continue"
    ), onClick: () -> Unit = { }
) {
    MessagePage(painterResource(R.drawable.ph_warning), stringResource(R.string.incompatible_keyboard)) {
        MessageText(info.details)
        SecondaryButton(info.dismiss, onClick)
    }
}

@Composable
@Preview
fun SetupWrongDefaultWarning(
    info: DefaultVoiceInputIntent = DefaultVoiceInputIntent(
        kind = DefaultVoiceInputIntentKind.OTHER,
        name = ComponentName.unflattenFromString("com.google/.tts")
    ),
    onClick: () -> Unit = { }
) {
    val context = LocalContext.current
    MessagePage(painterResource(R.drawable.ph_microphone), stringResource(R.string.change_default_voice_input)) {
        MessageText(stringResource(R.string.wrong_default_body, info.name!!.packageName))
        PrimaryButton(stringResource(R.string.clear_app_s_defaults), { context.openSystemDefaultsSettings(info.name) })
        SecondaryButton(stringResource(R.string.dismiss), onClick)
    }
}
