package net.etekweb.hdhrmeter.player

import net.etekweb.hdhrmeter.data.TIMESHIFT_LIVE_BYTE
import net.etekweb.hdhrmeter.data.RecordingRule
import net.etekweb.hdhrmeter.data.parseRecordingIndex
import net.etekweb.hdhrmeter.data.recordingSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTimelineTest {
    @Test
    fun extendedRecordingShowsAllNinetyMinutesButOnlySeeksThroughRecordedVideo() {
        val now = 1_700_004_500_000L
        val recording = parseRecordingIndex(
            """[{"Title":"Game","ChannelNumber":"4.1","StartTime":1700000000,"EndTime":1700003600,
                "RecordStartTime":1700000000,"RecordEndTime":1700005400}]""",
            now, null,
        ).recordings.single()
        val rules = listOf(RecordingRule("1", "G", "Game", listOf("4.1"), 1700000000L, 0, 1800))
        val span = recordingSpan(recording, now, 4500000L)
        val stop = recordingBarEndMs(recording, rules)
        val bar = playbackBar(span.startMs, now, span.endMs, null, stop, span.seekable)
        assertEquals(1_700_005_400_000L, bar.endMs)
        assertEquals(2f / 3f, bar.fraction(recording.endEpochMs!!), 0.0001f)
        assertEquals(now, bar.wallAt(1f))
        assertEquals(span.startMs + 4_050_000L, bar.wallAt(0.75f))

        val open = recording.copy(recordEndEpochMs = null)
        assertEquals(stop, recordingBarEndMs(open, rules))
        assertEquals(recording.endEpochMs, recordingBarEndMs(open, emptyList()))
    }

    @Test
    fun pictureClockKeepsItsPositionWhenTheMediaTimestampResets() {
        val picture = PictureClock()
        picture.start(nowMs = 10_000L, mediaTimeMs = 1_000L, adoptMedia = true)
        assertEquals(2_000L, picture.advance(11_000L, 2_000L, advancing = true))
        assertEquals(2_000L, picture.advance(12_000L, 0L, advancing = true))
        assertEquals(3_000L, picture.advance(13_000L, 1_000L, advancing = true))
        assertEquals(3_000L, picture.advance(14_000L, 1_000L, advancing = false))
    }

    @Test
    fun availableStartIsTheLaterOfTheShowAndTheBuffer() {
        assertEquals(1_000_000L, availableRecordingStartMs(1_000_000L, 500_000L))
        assertEquals(1_500_000L, availableRecordingStartMs(1_000_000L, 1_500_000L))
        assertEquals(1_500_000L, availableRecordingStartMs(null, 1_500_000L))
    }

    @Test
    fun lateTuneInClampsTheBarSeekToTheBuffer() {
        val bar = playbackBar(
            bufferStartMs = 1_500_000L,
            positionMs = 1_800_000L,
            liveMs = 1_800_000L,
            programStartMs = 1_000_000L,
            programStopMs = 2_000_000L,
            seekable = true,
        )
        assertEquals(1_000_000L, bar.startMs)
        assertEquals(2_000_000L, bar.endMs)
        assertEquals(1_500_000L, bar.seekStartMs)
        assertEquals(1_800_000L, bar.seekEndMs)
        assertEquals(1_500_000L, bar.wallAt(0f))
    }

    @Test
    fun measuredRateBackdatesTheBufferAndPlacesTheShowStart() {
        val map = TimeshiftMap()
        map.noteEdges(oldestByte = 0L, liveByte = 1_000_000L, nowMs = 20_000L)
        map.noteOpened(
            actualByte = 1_000_000L,
            joinLive = true,
            requestedWallMs = 20_000L,
            openedAtMs = 20_000L,
            generation = 1,
        )
        assertNull(map.shiftTarget(19_500L, joinLive = false, liveMs = 20_000L))
        assertNull(map.availableStartTarget(programStartMs = 10_000L, liveMs = 20_000L))
        map.noteBytes(bytesSent = 2_000_000L, mediaTimeMs = 2_000L, nowMs = 22_000L)
        assertNull(map.shiftTarget(17_500L, joinLive = false, liveMs = 22_000L))
        map.noteBytes(bytesSent = 4_000_000L, mediaTimeMs = 4_000L, nowMs = 24_000L)
        assertEquals(19_000L, map.bufferStartMs)
        assertEquals("bytes=0-", map.availableStartTarget(10_000L, 20_000L)?.range)
        assertEquals("bytes=800000-", map.availableStartTarget(19_800L, 20_000L)?.range)
        assertEquals("bytes=0-", map.availableStartTarget(programStartMs = null, liveMs = 20_000L)?.range)
    }

    @Test
    fun scrubUsesTheSteadyRateAndIgnoresALaterBurst() {
        val map = TimeshiftMap()
        map.noteEdges(oldestByte = 0L, liveByte = 1_000_000L, nowMs = 20_000L)
        map.noteOpened(
            actualByte = 1_000_000L,
            joinLive = true,
            requestedWallMs = 20_000L,
            openedAtMs = 20_000L,
            generation = 1,
        )
        map.noteBytes(bytesSent = 100_000L, mediaTimeMs = 200L, nowMs = 20_200L)
        map.noteBytes(bytesSent = 2_000_000L, mediaTimeMs = 2_000L, nowMs = 22_000L)
        map.noteBytes(bytesSent = 2_400_000L, mediaTimeMs = 4_000L, nowMs = 24_000L)
        assertEquals(15_000L, map.bufferStartMs)
        val middle = map.shiftTarget(17_500L, joinLive = false, liveMs = 20_000L)
        assertEquals("bytes=500000-", middle?.range)
        map.noteBytes(bytesSent = 80_000_000L, mediaTimeMs = 4_000L, nowMs = 40_000L)
        assertEquals(middle, map.shiftTarget(17_500L, joinLive = false, liveMs = 20_000L))
    }

    @Test
    fun bufferStartAndLiveWorkBeforeTheRateWhenThereIsNoEarlierShow() {
        val map = TimeshiftMap()
        map.noteEdges(oldestByte = 0L, liveByte = 0L, nowMs = 20_000L)
        assertEquals("bytes=0-", map.shiftTarget(20_000L, joinLive = false, liveMs = 20_000L)?.range)
        assertEquals(
            "bytes=$TIMESHIFT_LIVE_BYTE-",
            map.shiftTarget(20_000L, joinLive = true, liveMs = 20_000L)?.range,
        )
        val history = TimeshiftMap()
        history.noteEdges(oldestByte = 0L, liveByte = 1_000_000L, nowMs = 20_000L)
        assertEquals("bytes=0-", history.availableStartTarget(programStartMs = null, liveMs = 20_000L)?.range)
        assertNull(history.shiftTarget(20_000L, joinLive = false, liveMs = 20_000L))
        assertEquals(
            "bytes=$TIMESHIFT_LIVE_BYTE-",
            history.shiftTarget(20_000L, joinLive = true, liveMs = 20_000L)?.range,
        )
    }

    @Test
    fun aHotRateSeeksBackFromTheRealLiveEdge() {
        val map = TimeshiftMap()
        map.noteEdges(oldestByte = 0L, liveByte = 1_000_000L, nowMs = 20_000L)
        map.noteOpened(
            actualByte = 1_000_000L,
            joinLive = true,
            requestedWallMs = 20_000L,
            openedAtMs = 20_000L,
            generation = 1,
        )
        map.noteBytes(bytesSent = 2_000_000L, mediaTimeMs = 2_000L, nowMs = 22_000L)
        map.noteBytes(bytesSent = 4_000_000L, mediaTimeMs = 4_000L, nowMs = 24_000L)
        val now = 80_000L
        val observedLive = 31_000_000L
        val fallenOff = map.shiftTarget(now - 10_000L, joinLive = false, liveMs = now)
        val fallenByte = fallenOff?.range?.removePrefix("bytes=")?.removeSuffix("-")?.toLong()
        assertTrue(fallenByte != null && fallenByte > observedLive)
        val held = map.shiftTarget(now - 10_000L, joinLive = false, liveMs = now, observedLiveByte = observedLive)
        assertEquals("bytes=${observedLive - 10_000L * 1000L}-", held?.range)
    }

    @Test
    fun holdKeepsTheOldPositionUntilTheNewStreamRestarts() {
        val map = TimeshiftMap()
        map.noteEdges(oldestByte = 0L, liveByte = 1_000_000L, nowMs = 20_000L)
        map.armHold(wallMs = 20_000L, generation = 1)
        assertEquals(20_000L, map.positionMs(mediaTimeMs = 50_000L, nowMs = 21_000L))
        map.noteOpened(
            actualByte = 1_000_000L,
            joinLive = true,
            requestedWallMs = 20_000L,
            openedAtMs = 20_500L,
            generation = 1,
        )
        assertEquals(20_000L, map.positionMs(mediaTimeMs = 50_000L, nowMs = 21_000L))
        assertEquals(20_900L, map.positionMs(mediaTimeMs = 400L, nowMs = 21_000L))
        assertEquals(21_200L, map.positionMs(mediaTimeMs = 700L, nowMs = 21_300L))
    }

    @Test
    fun aPausedLiveSkipStartsAtThePictureEvenIfTheRelayReadsAhead() {
        val map = ratedLiveMap()
        val pausedAt = map.positionMs(mediaTimeMs = 8_000L, nowMs = 108_000L)
        assertEquals(108_000L, pausedAt)
        repeat(20) { index ->
            val now = 110_000L + index * 1_000L
            map.noteBytes(8_000_000L + index * 1_500_000L, 8_000L, now, advancing = false)
            assertEquals(pausedAt, map.positionMs(8_000L, now, advancing = false))
        }
        assertTrue(!map.readingLiveEdge)
        val target = map.shiftTarget(pausedAt + 10_000L, joinLive = false, liveMs = 135_000L)
        assertEquals(58_000_000L, target?.byte)
    }

    @Test
    fun smallSeeksStayNearTheSamePictureWhileOpeningAndAfterAlignment() {
        val map = ratedLiveMap()
        val live = 180_000L
        val targetWall = 130_000L
        // The target came from a live cap that differed from the startup byte estimate.
        map.armHold(targetWall, generation = 2, requestedByte = 55_000_000L)
        assertEquals(targetWall, map.positionMs(8_000L, live))
        assertEquals(56_000_000L, map.shiftTarget(targetWall + 1_000L, false, live)?.byte)
        map.noteOpened(55_250_000L, false, targetWall, live, generation = 2)
        val landed = map.positionMs(0L, live)
        assertEquals(targetWall + 250L, landed)
        map.noteBytes(35_000_000L, 8_000L, live + 8_000L)
        val watching = map.positionMs(8_000L, live + 8_000L)
        assertEquals(landed + 8_000L, watching)
        assertEquals(62_250_000L, map.shiftTarget(watching - 1_000L, false, live + 8_000L)?.byte)
        assertEquals(64_250_000L, map.shiftTarget(watching + 1_000L, false, live + 8_000L)?.byte)
    }

    private fun ratedLiveMap(): TimeshiftMap {
        val map = TimeshiftMap()
        map.noteEdges(oldestByte = 0L, liveByte = 40_000_000L, nowMs = 100_000L)
        map.noteOpened(40_000_000L, true, 100_000L, 100_000L, generation = 1)
        map.positionMs(mediaTimeMs = 0L, nowMs = 100_000L)
        map.noteBytes(2_000_000L, 2_000L, 102_000L)
        map.noteBytes(4_000_000L, 4_000L, 104_000L)
        return map
    }

    @Test
    fun aStuckMediaClockReleasesTheSeekHoldAndThenFollowsThePicture() {
        val map = TimeshiftMap()
        map.noteEdges(oldestByte = 0L, liveByte = 1_000_000L, nowMs = 20_000L)
        map.armHold(wallMs = 50_000L, generation = 2)
        map.noteOpened(
            actualByte = 2_000_000L,
            joinLive = false,
            requestedWallMs = 50_000L,
            openedAtMs = 50_000L,
            generation = 2,
        )
        assertEquals(50_000L, map.positionMs(mediaTimeMs = 80_000L, nowMs = 50_500L))
        assertEquals(50_000L, map.positionMs(mediaTimeMs = 80_000L, nowMs = 52_500L))
        assertEquals(53_000L, map.positionMs(mediaTimeMs = 80_000L, nowMs = 55_500L, advancing = true))
        assertEquals(53_000L, map.positionMs(mediaTimeMs = 80_000L, nowMs = 58_500L, advancing = false))
    }

    @Test
    fun aMediaClockStuckAtZeroStillFollowsThePicture() {
        val map = TimeshiftMap()
        map.noteEdges(oldestByte = 0L, liveByte = 1_000_000L, nowMs = 10_000L)
        map.noteOpened(
            actualByte = 1_000_000L,
            joinLive = true,
            requestedWallMs = 10_000L,
            openedAtMs = 10_000L,
            generation = 1,
        )
        assertEquals(10_000L, map.positionMs(mediaTimeMs = 0L, nowMs = 10_000L, advancing = true))
        assertEquals(18_000L, map.positionMs(mediaTimeMs = 0L, nowMs = 18_000L, advancing = true))
    }

    @Test
    fun mediaTimeThatStallsInTheMeasurementGapStillLocksARate() {
        val map = TimeshiftMap()
        map.noteEdges(oldestByte = 0L, liveByte = 1_000_000L, nowMs = 10_000L)
        map.noteOpened(
            actualByte = 1_000_000L,
            joinLive = true,
            requestedWallMs = 10_000L,
            openedAtMs = 10_000L,
            generation = 1,
        )
        map.noteBytes(bytesSent = 50_000L, mediaTimeMs = 0L, nowMs = 10_000L)
        map.noteBytes(bytesSent = 60_000L, mediaTimeMs = 0L, nowMs = 12_500L)
        map.noteBytes(bytesSent = 1_060_000L, mediaTimeMs = 1_500L, nowMs = 16_000L)
        assertTrue(map.bytesPerMs >= MIN_PLAYABLE_RATE)
        assertTrue(map.shiftTarget(12_000L, joinLive = false, liveMs = 20_000L) != null)
    }

    @Test
    fun watchingThenSkippingForwardDoesNotReturnToTheOpenByte() {
        val map = TimeshiftMap()
        val openedAt = 20_000L
        map.noteEdges(oldestByte = 0L, liveByte = 1_000_000L, nowMs = openedAt)
        map.noteOpened(
            actualByte = 1_000_000L,
            joinLive = true,
            requestedWallMs = openedAt,
            openedAtMs = openedAt,
            generation = 1,
        )
        // Startup sample is far below the real 1,000 bytes/ms.
        map.noteBytes(bytesSent = 50_000L, mediaTimeMs = 100L, nowMs = openedAt + 100L)
        map.noteBytes(bytesSent = 200_000L, mediaTimeMs = 2_000L, nowMs = openedAt + 2_000L)
        map.noteBytes(bytesSent = 400_000L, mediaTimeMs = 4_000L, nowMs = openedAt + 4_000L)
        assertEquals(100.0, map.bytesPerMs, 1.0)

        var now = openedAt + 4_000L
        var bytes = 400_000L
        var media = 0L
        map.positionMs(mediaTimeMs = media, nowMs = now, advancing = true)
        repeat(20) {
            now += 1_000L
            media += 1_000L
            bytes += 1_000_000L
            map.positionMs(mediaTimeMs = media, nowMs = now, advancing = true)
            map.noteBytes(bytesSent = bytes, mediaTimeMs = media, nowMs = now, advancing = true)
        }
        val position = map.positionMs(mediaTimeMs = media, nowMs = now, advancing = true)
        assertEquals(openedAt + 20_000L, position)
        assertTrue(map.bytesPerMs > 500.0)

        val here = rangeByte(map.shiftTarget(position, joinLive = false, liveMs = position + 120_000L))
        val ahead = rangeByte(map.shiftTarget(position + 10_000L, joinLive = false, liveMs = position + 120_000L))
        assertTrue(here > 1_000_000L + 10_000_000L)
        assertTrue(ahead > here)
        assertTrue(ahead - here > 5_000_000L)
    }

    private fun rangeByte(target: ShiftTarget?): Long {
        return target?.range?.removePrefix("bytes=")?.removeSuffix("-")?.toLong()
            ?: error("missing seek")
    }

    private companion object {
        const val MIN_PLAYABLE_RATE = 10.0
    }
}
