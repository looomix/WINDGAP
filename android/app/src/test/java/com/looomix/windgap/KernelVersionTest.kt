package com.looomix.windgap

import com.looomix.windgap.core.KERNEL_VERSION
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The About page prints KERNEL_VERSION without loading the 171 MB bridge
 * library, so the constant has to be checked against the module it describes.
 * Bumping mihomo in bridge/go.mod without touching Build.kt fails here.
 */
class KernelVersionTest {

    @Test
    fun displayedKernelVersionMatchesTheBridge() {
        val gomod = File("../../bridge/go.mod")
        if (!gomod.exists()) return // packaged sources without the sibling module
        val line = gomod.readLines().first { it.contains("metacubex/mihomo v") }
        val pinned = line.substringAfter("metacubex/mihomo v").trim()
        assertEquals("KERNEL_VERSION is stale versus bridge/go.mod", pinned, KERNEL_VERSION)
    }
}
