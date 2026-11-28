package com.kutija.nordclean.update

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kutija.nordclean.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateRelease(val version: String, val url: String, val digest: String, val size: Long)
data class UpdateState(val enabled: Boolean = true, val checking: Boolean = false, val release: UpdateRelease? = null, val progress: Int? = null, val ready: Boolean = false, val current: Boolean = false, val error: String? = null, val installing: Boolean = false, val play: Boolean = false)

fun newerVersion(candidate: String, current: String): Boolean {
    fun parts(v: String): List<Int>? {
        if (!v.matches(Regex("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}"))) return null
        return v.split(".").map { it.toInt() }
    }
    val a = parts(candidate) ?: return false
    val b = parts(current) ?: return false
    for (i in 0..2) if (a[i] != b[i]) return a[i] > b[i]
    return false
}

object InstallEvents {
    val result = MutableStateFlow<Int?>(null)
    val confirmation = MutableStateFlow<Intent?>(null)
}

class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION")
            val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
            InstallEvents.confirmation.value = confirm
        } else InstallEvents.confirmation.value = null
        InstallEvents.result.value = status
    }
}

class UpdateViewModel(private val app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val play = runCatching { app.packageManager.getInstallSourceInfo(app.packageName).installingPackageName == "com.android.vending" }.getOrDefault(false)
    private val _state = MutableStateFlow(UpdateState(enabled=prefs.getBoolean("auto",true),play=play))
    val state = _state.asStateFlow()
    val confirmation = InstallEvents.confirmation.asStateFlow()
    private var started = false
    private var apk: File? = null
    private var work: Job? = null
    init {
        viewModelScope.launch {
            InstallEvents.result.collect { status ->
                if (status != null && status != PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    _state.update { it.copy(installing=false,error=if(status==PackageInstaller.STATUS_SUCCESS) null else "install") }
                    InstallEvents.result.value = null
                }
            }
        }
    }
    fun setAutomatic(value: Boolean) {
        prefs.edit().putBoolean("auto",value).apply()
        _state.update { it.copy(enabled=value) }
    }
    fun start() { if (!started) { started=true; if (_state.value.enabled) check() } }
    fun check() {
        if (play || work?.isActive == true || _state.value.installing) return
        work = viewModelScope.launch {
            _state.update { it.copy(checking=true,error=null,current=false) }
            try {
                val latest = withContext(Dispatchers.IO) { fetchLatest() }
                apk = null
                _state.update { it.copy(release=latest,ready=false,current=latest==null) }
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) { _state.update { it.copy(error="check") } }
            finally { _state.update { it.copy(checking=false) } }
        }
    }
    private fun connect(url: String): HttpURLConnection {
        val parsed = URL(url)
        require(parsed.protocol=="https")
        return (parsed.openConnection() as HttpURLConnection).apply {
            connectTimeout=15000
            readTimeout=30000
            setRequestProperty("User-Agent","NordClean/"+BuildConfig.VERSION_NAME)
            instanceFollowRedirects=true
        }
    }
    private fun fetchLatest(): UpdateRelease? {
        val c = connect("https://api.github.com/repos/tdavor/NordClean/releases/latest")
        try {
            c.setRequestProperty("Accept","application/vnd.github+json")
            check(c.responseCode==200)
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            check(!json.optBoolean("draft") && !json.optBoolean("prerelease"))
            val version = json.getString("tag_name").removePrefix("v")
            require(version.matches(Regex("[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}")))
            if (!newerVersion(version,BuildConfig.VERSION_NAME)) return null
            val name = "NordClean-v$version.apk"
            val assets = json.getJSONArray("assets")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name") != name) continue
                val url = "https://github.com/tdavor/NordClean/releases/download/v$version/$name"
                require(a.getString("browser_download_url")==url)
                val digest = a.optString("digest").removePrefix("sha256:").lowercase()
                val size = a.getLong("size")
                require(digest.matches(Regex("[0-9a-f]{64}")) && size in 1..100_000_000L)
                return UpdateRelease(version,url,digest,size)
            }
            error("APK unavailable")
        } finally { c.disconnect() }
    }
    @Suppress("DEPRECATION")
    private fun verify(file: File, release: UpdateRelease) {
        val pm = app.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val current = pm.getPackageInfo(app.packageName,flags)
        val candidate = pm.getPackageArchiveInfo(file.absolutePath,flags) ?: error("Invalid APK")
        require(candidate.packageName==app.packageName && candidate.versionName==release.version && candidate.longVersionCode>current.longVersionCode)
        val ours = current.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        val theirs = candidate.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet().orEmpty()
        if (ours.isEmpty() || ours!=theirs) throw SignerMismatch()
    }
    fun download() {
        val release = _state.value.release ?: return
        if (play || work?.isActive==true || _state.value.installing) return
        work = viewModelScope.launch {
            _state.update { it.copy(progress=0,error=null,ready=false) }
            try {
                apk = withContext(Dispatchers.IO) {
                    val dir = File(app.cacheDir,"updates").apply { mkdirs() }
                    val file = File(dir,"candidate.apk")
                    val c = connect(release.url)
                    try {
                        check(c.responseCode==200 && c.url.protocol=="https")
                        val sha = MessageDigest.getInstance("SHA-256")
                        var done = 0L
                        c.inputStream.use { input -> file.outputStream().use { out ->
                            val buf = ByteArray(65536)
                            while (true) {
                                ensureActive()
                                val n = input.read(buf)
                                if (n<0) break
                                done += n
                                require(done<=release.size)
                                sha.update(buf,0,n)
                                out.write(buf,0,n)
                                _state.update { it.copy(progress=(done*100/release.size).toInt()) }
                            }
                        } }
                        require(done==release.size && sha.digest().joinToString("") { "%02x".format(it.toInt() and 255) }==release.digest)
                        verify(file,release)
                        file
                    } catch(e: Exception) { file.delete(); throw e }
                    finally { c.disconnect() }
                }
                _state.update { it.copy(ready=true) }
            } catch(e: CancellationException) { throw e }
            catch(e: SignerMismatch) { _state.update { it.copy(error="signer") } }
            catch(e: Exception) { _state.update { it.copy(error="download") } }
            finally { _state.update { it.copy(progress=null) } }
        }
    }
    fun install() {
        val file = apk ?: return
        val release = _state.value.release ?: return
        if (play || work?.isActive==true || _state.value.installing || !app.packageManager.canRequestPackageInstalls()) return
        _state.update { it.copy(installing=true,error=null) }
        work = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    verify(file,release)
                    val installer = app.packageManager.packageInstaller
                    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                        setAppPackageName(app.packageName)
                        setSize(file.length())
                        if (Build.VERSION.SDK_INT>=31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                    val id = installer.createSession(params)
                    try {
                        installer.openSession(id).use { session ->
                            file.inputStream().use { input -> session.openWrite("base.apk",0,file.length()).use { out -> input.copyTo(out);session.fsync(out) } }
                            val callback = PendingIntent.getBroadcast(app,id,Intent(app,UpdateResultReceiver::class.java),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                            session.commit(callback.intentSender)
                        }
                    } catch(e: Exception) { runCatching { installer.abandonSession(id) }; throw e }
                }
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) { _state.update { it.copy(installing=false,error="install") } }
        }
    }
    private class SignerMismatch : Exception()
}
