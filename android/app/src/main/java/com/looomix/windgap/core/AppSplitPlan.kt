package com.looomix.windgap.core

/**
 * Turns a per-app preset into the two VpnService calls that enforce it.
 *
 * Kept as pure data so the decision can be unit-tested: `VpnService.Builder`
 * itself needs a real Android process, but the "who goes through the tunnel"
 * question is just set arithmetic.
 */
data class AppSplitPlan(
    /** Packages forced into the tunnel (only used by [AppSplit.ONLY]). */
    val allowed: List<String> = emptyList(),
    /** Packages kept out of the tunnel. */
    val blocked: List<String> = emptyList(),
) {
    companion object {
        fun of(self: String, split: AppSplit, apps: Set<String>): AppSplitPlan {
            // A package name is the one identifier both the picker and the
            // builder agree on; blank entries come from an empty preference.
            val picked = apps.map { it.trim() }.filter { it.isNotEmpty() && it != self }.distinct()
            return when (split) {
                AppSplit.OFF -> AppSplitPlan()
                // Without a single picked package an allow-list would black-hole
                // everything, so an empty selection means "no restriction".
                AppSplit.ONLY -> if (picked.isEmpty()) AppSplitPlan() else AppSplitPlan(allowed = picked)
                AppSplit.EXCEPT -> AppSplitPlan(blocked = picked)
            }
        }
    }
}
