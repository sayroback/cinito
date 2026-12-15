package org.cinito.online.ui.player.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastRemoteDraftsTest {

    @Test
    fun remoteUpdatesVolumeWhenNotDragging() {
        val next = CastVolumeDraft(value = 0.2f).remote(0.7f)
        assertEquals(0.7f, next.value, 0.0001f)
        assertFalse(next.dragging)
    }

    @Test
    fun remoteDoesNotChangeVolumeWhileDragging() {
        val next = CastVolumeDraft(value = 0.2f).drag(0.4f).remote(0.9f)
        assertEquals(0.4f, next.value, 0.0001f)
        assertTrue(next.dragging)
    }

    @Test
    fun dragSetsDraggingFlagAndValue() {
        val draft = CastVolumeDraft(value = 0.2f).drag(0.5f)
        assertTrue(draft.dragging)
        assertEquals(0.5f, draft.value, 0.0001f)
    }

    @Test
    fun dragClampsVolumeAboveOne() {
        val draft = CastVolumeDraft(value = 0.2f).drag(1.4f)
        assertEquals(1f, draft.value, 0.0001f)
        assertTrue(draft.dragging)
    }

    @Test
    fun dragClampsVolumeBelowZero() {
        val draft = CastVolumeDraft(value = 0.2f).drag(-0.2f)
        assertEquals(0f, draft.value, 0.0001f)
        assertTrue(draft.dragging)
    }

    @Test
    fun finishEndsDraggingAndKeepsDraggedValue() {
        val finished = CastVolumeDraft(value = 0.2f).drag(0.6f).finish()
        assertFalse(finished.dragging)
        assertEquals(0.6f, finished.value, 0.0001f)
    }

    @Test
    fun remoteAppliesAgainAfterFinish() {
        val next = CastVolumeDraft(value = 0.2f).drag(0.6f).finish().remote(0.3f)
        assertEquals(0.3f, next.value, 0.0001f)
        assertFalse(next.dragging)
    }

    @Test
    fun stepClampsAtUpperBound() {
        val next = CastVolumeDraft(value = 0.98f).step(CastVolumeDraft.STEP)
        assertEquals(1f, next.value, 0.0001f)
    }

    @Test
    fun stepClampsAtLowerBound() {
        val next = CastVolumeDraft(value = 0.02f).step(-CastVolumeDraft.STEP)
        assertEquals(0f, next.value, 0.0001f)
    }

    @Test
    fun stepEndsDragging() {
        val next = CastVolumeDraft(value = 0.5f, dragging = true).step(CastVolumeDraft.STEP)
        assertFalse(next.dragging)
        assertEquals(0.55f, next.value, 0.0001f)
    }

    @Test
    fun shownMsReturnsDraggedPositionWhileScrubbing() {
        val draft = CastScrubDraft().drag(30_000L)
        assertEquals(30_000L, draft.shownMs(remoteMs = 10_000L, durationMs = 100_000L))
    }

    @Test
    fun shownMsReturnsRemotePositionWhenNotScrubbing() {
        assertEquals(10_000L, CastScrubDraft().shownMs(remoteMs = 10_000L, durationMs = 100_000L))
    }

    @Test
    fun shownMsReturnsRemotePositionWhenDurationIsZero() {
        val draft = CastScrubDraft().drag(30_000L)
        assertEquals(10_000L, draft.shownMs(remoteMs = 10_000L, durationMs = 0L))
    }

    @Test
    fun finishReturnsDraggedPositionWhenScrubbed() {
        val ms = CastScrubDraft().drag(30_000L).finish(durationMs = 100_000L)
        assertEquals(30_000L, ms)
    }

    @Test
    fun finishReturnsNullWithoutDrag() {
        assertNull(CastScrubDraft().finish(durationMs = 100_000L))
    }

    @Test
    fun finishReturnsNullWhenDurationIsZero() {
        assertNull(CastScrubDraft().drag(30_000L).finish(durationMs = 0L))
    }

    @Test
    fun dragClampsNegativePositionToZero() {
        val draft = CastScrubDraft().drag(-5L)
        assertEquals(0L, draft.positionMs)
        assertTrue(draft.scrubbing)
    }

    @Test
    fun fractionIsZeroForZeroDuration() {
        assertEquals(0f, CastScrubDraft.fraction(0L, 0L), 0.0001f)
    }

    @Test
    fun fractionIsProportionalToDuration() {
        assertEquals(0.5f, CastScrubDraft.fraction(50L, 100L), 0.0001f)
    }

    @Test
    fun fractionClampsToOneWhenPastDuration() {
        assertEquals(1f, CastScrubDraft.fraction(200L, 100L), 0.0001f)
    }

    @Test
    fun msFromFractionScalesToDuration() {
        assertEquals(50L, CastScrubDraft.msFromFraction(0.5f, 100L))
    }
}
