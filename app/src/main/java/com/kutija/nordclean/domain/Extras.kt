package com.kutija.nordclean.domain
fun unusedFor(app: AppInfo, days: Int, now: Long): Boolean =
    !app.system && app.lastUsed > 0 && app.installed > 0 && app.installed <= now-days*86_400_000L && app.lastUsed <= now-days*86_400_000L
