package com.looomix.windgap.core

import java.io.File
import java.util.Properties

/**
 * The MASQUE-in-MASQUE bridge runs *inside* the `:core` process: `Wgbridge`
 * is a per-process Go runtime, so the `masqueNestUp()`/`masqueNestError()`
 * answers it gives to the service are not visible to the UI process's own
 * copy of the bridge. Like [CoreState], this small file is how the two
 * processes agree on whether the nest is up.
 *
 * The `:core` service polls the bridge and writes here; the UI reads here.
 * [dir] is `context.filesDir` — the private directory both processes share.
 */
data class NestSnapshot(
    val up: Boolean = false,
    val error: String? = null,
    val exitIp: String? = null,
    val exitCountry: String? = null,
    val since: Long = 0,
)

object NestState {

    private const val FILE = "nest-state.properties"

    fun read(dir: File): NestSnapshot = runCatching {
        val file = File(dir, FILE)
        if (!file.exists()) return NestSnapshot()
        val props = Properties().apply { file.inputStream().use { load(it) } }
        NestSnapshot(
            up = props.getProperty("up") == "true",
            error = props.getProperty("error")?.takeIf { it.isNotBlank() },
            exitIp = props.getProperty("exit_ip")?.takeIf { it.isNotBlank() },
            exitCountry = props.getProperty("country")?.takeIf { it.isNotBlank() },
            since = props.getProperty("since")?.toLongOrNull() ?: 0,
        )
    }.getOrDefault(NestSnapshot())

    fun write(dir: File, snapshot: NestSnapshot) {
        runCatching {
            val props = Properties().apply {
                setProperty("up", snapshot.up.toString())
                setProperty("error", snapshot.error.orEmpty())
                setProperty("exit_ip", snapshot.exitIp.orEmpty())
                setProperty("country", snapshot.exitCountry.orEmpty())
                setProperty("since", snapshot.since.toString())
            }
            val target = File(dir, FILE)
            val temp = File(dir, "$FILE.tmp")
            temp.outputStream().use { props.store(it, null) }
            if (!temp.renameTo(target)) {
                target.delete()
                temp.renameTo(target)
            }
        }
    }

    fun clear(dir: File) = write(dir, NestSnapshot(since = System.currentTimeMillis()))
}
