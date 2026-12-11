package net.etekweb.hdhrmeter.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TransferEtaTest {
    @Test
    fun estimatesFromRecentByteCountsAndElapsedTime() {
        val eta = TransferEta()

        assertNull(eta.remainingSeconds(downloading(100), 1_000L))
        assertEquals(6L, eta.remainingSeconds(downloading(400), 4_000L))
        assertEquals(8L, eta.remainingSeconds(downloading(500), 7_000L))
        assertNull(eta.remainingSeconds(downloading(500), 18_000L))
        assertEquals(3L, eta.remainingSeconds(downloading(700), 20_000L))
    }

    @Test
    fun waitsForTotalSizeAndStopsAtTheEndOfTheDownload() {
        val eta = TransferEta()

        assertNull(eta.remainingSeconds(downloading(100, total = null), 1_000L))
        assertNull(eta.remainingSeconds(downloading(400, total = null), 4_000L))
        assertEquals(5L, eta.remainingSeconds(downloading(600), 7_000L))
        assertNull(eta.remainingSeconds(downloading(1_000), 10_000L))
        assertNull(eta.remainingSeconds(downloading(1_000).copy(status = TransferStatus.Completed), 11_000L))
    }

    @Test
    fun discardsStaleSamplesAfterAResetOrRestartedTransfer() {
        val eta = TransferEta()

        eta.remainingSeconds(downloading(100), 1_000L)
        assertEquals(6L, eta.remainingSeconds(downloading(400), 4_000L))
        assertNull(eta.remainingSeconds(downloading(50), 5_000L))
        assertEquals(8L, eta.remainingSeconds(downloading(250), 7_000L))

        eta.reset()
        assertNull(eta.remainingSeconds(downloading(400), 8_000L))
        assertEquals(4L, eta.remainingSeconds(downloading(600), 10_000L))
    }

    private fun downloading(bytes: Long, total: Long? = 1_000L): RecordingTransfer =
        RecordingTransfer(TransferStatus.Downloading, bytes, total, error = null)
}
