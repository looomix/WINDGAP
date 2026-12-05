package com.looomix.windgap

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Regression guard for two ways the bridge can ship a dead TUN:
 *  1. 1.4.1 omitted `-tags with_gvisor`, so the gVisor stack was not in the
 *     library at all; mihomo logged "Start TUN listening error" instead of
 *     returning it.
 *  2. Without the `cmfa` tag mihomo starts its internal Android package
 *     manager and reads /data/system/packages.xml, which a normal app cannot
 *     open; the TUN then aborts with "build android rules: ... permission
 *     denied".
 * The tag list has to be in the module's own build notes and in the CI bind
 * step, because either one alone silently ships a broken tunnel.
 */
class CoreBuildTagTest {

    @Test
    fun bridgeBuildsWithTheRequiredTags() {
        val readme = File("../../bridge/README.md")
        val workflow = File("../../../.github/workflows/android.yml")
        if (!readme.exists() || !workflow.exists()) return // packaged sources only

        listOf("with_gvisor", "cmfa").forEach { tag ->
            assertTrue(
                "bridge/README.md must document `-tags $tag`",
                readme.readText().contains(tag),
            )
            assertTrue(
                "the CI gomobile bind must pass `-tags $tag`",
                workflow.readText().contains(tag),
            )
        }
    }
}
