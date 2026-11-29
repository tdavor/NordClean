package com.kutija.nordclean.domain

import android.net.Uri

data class StoredFile(val uri: Uri, val name: String, val size: Long, val modified: Long, val generation: Long = 0, val image: Boolean = false, val document: Boolean = false, val screenshot: Boolean = false, val favorite: Boolean = false)
data class DuplicateGroup(val exact: Boolean, val files: List<StoredFile>)
data class AppInfo(val packageName: String, val label: String, val uid: Int, val app: Long, val data: Long, val cache: Long, val browser: Boolean = false, val lastUsed: Long = 0, val installed: Long = 0, val system: Boolean = false)
data class Storage(val total: Long = 0, val free: Long = 0)
data class Scan(val groups: List<DuplicateGroup> = emptyList(), val large: List<StoredFile> = emptyList(), val old: List<StoredFile> = emptyList(), val folders: List<String> = emptyList(), val count: Int = 0, val failed: Int = 0, val screenshots: List<StoredFile> = emptyList())
data class AppScan(val apps: List<AppInfo> = emptyList(), val failed: Int = 0)
interface FileRepository {
    suspend fun scan(documents: List<Uri>, trees: List<Uri>, threshold: Long, days: Int, progress: (Int) -> Unit): Scan
}
interface AppRepository {
    fun usageAllowed(): Boolean
    suspend fun storage(): Storage
    suspend fun apps(): AppScan
}
