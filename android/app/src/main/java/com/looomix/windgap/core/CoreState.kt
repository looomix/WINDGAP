package com.looomix.windgap.core

import android.content.Context
import java.io.File
import java.util.Properties

/**
 * What the :core process is doing, published where the UI process can see it.
 *
 * The mihomo core runs in its own process on purpose: it is a Go runtime driving
 * a packet stack, and the read path of a bad config ends in os.Exit — which
 * kills the whole process, not the call. In the UI process that is a crash and a
 * user who thinks the app is broken; in :core it is one dead tunnel that the
 * activity can report and retry.
 *
 * Android gives every process of one app the same private data directory, so a
 * small properties file is enough for the two to talk. The controller's HTTP
 * port covers the rest (counters, delay, exit probe).
 */
data class CoreSnapshot(
    val running: Boolean = false,
    val error: String? = null,
    val pid: Int = 0,
    val since: Long = 0,
)

object CoreState {

    private const val FILE = "core-state.properties"

    fun read(context: Context): CoreSnapshot = runCatching {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) return CoreSnapshot()
        val props = Properties().apply { file.inputStream().use { load(it) } }
        CoreSnapshot(
            running = props.getProperty("running") == "true",
            error = props.getProperty("error")?.takeIf { it.isNotBlank() },
            pid = props.getProperty("pid")?.toIntOrNull() ?: 0,
            since = props.getProperty("since")?.toLongOrNull() ?: 0,
        )
    }.getOrDefault(CoreSnapshot())

    fun write(context: Context, snapshot: CoreSnapshot) {
        runCatching {
            val props = Properties().apply {
                setProperty("running", snapshot.running.toString())
                setProperty("error", snapshot.error.orEmpty())
                setProperty("pid", snapshot.pid.toString())
                setProperty("since", snapshot.since.toString())
            }
            val target = File(context.filesDir, FILE)
            val temp = File(context.filesDir, "$FILE.tmp")
            temp.outputStream().use { props.store(it, null) }
            if (!temp.renameTo(target)) {
                target.delete()
                temp.renameTo(target)
            }
        }
    }
}
