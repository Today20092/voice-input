package org.futo.voiceinput.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test

class ScrollableListTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun keepsItsPlaceWhenContentLoadsAfterReturning() {
        var open by mutableStateOf(true)
        compose.setContent {
            val holder = rememberSaveableStateHolder()
            if (open) holder.SaveableStateProvider("page") {
                ScrollableList {
                    var loaded by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) { withFrameNanos { }; loaded = true }
                    if (loaded) Spacer(Modifier.height(3000.dp))
                    Text("Last row")
                }
            }
        }
        compose.onNodeWithText("Last row").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { open = false }
        compose.runOnIdle { open = true }
        compose.onNodeWithText("Last row").assertIsDisplayed()
    }
}
