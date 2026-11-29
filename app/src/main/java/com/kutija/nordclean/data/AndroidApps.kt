package com.kutija.nordclean.data

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.net.Uri
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Process
import android.os.storage.StorageManager
import com.kutija.nordclean.domain.*
import kotlinx.coroutines.*

class AndroidApps(private val context: Context): AppRepository {
    private val manager = context.getSystemService(StorageStatsManager::class.java)
    override fun usageAllowed(): Boolean = context.getSystemService(AppOpsManager::class.java)
        .unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) == AppOpsManager.MODE_ALLOWED
    override suspend fun storage(): Storage = withContext(Dispatchers.IO) {
        val total = manager.getTotalBytes(StorageManager.UUID_DEFAULT)
        Storage(total,manager.getFreeBytes(StorageManager.UUID_DEFAULT).coerceIn(0,total))
    }
    @Suppress("DEPRECATION")
    override suspend fun apps(): AppScan = withContext(Dispatchers.IO) {
        check(usageAllowed())
        var failed = 0
        val result = mutableListOf<AppInfo>()
        val pm = context.packageManager
        val browsers = pm.queryIntentActivities(Intent(Intent.ACTION_VIEW,Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE),0).map { it.activityInfo.packageName }.toSet() + setOf("com.android.chrome","org.mozilla.firefox","com.brave.browser","com.microsoft.emmx","com.opera.browser","com.sec.android.app.sbrowser","com.duckduckgo.mobile.android","com.vivaldi.browser")
        val end = System.currentTimeMillis()
        val usage = context.getSystemService(UsageStatsManager::class.java).queryAndAggregateUsageStats(end-100L*86_400_000,end)
        for (app in pm.getInstalledApplications(0).filter { ((it.flags and ApplicationInfo.FLAG_SYSTEM == 0) || it.packageName in browsers) && it.packageName != context.packageName }) {
            ensureActive()
            try {
                val stats = manager.queryStatsForPackage(app.storageUuid ?: StorageManager.UUID_DEFAULT,app.packageName,Process.myUserHandle())
                result += AppInfo(app.packageName,pm.getApplicationLabel(app).toString(),app.uid,stats.appBytes,stats.dataBytes,stats.cacheBytes,app.packageName in browsers,usage[app.packageName]?.lastTimeUsed ?: 0,pm.getPackageInfo(app.packageName,0).firstInstallTime,(app.flags and ApplicationInfo.FLAG_SYSTEM)!=0)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { failed++ }
        }
        AppScan(result.sortedByDescending { it.cache },failed)
    }
}
