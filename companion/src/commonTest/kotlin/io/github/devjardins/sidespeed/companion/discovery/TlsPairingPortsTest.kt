package io.github.devjardins.sidespeed.companion.discovery

import com.flyfishxu.kadb.mdns.KadbMdns
import com.flyfishxu.kadb.mdns.MdnsDiscoveryState
import com.flyfishxu.kadb.mdns.MdnsEndpoint
import com.flyfishxu.kadb.mdns.MdnsServiceType
import com.flyfishxu.kadb.mdns.MdnsStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TlsPairingPortsTest {
    @Test
    fun pairPortForMatchingHost() = runTest {
        assertEquals(37123, finder("192.168.4.24", 37123).find("192.168.4.24"))
    }

    @Test
    fun pairPortIgnoresOtherHosts() = runTest {
        assertNull(finder("192.168.4.25", 37123).find("192.168.4.24"))
    }

    @Test
    fun pairPortRejectsOutOfRangePort() = runTest {
        assertNull(finder("192.168.4.24", 0).find("192.168.4.24"))
    }

    private fun TestScope.finder(host: String, port: Int): PairPortFinder {
        val endpoint = MdnsEndpoint("adb-tv", host, port, MdnsServiceType.TLS_PAIRING)
        val mdns = object : KadbMdns {
            override val state = MutableStateFlow(
                MdnsDiscoveryState(MdnsStatus.STARTED, false, emptyList(), listOf(endpoint)),
            )
            override fun start() {}
            override fun stop() {}
        }
        return KadbMdnsPairPorts(SharedMdnsBrowser(open = { mdns }, stopScope = backgroundScope))
    }
}
