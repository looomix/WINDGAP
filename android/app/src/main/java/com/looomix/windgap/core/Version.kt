package com.looomix.windgap.core

/**
 * Ordering for the "check for updates" button.
 *
 * Tags arrive as `v1.4.1`, the installed version as `1.4.1`; a plain string
 * comparison would call 1.4.10 older than 1.4.9, and an equality check would
 * report "有新版本" when the release page simply lags behind a local build.
 * Missing segments count as zero, so `v1.4` and `1.4.0` are the same release.
 */
fun compareVersions(a: String, b: String): Int {
    fun parts(v: String) = v.trim().trimStart('v', 'V').substringBefore('-')
        .split('.').map { it.toIntOrNull() ?: 0 }
    val left = parts(a)
    val right = parts(b)
    for (i in 0 until maxOf(left.size, right.size)) {
        val x = left.getOrElse(i) { 0 }
        val y = right.getOrElse(i) { 0 }
        if (x != y) return if (x > y) 1 else -1
    }
    return 0
}
