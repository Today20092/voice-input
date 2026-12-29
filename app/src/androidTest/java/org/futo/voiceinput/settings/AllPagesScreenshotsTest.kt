package org.futo.voiceinput.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.futo.voiceinput.InnerRecognize
import org.futo.voiceinput.MagnitudeState
import org.futo.voiceinput.PartialDecodingResult
import org.futo.voiceinput.RecognizeFailure
import org.futo.voiceinput.RecognizeMicError
import org.futo.voiceinput.RecognizeWindow
import org.futo.voiceinput.downloader.DownloadConfirmation
import org.futo.voiceinput.downloader.DownloadPrompt
import org.futo.voiceinput.downloader.DownloadScreen
import org.futo.voiceinput.migration.MigrateModelCompleted
import org.futo.voiceinput.migration.MigrateModelNoInternet
import org.futo.voiceinput.migration.MigrateModelScreen
import org.futo.voiceinput.downloader.EXAMPLE_MODELS
import org.futo.voiceinput.payments.BillingManager
import org.futo.voiceinput.settings.pages.KeyboardProviderSetup
import org.futo.voiceinput.settings.pages.UnpaidNotice
import org.futo.voiceinput.theme.presets.ClassicMaterialLight
import org.futo.voiceinput.theme.presets.VoiceInputTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Takes a picture of every page from top to bottom, in dark, light and large text, for a quick look at all of them.
 * New settings destinations are included by themselves. Pull them with:
 * adb exec-out run-as org.futo.voiceinput.dev tar c -C files pages > pages.tar
 */
class AllPagesScreenshotsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private lateinit var saved: Preferences

    @Before fun saveSettings() = runBlocking {
        saved = compose.activity.dataStore.data.first()
        compose.activity.dataStore.edit {
            it.remove(SELECTED_MODEL_ID.key)
            it.remove(SPEECH_BACKEND.key)
            it[IS_ALREADY_PAID.key] = false
            it[HAS_SEEN_PAID_NOTICE.key] = false
        }
        Unit
    }

    @After fun restoreSettings() = runBlocking {
        compose.activity.dataStore.updateData { saved }
        Unit
    }

    private fun pages(): Map<String, @Composable () -> Unit> {
        val billing = BillingManager(compose.activity, compose.activity.lifecycleScope)
        val settings = SettingsDestination.entries.associate { destination ->
            "settings-${destination.route}" to
                @Composable { SettingsMain(billing = billing, initialDestination = destination.route) }
        }
        val gigabyte = 1_000_000_000L
        return settings + mapOf<String, @Composable () -> Unit>(
            "setup-keyboard" to { SetupEnableIME() },
            "setup-microphone" to { SetupEnableMic() },
            "setup-incompatible-keyboard" to { SetupBlacklistedKeyboardWarning() },
            "setup-other-app" to { SetupWrongDefaultWarning() },
            "download-prompt" to { DownloadPrompt(confirmation = DownloadConfirmation("Example", 129_000_000L, gigabyte, 5 * gigabyte, true)) },
            "download-no-space" to { DownloadPrompt(confirmation = DownloadConfirmation("Example", gigabyte, 2 * gigabyte, gigabyte, false)) },
            "download-running" to { DownloadScreen(EXAMPLE_MODELS.filterNot { it.error }) },
            "download-failed" to { DownloadScreen(EXAMPLE_MODELS, onRetry = {}) },
            "model-update" to { MigrateModelScreen(EXAMPLE_MODELS, {}, {}) },
            "model-update-done" to { MigrateModelCompleted {} },
            "model-update-offline" to { MigrateModelNoInternet({}, {}) },
            "payment-notice" to { UnpaidNotice() },
            "keyboard-setup" to { ScrollableList { KeyboardProviderSetup(listOf("org.futo.inputmethod.latin"), null) } },
            "window-recording" to {
                RecognizeWindow(onClose = {}) {
                    InnerRecognize(List(200) { -0.1f to 0.15f }, MagnitudeState.TALKING)
                    PartialDecodingResult("This is what the app has heard so far.")
                }
            },
            "window-no-microphone" to { RecognizeWindow(onClose = {}) { RecognizeMicError {} } },
            "window-failed" to { RecognizeWindow(onClose = {}) { RecognizeFailure("Something went wrong.", {}) } }
        )
    }

    @Test fun captureEveryPage() {
        val pages = pages()
        val root = File(compose.activity.filesDir, "pages").apply { deleteRecursively() }
        var page by mutableStateOf(pages.keys.first())
        var fontScale by mutableStateOf(1f)
        val metrics = compose.activity.resources.displayMetrics
        val view = ComposeView(compose.activity)
        compose.runOnUiThread {
            compose.activity.setContentView(FrameLayout(compose.activity).apply { addView(view) })
            view.setContent {
                CompositionLocalProvider(LocalDensity provides Density(metrics.density, fontScale)) {
                    key(page, fontScale) { AppPage { Column { pages.getValue(page)() } } }
                }
            }
        }
        for ((folder, theme, scale) in listOf(
            Triple("dark", VoiceInputTheme, 1f), Triple("light", ClassicMaterialLight, 1f), Triple("large-text", VoiceInputTheme, 2f))) {
            runBlocking { compose.activity.setSetting(THEME_KEY, theme.key) }
            for (name in pages.keys) {
                // Lists show all their rows when the view is taller than they are.
                val message = name.endsWith("-paid") || name.endsWith("-error")
                val tall = !message && (name.startsWith("settings-") || name.startsWith("download-") || name == "keyboard-setup")
                val height = if (tall) metrics.heightPixels * 3 else metrics.heightPixels
                compose.runOnUiThread {
                    fontScale = scale
                    page = name
                    view.layoutParams = view.layoutParams.apply { this.height = height; width = ViewGroup.LayoutParams.MATCH_PARENT }
                }
                compose.waitForIdle()
                Thread.sleep(150) // Saved settings arrive from disk outside the Compose clock.
                compose.waitForIdle()
                val bitmap = Bitmap.createBitmap(view.width, height, Bitmap.Config.ARGB_8888)
                compose.runOnUiThread { view.draw(Canvas(bitmap)) }
                val file = File(root, "$folder/$name.png").apply { parentFile!!.mkdirs() }
                file.outputStream().use { check(cropEmptyEnd(bitmap).compress(Bitmap.CompressFormat.PNG, 100, it)) }
            }
        }
    }

    private fun cropEmptyEnd(bitmap: Bitmap): Bitmap {
        val row = IntArray(bitmap.width)
        var end = bitmap.height
        while (end > 1) {
            bitmap.getPixels(row, 0, bitmap.width, 0, end - 1, bitmap.width, 1)
            if (row.any { it != row[0] }) break
            end--
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, minOf(bitmap.height, end + 40))
    }
}
