package com.canis.hejje.ui

import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeTestRule

/** Waits for the bar with the pages and Start, or the way to the drive being recorded: the app is there. */
internal fun ComposeTestRule.home() {
    mainClock.advanceTimeBy(1_500)
    waitUntil("the pages of the app", 20_000) {
        onAllNodes(hasContentDescription("Start drive")).fetchSemanticsNodes().isNotEmpty() || onAllNodes(hasContentDescription("Live map")).fetchSemanticsNodes().isNotEmpty()
    }
    mainClock.advanceTimeBy(1_500)
}
