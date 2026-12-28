package com.canis.hejje.ui.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.canis.hejje.ui.theme.HejjeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class HeatmapTest {
    @get:Rule val rule = createComposeRule()

    /** 28 December 2026 is a Monday: 1 January is in the same week, but has not come yet. */
    @Test fun aMonthIsNamedOnlyOnceItHasBegun() {
        var today by mutableStateOf(LocalDate.of(2026, 12, 28))
        rule.setContent { HejjeTheme { Heatmap(emptyMap(), today, null, {}, { _, _ -> "" }) } }
        rule.onNodeWithText("Dec").assertExists()
        rule.onNodeWithText("Jan").assertDoesNotExist()
        rule.runOnIdle { today = LocalDate.of(2026, 12, 31) }
        rule.onNodeWithText("Jan").assertDoesNotExist()
        rule.runOnIdle { today = LocalDate.of(2027, 1, 1) }
        rule.onNodeWithText("Jan").assertExists()
    }
}
