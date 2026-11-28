package com.kutija.nordclean.presentation

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kutija.nordclean.data.*
import com.kutija.nordclean.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class UiState(val storage: Storage = Storage(), val scan: Scan? = null, val apps: AppScan? = null, val scanning: Boolean = false, val analyzing: Boolean = false, val progress: Int = 0, val error: Boolean = false, val usage: Boolean = false, val threshold: Int = 50, val days: Int = 90)

class CleanerViewModel(application: Application): AndroidViewModel(application) {
    val files = AndroidFiles(application)
    private val appRepository = AndroidApps(application)
    private val preferences = application.getSharedPreferences("settings",0)
    private val _state = MutableStateFlow(UiState(threshold=preferences.getInt("threshold",50),days=preferences.getInt("days",90)))
    val state = _state.asStateFlow()
    private var scanJob: Job? = null
    private var appsJob: Job? = null
    private var storageJob: Job? = null
    private val documents = linkedSetOf<Uri>()
    private val trees = linkedSetOf<Uri>()
    fun addDocuments(uris: List<Uri>) { documents.addAll(uris); scan() }
    fun addTree(uri: Uri) { trees.add(uri); scan() }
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
    fun invalidateFiles() { scanJob?.cancel(); _state.update { it.copy(scan=null,scanning=false) } }
    fun scan() {
        if (scanJob?.isActive == true) return
        val current = _state.value
        val docs = documents.toList()
        val roots = trees.toList()
        scanJob = viewModelScope.launch {
            _state.update { it.copy(scanning=true,progress=0,error=false,scan=null) }
            try {
                val result = files.scan(docs,roots,current.threshold*1_000_000L,current.days) { n -> _state.update { it.copy(progress=n) } }
                _state.update { it.copy(scan=result) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(error=true) } }
            finally { _state.update { it.copy(scanning=false) } }
            refreshStorage()
        }
    }
    fun cancelScan() { scanJob?.cancel() }
    fun analyze() {
        if (appsJob?.isActive == true || !appRepository.usageAllowed()) return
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
