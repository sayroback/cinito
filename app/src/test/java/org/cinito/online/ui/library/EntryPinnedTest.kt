package org.cinito.online.ui.library

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import webtor.app.PinScope

class EntryPinnedTest {
    @Test fun titlePinCoversEveryEpisode() {
        val pins = setOf(PinScope("tt1"))
        assertTrue(isEntryPinned(pins, "tt1", 1, 2))
        assertTrue(isEntryPinned(pins, "tt1", null, null))
    }

    @Test fun episodePinDoesNotLeakToOtherEpisodes() {
        val pins = setOf(PinScope("tt1", 1, 3))
        assertTrue(isEntryPinned(pins, "tt1", 1, 3))
        assertFalse(isEntryPinned(pins, "tt1", 1, 4))
        assertFalse(isEntryPinned(pins, "tt1", null, null))
    }

    @Test fun seasonPinCoversItsEpisodesOnly() {
        val pins = setOf(PinScope("tt1", 2, null))
        assertTrue(isEntryPinned(pins, "tt1", 2, 7))
        assertFalse(isEntryPinned(pins, "tt1", 1, 7))
        assertFalse(isEntryPinned(pins, "tt2", 2, 7))
    }
}
