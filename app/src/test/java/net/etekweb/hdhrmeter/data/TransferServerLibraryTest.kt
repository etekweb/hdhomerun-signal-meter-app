package net.etekweb.hdhrmeter.data

import org.junit.Assert.assertEquals
import org.junit.Test

class TransferServerLibraryTest {
    @Test
    fun legacyAddressBecomesTheFirstSavedAndActiveServer() {
        val expected = TransferServerLibrary(listOf("http://dvr-copy.local:8787"), "http://dvr-copy.local:8787")

        assertEquals(expected, resolveTransferServers(null, "dvr-copy.local:8787/"))
        assertEquals(TransferServerLibrary(emptyList(), ""), resolveTransferServers(null, ""))
    }

    @Test
    fun savedServersPreserveSelectionOrderAndAllowNoSelection() {
        val saved = "dvr-copy.local:8787\nhttps://copy.example/dvr\nhttp://dvr-copy.local:8787/\ninvalid address"
        val addresses = listOf("http://dvr-copy.local:8787", "https://copy.example/dvr")

        assertEquals(
            TransferServerLibrary(addresses, "https://copy.example/dvr"),
            resolveTransferServers(saved, "https://copy.example/dvr/"),
        )
        assertEquals(TransferServerLibrary(addresses, ""), resolveTransferServers(saved, ""))
        assertEquals(TransferServerLibrary(addresses, ""), resolveTransferServers(saved, "http://removed.local"))
        assertEquals(TransferServerLibrary(emptyList(), ""), resolveTransferServers("", "http://removed.local"))
    }
}
