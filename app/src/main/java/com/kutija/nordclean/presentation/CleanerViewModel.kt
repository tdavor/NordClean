package com.kutija.nordclean.presentation

import android.app.Application
import android.net.Uri
import android.content.Intent
import androidx.work.WorkManager
import androidx.work.WorkInfo
import androidx.work.getWorkInfosForUniqueWorkFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kutija.nordclean.data.*
import com.kutija.nordclean.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class UiState(val storage: Storage = Storage(), val scan: Scan? = null, val apps: AppScan? = null, val scanning: Boolean = false, val analyzing: Boolean = false, val progress: Int = 0, val error: Boolean = false, val usage: Boolean = false, val threshold: Int = 50, val days: Int = 90, val lastScan: Long = 0, val periodic: Boolean = false, val protectedApps: Set<String> = emptySet(), val protectedFiles: Set<String> = emptySet(), val history: List<String> = emptyList())

class CleanerViewModel(application: Application): AndroidViewModel(application) {
    val files = AndroidFiles(application)
    private val appRepository = AndroidApps(application)
    private val preferences = application.getSharedPreferences("settings",0)
    private val _state = MutableStateFlow(UiState(threshold=preferences.getInt("threshold",50),days=preferences.getInt("days",90),periodic=preferences.getBoolean("periodic",false),protectedApps=preferences.getStringSet("protectedApps",emptySet()).orEmpty().toSet(),protectedFiles=preferences.getStringSet("protectedFiles",emptySet()).orEmpty().toSet(),history=preferences.getString("history","").orEmpty().lines().filter { it.isNotBlank() })))
    val state = _state.asStateFlow()
    private val _batch = MutableStateFlow(CacheBatch())
    val batch = _batch.asStateFlow()
    fun toggleCache(packageName: String) {
        _batch.update { b -> if (b.active || b.measuring) b else b.copy(selected = if (packageName in b.selected) b.selected - packageName else b.selected + packageName, report = null) }
    }
    fun selectAllCache(browserOnly: Boolean = false) {
        val eligible = _state.value.apps?.apps.orEmpty().filter { it.cache > 0 && it.packageName !in _state.value.protectedApps && (!browserOnly || it.browser) }.map { it.packageName }.toSet()
        _batch.update { b -> if (b.active || b.measuring) b else b.copy(selected = if (eligible.isNotEmpty() && b.selected.containsAll(eligible)) emptySet() else eligible, report = null) }
    }
    fun beginCache(browserOnly: Boolean = false) {
        val b = _batch.value
        if (b.active || b.measuring || _state.value.analyzing || !appRepository.usageAllowed()) return
        val queue = _state.value.apps?.apps.orEmpty().filter { it.packageName in b.selected && it.cache > 0 && it.packageName !in _state.value.protectedApps && (!browserOnly || it.browser) }
        if (queue.isNotEmpty()) _batch.value = CacheBatch(selected=b.selected, queue=queue)
    }
    fun cacheOpened() { _batch.update { if (it.active && !it.measuring) it.copy(opened=true) else it } }
    fun nextCache(skip: Boolean) {
        val b = _batch.value
        val current = b.current ?: return
        if (b.measuring || (!skip && !b.opened)) return
        val next = b.copy(index=b.index+1, opened=false,
            visited=if (!skip) b.visited+current else b.visited, skipped=b.skipped+if(skip) 1 else 0)
        _batch.value = next
        if (!next.active) finishCache()
    }
    fun finishCache() {
        val b = _batch.value
        if (b.measuring || b.queue.isEmpty()) return
        // Include an opened current app when ending early; unvisited apps are not counted.
        val visited = if (b.opened && b.current != null) b.visited + listOfNotNull(b.current) else b.visited
        _batch.value = b.copy(measuring=true, opened=false)
        appsJob?.cancel()
        viewModelScope.launch {
            try {
                val fresh = appRepository.apps()
                val report = cacheReport(visited, fresh.apps, b.queue.size - visited.size)
                _state.update { it.copy(apps=fresh,usage=true,analyzing=false) }
                _batch.value = CacheBatch(report=report)
                recordHistory("cache",report.visited,report.reduction ?: -1)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                _batch.value = CacheBatch(report=CacheReport(visited.size,b.queue.size-visited.size,0,null))
                _state.update { it.copy(error=true,apps=null,usage=appRepository.usageAllowed(),analyzing=false) }
            }
            refreshStorage()
        }
    }
    private val workManager = WorkManager.getInstance(application)
    init {
        viewModelScope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(ScanWorker.NAME).collect { jobs ->
                val active = jobs.firstOrNull { !it.state.isFinished }
                val disk = withContext(Dispatchers.IO) { ScanDisk.read(application) }
                _state.update { it.copy(scanning=active!=null, progress=active?.progress?.getInt("progress",0) ?: 0, scan=disk?.second, lastScan=disk?.first ?: 0, error=jobs.firstOrNull()?.state==WorkInfo.State.FAILED && active==null) }
                if(active==null) refreshStorage()
            }
        }
    }
    fun setPeriodic(value: Boolean) { preferences.edit().putBoolean("periodic",value).apply();_state.update { it.copy(periodic=value) };ScanWorker.periodic(getApplication(),value) }
    fun toggleProtectedApp(name: String) {
        val old=_state.value.protectedApps;val next=if(name in old) old-name else old+name
        preferences.edit().putStringSet("protectedApps",next).apply();_state.update { it.copy(protectedApps=next) }
        _batch.update { it.copy(selected=it.selected-name) }
    }
    fun toggleProtectedFile(uri: Uri) {
        val key=uri.toString();val old=_state.value.protectedFiles;val next=if(key in old) old-key else old+key
        preferences.edit().putStringSet("protectedFiles",next).apply();_state.update { it.copy(protectedFiles=next) }
    }
    fun recordHistory(kind: String,count: Int,bytes: Long) {
        val entry="${System.currentTimeMillis()}|$kind|$count|$bytes"
        val next=(listOf(entry)+_state.value.history).take(100)
        preferences.edit().putString("history",next.joinToString("\n")).apply();_state.update { it.copy(history=next) }
    }
    fun clearHistory() { preferences.edit().remove("history").apply();_state.update { it.copy(history=emptyList()) } }

    private var appsJob: Job? = null
    private var storageJob: Job? = null
    private fun persist(uri: Uri) {
        val resolver=getApplication<Application>().contentResolver
        try { resolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        catch(e: SecurityException) { runCatching { resolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
    }
    fun addDocuments(uris: List<Uri>) { uris.forEach(::persist);scan() }
    fun addTree(uri: Uri) { persist(uri);scan() }
    fun setThreshold(value: Int) { preferences.edit().putInt("threshold",value).apply(); _state.update { it.copy(threshold=value) } }
    fun setDays(value: Int) { preferences.edit().putInt("days",value).apply(); _state.update { it.copy(days=value) } }
    fun refreshStorage() {
        storageJob?.cancel()
        storageJob = viewModelScope.launch {
            try {
                val value = appRepository.storage()
                _state.update { it.copy(storage=value, usage=appRepository.usageAllowed()) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(error=true) } }
        }
        if (!appRepository.usageAllowed()) _state.update { it.copy(usage=false,apps=null) }
    }
    fun invalidateFiles() { workManager.cancelUniqueWork(ScanWorker.NAME);ScanDisk.clear(getApplication());_state.update { it.copy(scan=null,lastScan=0,scanning=false) } }
    fun scan() { ScanWorker.enqueue(getApplication()) }
    fun cancelScan() { workManager.cancelUniqueWork(ScanWorker.NAME) }
    fun analyze() {
        if (appsJob?.isActive == true || _batch.value.active || _batch.value.measuring || !appRepository.usageAllowed()) return
        appsJob = viewModelScope.launch {
            _state.update { it.copy(analyzing=true,usage=true,error=false) }
            try {
                val result = appRepository.apps()
                _state.update { it.copy(apps=result) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(error=true,apps=null) } }
            finally { _state.update { it.copy(analyzing=false,usage=appRepository.usageAllowed()) } }
        }
    }
}
