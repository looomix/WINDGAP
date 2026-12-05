package com.looomix.windgap

import com.looomix.windgap.core.compareVersions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The update card must not offer a downgrade, nor hide a real update. */
class VersionCompareTest {

    @Test
    fun numericSegmentsBeatStringOrder() {
        assertTrue(compareVersions("v1.4.10", "1.4.9") > 0)
        assertTrue(compareVersions("v1.10.0", "1.9.9") > 0)
        assertEquals(0, compareVersions("v1.4.1", "1.4.1"))
        assertEquals(0, compareVersions("v1.4", "1.4.0"))
    }

    @Test
    fun aLocalBuildAheadOfTheReleasePageIsNotAnUpdate() {
        assertTrue(compareVersions("v1.4.0", "1.4.1") < 0)
    }
}
