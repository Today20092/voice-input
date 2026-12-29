package org.futo.voiceinput.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every page uses the shared cards, buttons and corners from settings/Components.kt, so one change there
 * changes all pages. This test fails when a page draws its own.
 */
class SharedPageStyleTest {
    private val shared = setOf("Components.kt", "Pictures.kt")
    // The recording window and the keyboard panel are the only surfaces that are not an app page.
    private val windows = setOf("RecognizeActivity.kt", "VoiceInputMethodService.kt")
    private val ownStyle = Regex(
        """(?<!\w)((Outlined|Elevated|FilledTonal)?Button\(|ButtonDefaults\.|RoundedCornerShape\(|""" +
            """Color\(0x|Color\.(White|Black|Red|Green|Blue|Yellow|Gray|LightGray|DarkGray)\b)""")
    private val ownSurface = Regex("""(?<!\w)Surface\(""")

    @Test fun pagesUseTheSharedParts() {
        val pages = File("src").walk()
            .onEnter { it.name != "androidTest" && it.name != "test" && it.name != "theme" }
            .filter { it.extension == "kt" && it.name !in shared && "@Composable" in it.readText() }
            .toList()
        assertTrue("Run this from the app module", pages.size > 20)
        val problems = pages.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                val code = line.substringBefore("//")
                "${file.name}:${index + 1}: ${line.trim()}".takeIf {
                    ownStyle.containsMatchIn(code) || file.name !in windows && ownSurface.containsMatchIn(code)
                }
            }
        }
        assertEquals("Use the shared parts in settings/Components.kt, or add one there", "", problems.joinToString("\n"))
    }
}
