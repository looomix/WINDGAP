package com.looomix.windgap

import com.looomix.windgap.core.AppSplit
import com.looomix.windgap.core.AppSplitPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Per-app routing is decided by set arithmetic before VpnService is built, so
 * the three presets are pinned here: getting this wrong either tunnels an app
 * the user excluded or silently black-holes everything.
 */
class AppSplitPlanTest {

    private val self = "com.looomix.windgap"

    @Test
    fun offAsksForNothing() {
        val plan = AppSplitPlan.of(self, AppSplit.OFF, setOf("com.android.chrome"))
        assertTrue(plan.allowed.isEmpty() && plan.blocked.isEmpty())
    }

    @Test
    fun onlyWhitelistsThePickedApps() {
        val plan = AppSplitPlan.of(self, AppSplit.ONLY, setOf("com.android.chrome", "com.tencent.mm"))
        assertEquals(setOf("com.android.chrome", "com.tencent.mm"), plan.allowed.toSet())
        assertTrue(plan.blocked.isEmpty())
    }

    @Test
    fun exceptBlacklistsThePickedApps() {
        val plan = AppSplitPlan.of(self, AppSplit.EXCEPT, setOf("com.tencent.mm"))
        assertEquals(listOf("com.tencent.mm"), plan.blocked)
        assertTrue(plan.allowed.isEmpty())
    }

    @Test
    fun anEmptyWhitelistMeansNoRestriction() {
        // A whitelist with nothing in it would route only our own (excluded)
        // package, i.e. cut the phone off; treat it as "no restriction".
        val plan = AppSplitPlan.of(self, AppSplit.ONLY, emptySet())
        assertTrue(plan.allowed.isEmpty() && plan.blocked.isEmpty())
    }

    @Test
    fun ourselvesNeverAppearsInEitherList() {
        val plan = AppSplitPlan.of(self, AppSplit.ONLY, setOf(self, "com.android.chrome"))
        assertEquals(listOf("com.android.chrome"), plan.allowed)
        val blocked = AppSplitPlan.of(self, AppSplit.EXCEPT, setOf(self, "com.android.chrome"))
        assertEquals(listOf("com.android.chrome"), blocked.blocked)
    }

    @Test
    fun blanksAndDuplicatesAreDropped() {
        val plan = AppSplitPlan.of(self, AppSplit.EXCEPT, setOf("", "  ", "com.a", "com.a "))
        assertEquals(listOf("com.a"), plan.blocked)
    }
}
