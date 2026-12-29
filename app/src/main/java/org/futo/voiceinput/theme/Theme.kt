package org.futo.voiceinput.theme

import android.app.Activity
import android.content.Context
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.runBlocking
import org.futo.voiceinput.settings.THEME_KEY
import org.futo.voiceinput.settings.getSetting
import org.futo.voiceinput.settings.useDataStoreValueNullable
import org.futo.voiceinput.theme.presets.VoiceInputTheme

val DarkColorScheme = darkColorScheme(
    primary = Mint,
    onPrimary = Color(0xFF0B2A25),
    primaryContainer = Color(0xFF1F4A4C),
    onPrimaryContainer = Color(0xFFD9F7F0),
    inversePrimary = Color(0xFF127A66),

    secondary = Color(0xFFA5B4D2),
    onSecondary = Navy,
    secondaryContainer = Color(0xFF223F54),
    onSecondaryContainer = Ice,

    tertiary = Periwinkle,
    onTertiary = Navy,
    tertiaryContainer = Color(0xFF2B3563),
    onTertiaryContainer = Color(0xFFE0E4FF),

    background = Navy,
    onBackground = Ice,
    surface = NavyRaised,
    onSurface = Ice,
    surfaceVariant = Color(0xFF26325A),
    onSurfaceVariant = Color(0xFFA5B4D2),
    surfaceTint = Mint,
    surfaceContainerLowest = Navy,
    surfaceContainerLow = NavyRaised,
    surfaceContainer = NavyRaised,
    surfaceContainerHigh = Color(0xFF1F2A4A),
    surfaceContainerHighest = Color(0xFF26325A),

    outline = Color(0xFF7F90B5),
    outlineVariant = Color(0xFF2A3654),

    error = Color(0xFFFF8C9B),
    onError = Color(0xFF3B0710)
)

fun applyWindowColors(context: Context, backgroundColor: Color) {
    val window = (context as Activity).window
    val color = backgroundColor.copy(alpha = 0.75f).toArgb()

    window.statusBarColor = color
    window.navigationBarColor = color

    window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
}

@Composable
fun StatusBarColorSetter() {
    val backgroundColor = MaterialTheme.colorScheme.background
    val context = LocalContext.current
    LaunchedEffect(backgroundColor) {
        applyWindowColors(context, backgroundColor)
    }
}

@Composable
fun UixThemeWrapper(colorScheme: ColorScheme, content: @Composable () -> Unit) {
    MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content,
    )
}

@Composable
fun UixThemeAuto(useSafeDrawingPadding: Boolean = true, content: @Composable () -> Unit) {
    val context = LocalContext.current

    val initialSetting = remember { runBlocking { context.getSetting(THEME_KEY.key, THEME_KEY.default) } }
    println("initial setting is $initialSetting")

    val initialThemeOption = remember {
        ThemeOptions[initialSetting].ensureAvailable(context)
    }
    val themeIdx = useDataStoreValueNullable(THEME_KEY.key, THEME_KEY.default)

    val theme: ThemeOption = themeIdx?.let { ThemeOptions[it].ensureAvailable(context) }
        ?: initialThemeOption
        ?: VoiceInputTheme

    println("Ok theme is ${theme.key}")
    val colors = remember(theme.key) { theme.obtainColors(context) }

    UixThemeWrapper(colorScheme = colors, {
        Box(if(useSafeDrawingPadding) {
            Modifier.background(colors.background).safeDrawingPadding()
        } else {
            Modifier
        }) {
            content()
        }
    })
}