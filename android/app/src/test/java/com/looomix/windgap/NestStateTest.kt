package com.looomix.windgap

import com.looomix.windgap.core.NestSnapshot
import com.looomix.windgap.core.NestState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The nest bridge runs in the `:core` process while the UI reads its verdict
 * from the other process. This is the file the two agree on; a field lost in
 * the round trip would surface on a device as "MASQUE in MASQUE never reports
 * up" even though both layers finished.
 */
class NestStateTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun stateRoundTrips() {
        val dir = tmp.newFolder()
        NestState.write(dir, NestSnapshot(up = true, error = null, since = 123L))

        val back = NestState.read(dir)
        assertTrue(back.up)
        assertNull(back.error)
        assertEquals(123L, back.since)
    }

    @Test
    fun errorRoundTrips() {
        val dir = tmp.newFolder()
        NestState.write(dir, NestSnapshot(up = false, error = "两层已建立但隧道不通", since = 456L))

        val back = NestState.read(dir)
        assertFalse(back.up)
        assertEquals("两层已建立但隧道不通", back.error)
    }

    @Test
    fun aMissingFileIsIdleNotUp() {
        val back = NestState.read(tmp.newFolder())
        assertFalse(back.up)
        assertNull(back.error)
    }

    @Test
    fun clearResetsUpAndError() {
        val dir = tmp.newFolder()
        NestState.write(dir, NestSnapshot(up = true, error = "stale", since = 1L))
        NestState.clear(dir)

        val back = NestState.read(dir)
        assertFalse(back.up)
        assertNull(back.error)
    }

    @Test
    fun exitAddressRoundTrips() {
        val dir = tmp.newFolder()
        NestState.write(
            dir,
            NestSnapshot(up = true, exitIp = "203.0.113.7", exitCountry = "US", since = 7L),
        )

        val back = NestState.read(dir)
        assertEquals("203.0.113.7", back.exitIp)
        assertEquals("US", back.exitCountry)
    }
}
