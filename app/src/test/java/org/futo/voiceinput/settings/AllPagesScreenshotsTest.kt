package org.futo.voiceinput.settings

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.lifecycleScope
import org.futo.voiceinput.InnerRecognize
import org.futo.voiceinput.MagnitudeState
import org.futo.voiceinput.PartialDecodingResult
import org.futo.voiceinput.RecognizeFailure
import org.futo.voiceinput.RecognizeMicError
import org.futo.voiceinput.RecognizeWindow
import org.futo.voiceinput.benchmark.comparisonPageExamples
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
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/**
 * Draws every page from top to bottom, in dark, light and large text, for a quick look at all of them without a phone.
 * New settings destinations are included by themselves. It only runs when PAGE_PICTURES is set:
 * PAGE_PICTURES=1 ./gradlew :app:testDevDebugUnitTest --tests '*AllPagesScreenshotsTest' --rerun
 * The pictures go to app/build/pages.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class AllPagesScreenshotsTest {
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java)

    private fun pages(activity: ComponentActivity): Map<String, @Composable () -> Unit> {
        val billing = BillingManager(activity, activity.lifecycleScope)
        val settings = SettingsDestination.entries.associate { destination ->
            "settings-${destination.route}" to
                @Composable { SettingsMain(billing = billing, initialDestination = destination.route) }
        }
        val gigabyte = 1_000_000_000L
        return settings + comparisonPageExamples(activity.application) + mapOf<String, @Composable () -> Unit>(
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

    /** Lets saved settings arrive from disk, then runs the drawing they cause. */
    private fun settle() = repeat(4) {
        Thread.sleep(25)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(150))
    }

    @Test fun captureEveryPage() {
        assumeNotNull(System.getenv("PAGE_PICTURES"))
        val activity = activity.setup().get()
        val pages = pages(activity)
        val root = File("build/pages").apply { deleteRecursively() }
        val metrics = activity.resources.displayMetrics
        val failures = mutableListOf<String>()
        for ((folder, theme, scale) in listOf(
            Triple("dark", VoiceInputTheme, 1f), Triple("light", ClassicMaterialLight, 1f), Triple("large-text", VoiceInputTheme, 2f))) {
            activity.setSettingBlocking(THEME_KEY.key, theme.key)
            for ((name, page) in pages) runCatching {
                // Lists show all their rows when the view is taller than they are.
                val message = name.endsWith("-paid") || name.endsWith("-error")
                val tall = !message && (name.startsWith("settings-") || name.startsWith("download-") || name.startsWith("comparison-3") || name == "keyboard-setup")
                val height = if (tall) metrics.heightPixels * 5 else metrics.heightPixels
                val view = ComposeView(activity)
                view.setContent {
                    CompositionLocalProvider(LocalDensity provides Density(metrics.density, scale)) { AppPage { Column { page() } } }
                }
                activity.setContentView(FrameLayout(activity).apply {
                    addView(view, FrameLayout.LayoutParams(metrics.widthPixels, height))
                })
                settle()
                val bitmap = Bitmap.createBitmap(metrics.widthPixels, height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                val file = File(root, "$folder/$name.png").apply { parentFile!!.mkdirs() }
                file.outputStream().use { check(cropEmptyEnd(bitmap).compress(Bitmap.CompressFormat.PNG, 100, it)) }
            }.onFailure { failures += "$folder/$name: ${it.stackTraceToString().take(900)}" }
        }
        assertEquals("", failures.joinToString("\n"))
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
