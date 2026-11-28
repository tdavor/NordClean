package com.kutija.nordclean.domain

/** A session tracks visits, not successful deletions; Android controls the actual action. */
data class CacheBatch(
    val selected: Set<String> = emptySet(),
    val queue: List<AppInfo> = emptyList(),
    val index: Int = 0,
    val opened: Boolean = false,
    val visited: List<AppInfo> = emptyList(),
    val skipped: Int = 0,
    val measuring: Boolean = false,
    val report: CacheReport? = null
) {
    val current: AppInfo? get() = queue.getOrNull(index)
    val active: Boolean get() = current != null
}
data class CacheReport(val visited: Int, val skipped: Int, val measuredGroups: Int, val reduction: Long?)

/** Compare only packages still visible with the same UID. Avoid double-counting shared UIDs. */
fun cacheReport(visited: List<AppInfo>, fresh: List<AppInfo>, skipped: Int): CacheReport {
    val now = fresh.associateBy { it.packageName }
    val pairs = visited.distinctBy { it.packageName }.mapNotNull { before ->
        now[before.packageName]?.takeIf { it.uid == before.uid }?.let { before to it }
    }
    val groups = pairs.groupBy { it.first.uid }
    val delta = groups.values.sumOf { group ->
        group.maxOf { it.first.cache } - group.maxOf { it.second.cache }
    }
    return CacheReport(visited.size, skipped, groups.size, if (groups.isEmpty()) null else delta.coerceAtLeast(0))
}
