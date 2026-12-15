package org.cinito.online.ui.player.timeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineScrubMathTest {

    private val trackWidthPx = 1080f
    private val durationMs = 7_200_000L

    @Test
    fun factorForIsFullSpeedBelowFineThreshold() {
        assertEquals(1.0, TimelineScrubMath.factorFor(0f, 40f, 80f), 0.0)
        assertEquals(1.0, TimelineScrubMath.factorFor(39.99f, 40f, 80f), 0.0)
    }

    @Test
    fun factorForUsesFineFactorExactlyAtFineThreshold() {
        assertEquals(0.25, TimelineScrubMath.factorFor(40f, 40f, 80f), 0.0)
    }

    @Test
    fun factorForUsesFineFactorBetweenThresholds() {
        assertEquals(0.25, TimelineScrubMath.factorFor(60f, 40f, 80f), 0.0)
    }

    @Test
    fun factorForUsesPreciseFactorExactlyAtPreciseThreshold() {
        assertEquals(1.0 / 16.0, TimelineScrubMath.factorFor(80f, 40f, 80f), 0.0)
    }

    @Test
    fun factorForUsesPreciseFactorBeyondPreciseThreshold() {
        assertEquals(1.0 / 16.0, TimelineScrubMath.factorFor(200f, 40f, 80f), 0.0)
    }

    @Test
    fun msFromXIsZeroAtTrackStart() {
        assertEquals(0.0, TimelineScrubMath.msFromX(0f, trackWidthPx, durationMs), 0.0)
    }

    @Test
    fun msFromXIsDurationAtTrackEnd() {
        assertEquals(7_200_000.0, TimelineScrubMath.msFromX(1080f, trackWidthPx, durationMs), 0.0)
    }

    @Test
    fun msFromXScalesLinearlyAtTrackMiddle() {
        assertEquals(3_600_000.0, TimelineScrubMath.msFromX(540f, trackWidthPx, durationMs), 0.0)
    }

    @Test
    fun msFromXClampsPositionsOutsideTrack() {
        assertEquals(0.0, TimelineScrubMath.msFromX(-200f, trackWidthPx, durationMs), 0.0)
        assertEquals(7_200_000.0, TimelineScrubMath.msFromX(1500f, trackWidthPx, durationMs), 0.0)
    }

    @Test
    fun msFromXIsZeroWhenDurationIsNotPositive() {
        assertEquals(0.0, TimelineScrubMath.msFromX(540f, trackWidthPx, 0L), 0.0)
        assertEquals(0.0, TimelineScrubMath.msFromX(540f, trackWidthPx, -1L), 0.0)
    }

    @Test
    fun msFromXIsZeroWhenTrackWidthIsNotPositive() {
        assertEquals(0.0, TimelineScrubMath.msFromX(540f, 0f, durationMs), 0.0)
        assertEquals(0.0, TimelineScrubMath.msFromX(540f, -1f, durationMs), 0.0)
    }

    @Test
    fun advanceFullWidthAtFullSpeedReachesDuration() {
        val target = TimelineScrubMath.advance(0.0, 1080f, trackWidthPx, durationMs, 1.0)
        assertEquals(7_200_000.0, target, 0.0)
    }

    @Test
    fun advanceFullWidthAtPreciseFactorCoversOneSixteenthOfDuration() {
        val target = TimelineScrubMath.advance(0.0, 1080f, trackWidthPx, durationMs, 1.0 / 16.0)
        assertEquals(450_000.0, target, 1e-6)
    }

    @Test
    fun advanceClampsToZeroWhenDraggedFarBackwards() {
        val target = TimelineScrubMath.advance(1_000.0, -5_000f, trackWidthPx, durationMs, 1.0)
        assertEquals(0.0, target, 0.0)
    }

    @Test
    fun advanceClampsToDurationWhenDraggedPastEnd() {
        val target = TimelineScrubMath.advance(7_000_000.0, 5_000f, trackWidthPx, durationMs, 1.0)
        assertEquals(7_200_000.0, target, 0.0)
    }

    @Test
    fun advanceOnePixelAtPreciseFactorMovesAboutFourHundredMilliseconds() {
        val target = TimelineScrubMath.advance(0.0, 1f, trackWidthPx, durationMs, 1.0 / 16.0)
        assertEquals(416.67, target, 1.0)
    }

    @Test
    fun advanceIsRelativeWhenFactorChangesMidGesture() {
        val afterFirstDrag = TimelineScrubMath.advance(0.0, 100f, trackWidthPx, durationMs, 1.0)
        val afterSecondDrag = TimelineScrubMath.advance(afterFirstDrag, 100f, trackWidthPx, durationMs, 1.0)
        val afterFineDrag = TimelineScrubMath.advance(afterSecondDrag, 100f, trackWidthPx, durationMs, 0.25)
        assertEquals(1_500_000.0, afterFineDrag, 1e-6)
    }

    @Test
    fun crossedMinuteIsTrueWhenStepEntersNextMinute() {
        assertTrue(TimelineScrubMath.crossedMinute(59_999.0, 60_000.0))
    }

    @Test
    fun crossedMinuteIsFalseWithinSameMinute() {
        assertFalse(TimelineScrubMath.crossedMinute(60_000.0, 60_500.0))
    }

    @Test
    fun crossedMinuteIsFalseWhenStayingAtZero() {
        assertFalse(TimelineScrubMath.crossedMinute(0.0, 0.0))
    }

    @Test
    fun crossedMinuteIsTrueWhenMovingBackAcrossBoundary() {
        assertTrue(TimelineScrubMath.crossedMinute(61_000.0, 59_000.0))
    }

    @Test
    fun crossedMinuteIsFalseWhenMovingBackWithinSameMinute() {
        // 119 000 ms y 61 000 ms están ambos en el minuto 1: no hay frontera entre ellos.
        assertFalse(TimelineScrubMath.crossedMinute(119_000.0, 61_000.0))
    }

    @Test
    fun seekStepIsTenSecondsForHoldUnderOneSecond() {
        assertEquals(10_000L, TimelineScrubMath.seekStepMs(0L))
        assertEquals(10_000L, TimelineScrubMath.seekStepMs(999L))
    }

    @Test
    fun seekStepIsThirtySecondsFromOneSecondHold() {
        assertEquals(30_000L, TimelineScrubMath.seekStepMs(1_000L))
        assertEquals(30_000L, TimelineScrubMath.seekStepMs(2_499L))
    }

    @Test
    fun seekStepIsSixtySecondsFromTwoPointFiveSecondHold() {
        assertEquals(60_000L, TimelineScrubMath.seekStepMs(2_500L))
        assertEquals(60_000L, TimelineScrubMath.seekStepMs(3_999L))
    }

    @Test
    fun seekStepIsTwoMinutesFromFourSecondHold() {
        assertEquals(120_000L, TimelineScrubMath.seekStepMs(4_000L))
    }

    @Test
    fun parseTimecodeReadsBareNumberAsMinutes() {
        assertEquals(5_100_000L, TimelineScrubMath.parseTimecode("85"))
    }

    @Test
    fun parseTimecodeReadsMinutesAndSeconds() {
        assertEquals(85_000L, TimelineScrubMath.parseTimecode("1:25"))
    }

    @Test
    fun parseTimecodeReadsHoursMinutesAndSeconds() {
        assertEquals(5_100_000L, TimelineScrubMath.parseTimecode("1:25:00"))
    }

    @Test
    fun parseTimecodeAcceptsZero() {
        assertEquals(0L, TimelineScrubMath.parseTimecode("0:00"))
    }

    @Test
    fun parseTimecodeTrimsSurroundingWhitespace() {
        assertEquals(720_000L, TimelineScrubMath.parseTimecode(" 12 "))
    }

    @Test
    fun parseTimecodeReadsLargeHoursMinutesAndSeconds() {
        assertEquals(7_200_000L, TimelineScrubMath.parseTimecode("2:00:00"))
    }

    @Test
    fun parseTimecodeRejectsSecondsFieldOfSixtyOrMore() {
        assertNull(TimelineScrubMath.parseTimecode("1:60"))
        assertNull(TimelineScrubMath.parseTimecode("1:02:60"))
    }

    @Test
    fun parseTimecodeRejectsMinutesFieldOfSixtyOrMoreWithHours() {
        assertNull(TimelineScrubMath.parseTimecode("1:99:00"))
    }

    @Test
    fun parseTimecodeRejectsMoreThanThreeFields() {
        assertNull(TimelineScrubMath.parseTimecode("1:2:3:4"))
    }

    @Test
    fun parseTimecodeRejectsBlankInput() {
        assertNull(TimelineScrubMath.parseTimecode(""))
        assertNull(TimelineScrubMath.parseTimecode("   "))
    }

    @Test
    fun parseTimecodeRejectsNonNumericInput() {
        assertNull(TimelineScrubMath.parseTimecode("abc"))
        assertNull(TimelineScrubMath.parseTimecode("12a"))
        assertNull(TimelineScrubMath.parseTimecode("-5"))
    }

    @Test
    fun parseTimecodeRejectsEmptyFields() {
        assertNull(TimelineScrubMath.parseTimecode("1:"))
        assertNull(TimelineScrubMath.parseTimecode(":30"))
    }

    @Test
    fun parseTimecodeRejectsValueAboveMaximumField() {
        assertNull(TimelineScrubMath.parseTimecode("99999999"))
    }
}
