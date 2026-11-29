package com.kutija.nordclean.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.kutija.nordclean.R
import com.kutija.nordclean.domain.*
import kotlinx.coroutines.*
import org.json.*
import java.io.File
import java.util.concurrent.TimeUnit

fun isScreenshot(name: String, path: String): Boolean =
    path.split('/').any { it.equals("screenshots",true) || it.equals("screen captures",true) } ||
    name.startsWith("Screenshot",true) || name.startsWith("Screen_capture",true)

object ScanDisk {
    private fun file(c: Context) = File(c.filesDir,"scan.json")
    private fun encode(f: StoredFile) = JSONArray().put(f.uri.toString()).put(f.name).put(f.size).put(f.modified).put(f.generation).put(f.image).put(f.document).put(f.screenshot).put(f.favorite)
    private fun decode(a: JSONArray) = StoredFile(Uri.parse(a.getString(0)),a.getString(1),a.getLong(2),a.getLong(3),a.getLong(4),a.getBoolean(5),a.getBoolean(6),a.optBoolean(7),a.optBoolean(8))
    private fun encodeFiles(list: List<StoredFile>) = JSONArray().apply { list.forEach { put(encode(it)) } }
    private fun decodeFiles(a: JSONArray) = (0 until a.length()).map { decode(a.getJSONArray(it)) }
    fun write(c: Context, s: Scan) {
        val j = JSONObject().put("time",System.currentTimeMillis()).put("count",s.count).put("failed",s.failed)
            .put("large",encodeFiles(s.large)).put("old",encodeFiles(s.old)).put("screens",encodeFiles(s.screenshots)).put("folders",JSONArray(s.folders))
            .put("groups",JSONArray().apply { s.groups.forEach { put(JSONObject().put("exact",it.exact).put("files",encodeFiles(it.files))) } })
        val atomic = android.util.AtomicFile(file(c))
        val out = atomic.startWrite()
        try { out.write(j.toString().toByteArray()); atomic.finishWrite(out) } catch(e: Exception) { atomic.failWrite(out);throw e }
    }
    fun read(c: Context): Pair<Long,Scan>? = runCatching {
        val j=JSONObject(android.util.AtomicFile(file(c)).readFully().decodeToString())
        val g=j.getJSONArray("groups");val folders=j.getJSONArray("folders")
        j.getLong("time") to Scan((0 until g.length()).map { i -> g.getJSONObject(i).let { DuplicateGroup(it.getBoolean("exact"),decodeFiles(it.getJSONArray("files"))) } },decodeFiles(j.getJSONArray("large")),decodeFiles(j.getJSONArray("old")),(0 until folders.length()).map { folders.getString(it) },j.getInt("count"),j.getInt("failed"),decodeFiles(j.getJSONArray("screens")))
    }.getOrNull()
    fun clear(c: Context) { android.util.AtomicFile(file(c)).delete() }
}

class ScanWorker(c: Context,p: WorkerParameters): CoroutineWorker(c,p) {
    override suspend fun doWork(): Result {
        val c=applicationContext
        val prefs=c.getSharedPreferences("settings",0)
        return try {
            if (!inputData.getBoolean("periodic",false)) setForeground(info(0))
            val grants=c.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }
            val roots=grants.filter { android.provider.DocumentsContract.isTreeUri(it) }
            val docs=grants.filterNot { android.provider.DocumentsContract.isTreeUri(it) }
            val s=AndroidFiles(c).scan(docs,roots,prefs.getInt("threshold",50)*1_000_000L,prefs.getInt("days",90)) { n ->
                if(n%50==0) setProgressAsync(workDataOf("progress" to n))
            }
            currentCoroutineContext().ensureActive()
            withContext(Dispatchers.IO) { ScanDisk.write(c,s) }
            Result.success()
        } catch(e: CancellationException) { throw e } catch(e: Exception) { Result.failure() }
    }
    private fun info(n: Int): ForegroundInfo {
        val c=applicationContext
        val manager=c.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("scan",c.getString(R.string.scan),NotificationManager.IMPORTANCE_LOW))
        val notification=NotificationCompat.Builder(c,"scan").setSmallIcon(R.drawable.ic_nordclean).setContentTitle("NordClean").setContentText(c.getString(R.string.background_running)).setOngoing(true).setProgress(0,0,true)
            .addAction(0,c.getString(R.string.cancel),WorkManager.getInstance(c).createCancelPendingIntent(id)).build()
        return ForegroundInfo(413,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }
    companion object {
        const val NAME="nordclean-scan"
        const val PERIOD="nordclean-periodic"
        fun enqueue(c: Context, periodic: Boolean = false) { WorkManager.getInstance(c).enqueueUniqueWork(NAME,ExistingWorkPolicy.KEEP,OneTimeWorkRequestBuilder<ScanWorker>().setInputData(workDataOf("periodic" to periodic)).build()) }
        fun periodic(c: Context,on: Boolean) {
            val wm=WorkManager.getInstance(c)
            if(on) wm.enqueueUniquePeriodicWork(PERIOD,ExistingPeriodicWorkPolicy.KEEP,PeriodicWorkRequestBuilder<ScheduleScanWorker>(24,TimeUnit.HOURS).setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).setRequiresCharging(true).build()).build())
            else wm.cancelUniqueWork(PERIOD)
        }
    }
}
class ScheduleScanWorker(c: Context,p: WorkerParameters): CoroutineWorker(c,p) {
    override suspend fun doWork(): Result { ScanWorker.enqueue(applicationContext,true);return Result.success() }
}
