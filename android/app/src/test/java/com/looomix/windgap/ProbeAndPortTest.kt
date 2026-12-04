package com.looomix.windgap

import com.looomix.windgap.core.Endpoints
import com.looomix.windgap.core.Paths
import com.looomix.windgap.core.Probe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProbeAndPortTest {

    @Test
    fun rankPutsTheFastestFirstAndKeepsTheDeadOnesLast() {
        val latency = mapOf<String, Long?>(
            "b" to 120L,
            "a" to 38L,
            "c" to null,
            "d" to 74L,
        )
        assertEquals(listOf("a", "d", "b", "c"), Probe.rank(latency, listOf("a", "b", "c", "d")))
    }

    @Test
    fun rankKeepsUnmeasuredHostsInsteadOfDroppingThem() {
        val ranked = Probe.rank(emptyMap(), listOf("x", "y", "z"))
        assertEquals(listOf("x", "y", "z"), ranked)
    }

    @Test
    fun labelReadsLikeTheDesktopColumn() {
        assertEquals("38 ms", Probe.label(38L))
        assertEquals("—", Probe.label(null))
    }

    @Test
    fun hostPortAcceptsEveryShapeTheDialogCanMeet() {
        assertEquals("162.159.192.1" to 2408, Endpoints.parseHostPort("162.159.192.1"))
        assertEquals("162.159.192.1" to 500, Endpoints.parseHostPort(" 162.159.192.1:500 "))
        assertEquals("2606:4700:d0::1" to 2408, Endpoints.parseHostPort("[2606:4700:d0::1]:2408"))
        assertEquals(
            "engage.cloudflareclient.com" to 1701,
            Endpoints.parseHostPort("engage.cloudflareclient.com:1701"),
        )
        assertEquals("2606:4700:d0::1" to 2408, Endpoints.parseHostPort("2606:4700:d0::1"))
    }

    @Test
    fun hostPortRejectsNonsense() {
        assertNull(Endpoints.parseHostPort(""))
        assertNull(Endpoints.parseHostPort("1.2.3.4:0"))
        assertNull(Endpoints.parseHostPort("1.2.3.4:70000"))
        assertNull(Endpoints.parseHostPort("1.2.3.4:abc"))
        assertNull(Endpoints.parseHostPort("[2606::1"))
        assertNull(Endpoints.parseHostPort("has space:2408"))
    }

    @Test
    fun unknownHostFallsBackToAutomaticButStaysUsableByHand() {
        assertEquals("10.9.8.7", Endpoints.mustFind("10.9.8.7")!!.host)
        assertEquals("自动（就近接入）", Endpoints.byHost("10.9.8.7").label)
    }

    @Test
    fun pinnedPortLeadsTheSweepWithoutDuplicatingItself() {
        val ports = listOf(500) + Endpoints.ports.filter { it != 500 }
        val plan = Paths.plan(Endpoints.automatic.host, preferred = null, ports = ports, limit = 8)
        assertEquals(500, plan.first().second)
        assertEquals(plan.size, plan.distinct().size)
    }
}
