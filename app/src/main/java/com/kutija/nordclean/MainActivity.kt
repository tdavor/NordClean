package com.kutija.nordclean

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import java.text.DateFormat
import java.util.Date
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.kutija.nordclean.update.AboutDialog
import com.kutija.nordclean.update.UpdateViewModel
import com.kutija.nordclean.domain.*
import com.kutija.nordclean.presentation.CleanerViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity: ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val colors = if (Build.VERSION.SDK_INT >= 31) {
                if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
            } else if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme=colors) { CleanerScreen() }
        }
    }
}

private fun permissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,Manifest.permission.READ_MEDIA_VIDEO,Manifest.permission.READ_MEDIA_AUDIO,Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES,Manifest.permission.READ_MEDIA_VIDEO,Manifest.permission.READ_MEDIA_AUDIO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanerScreen(vm: CleanerViewModel = viewModel(), updater: UpdateViewModel = viewModel()) {
    val update by updater.state.collectAsStateWithLifecycle()
    var showAbout by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { updater.start() }
    if(showAbout) AboutDialog(updater) { showAbout=false }
    val state by vm.state.collectAsStateWithLifecycle()
    val batch by vm.batch.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var browserOnly by rememberSaveable { mutableStateOf(false) }
    var unusedDays by rememberSaveable { mutableIntStateOf(30) }
    var screenshotDays by rememberSaveable { mutableIntStateOf(0) }
    var screenshotSize by rememberSaveable { mutableStateOf(false) }
    var selectedShots by remember { mutableStateOf(setOf<String>()) }
    var confirmShots by remember { mutableStateOf(false) }
    var pendingShots by remember { mutableStateOf<List<StoredFile>>(emptyList()) }
    var pendingCount by rememberSaveable { mutableIntStateOf(0) }
    var pendingBytes by rememberSaveable { mutableLongStateOf(0) }
    val notifyPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { vm.scan() }
    fun startScan() { if(Build.VERSION.SDK_INT>=33 && ContextCompat.checkSelfPermission(context,Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.scan() }
    val currentPage by rememberUpdatedState(page)
    var confirmCache by rememberSaveable { mutableStateOf(false) }
    var review by remember { mutableStateOf<StoredFile?>(null) }
    var deletionBusy by rememberSaveable { mutableStateOf(false) }
    var grants by remember { mutableStateOf(emptyList<String>()) }
    fun refreshGrants() { grants = permissions().filter { ContextCompat.checkSelfPermission(context,it)==PackageManager.PERMISSION_GRANTED } }
    fun settings(intent: Intent) {
        try { context.startActivity(intent) } catch (e: Exception) { scope.launch { snackbar.showSnackbar(context.getString(R.string.failed)) } }
    }
    val mediaPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        refreshGrants(); vm.invalidateFiles()
    }
    val pickDocuments = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.addDocuments(uris) }
    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.addTree(uri) }
    val delete = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        deletionBusy = false
        val deleted=it.resultCode==android.app.Activity.RESULT_OK
        if(deleted && pendingCount>0) { vm.recordHistory("files",pendingCount,pendingBytes);selectedShots=emptySet() }
        pendingCount=0;pendingBytes=0
        vm.scan()
        scope.launch { snackbar.showSnackbar(context.getString(if(deleted) R.string.refreshed else R.string.cancel)) }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val previous = grants
                refreshGrants()
                if (previous.isNotEmpty() && previous != grants) vm.invalidateFiles()
                vm.refreshStorage()
                if (currentPage in listOf(3,6)) vm.analyze()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val bytes: (Long)->String = { Formatter.formatFileSize(context,it) }
    val scan = state.scan
    val fullPhotos = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES in grants else Manifest.permission.READ_EXTERNAL_STORAGE in grants
    val partialPhotos = Build.VERSION.SDK_INT >= 34 && Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED in grants && !fullPhotos
    val nav = listOf(R.string.home,R.string.clean_hub,R.string.apps,R.string.history_title,R.string.settings)
    val navPages=listOf(0,7,3,8,4)
    Scaffold(
        topBar={ TopAppBar(title={ Text("NordClean") },actions={ TextButton(onClick={showAbout=true}) { Text(stringResource(if(update.release!=null) R.string.update_short else R.string.about)) } }) },
        snackbarHost={ SnackbarHost(snackbar) },
        bottomBar={ NavigationBar {
            nav.forEachIndexed { index, label -> NavigationBarItem(selected=page==navPages[index] || (index==1 && page in listOf(1,2,5)) || (index==2 && page==6),onClick={page=navPages[index]; if(index==2) {browserOnly=false;vm.analyze()}},icon={ Text(listOf("⌂","✦","▦","◷","⚙")[index],style=MaterialTheme.typography.titleLarge) },label={ Text(stringResource(label),maxLines=1) }) }
        } }
    ) { padding ->
        LazyColumn(modifier=Modifier.fillMaxSize().padding(padding),contentPadding=PaddingValues(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            if (state.error) item { Text(stringResource(R.string.failed),color=MaterialTheme.colorScheme.error) }
            if (state.scanning) item {
                Card { Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(stringResource(R.string.scanning,state.progress))
                    OutlinedButton(onClick=vm::cancelScan) { Text(stringResource(R.string.cancel)) }
                } }
            }
            when(page) {
                0 -> {
                    item {
                        Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.primaryContainer)) {
                            Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.storage),style=MaterialTheme.typography.titleMedium)
                                Text(bytes((state.storage.total-state.storage.free).coerceAtLeast(0)),style=MaterialTheme.typography.headlineLarge)
                                Text(stringResource(R.string.used_of,bytes(state.storage.total)))
                                val fraction = if(state.storage.total>0) ((state.storage.total-state.storage.free).toFloat()/state.storage.total).coerceIn(0f,1f) else 0f
                                LinearProgressIndicator(progress={ fraction },modifier=Modifier.fillMaxWidth())
                                Text(stringResource(R.string.available,bytes(state.storage.free)))
                            }
                        }
                    }
                    item {
                        Text(stringResource(if(fullPhotos) R.string.full_media else if(partialPhotos) R.string.partial_media else R.string.no_media))
                        OutlinedButton(onClick={mediaPermission.launch(permissions())},enabled=!state.scanning&&!deletionBusy) { Text(stringResource(R.string.media_access)) }
                        Button(onClick={startScan()},enabled=!state.scanning&&!deletionBusy,modifier=Modifier.fillMaxWidth()) { Text(stringResource(R.string.scan)) }
                        if(scan!=null) Text(stringResource(R.string.scan_count,scan.count,scan.failed))
                        if(state.lastScan>0) Text(stringResource(R.string.last_scan,DateFormat.getDateTimeInstance().format(Date(state.lastScan))))
                    }
                    val dupBytes = scan?.groups?.filter { it.exact }?.sumOf { group -> group.files.drop(1).sumOf { it.size } }
                    val cacheBytes = state.apps?.apps?.groupBy { it.uid }?.values?.sumOf { group -> group.maxOf { it.cache } }
                    item { Summary(R.string.duplicates,dupBytes?.let(bytes),{page=1}) }
                    item { Summary(R.string.large,scan?.large?.sumOf{it.size}?.let(bytes),{page=2}) }
                    item { Summary(R.string.apps,cacheBytes?.let(bytes),{page=3;browserOnly=false;vm.analyze()}) }
                    item { Summary(R.string.screenshots,scan?.screenshots?.sumOf{it.size}?.let(bytes),{page=5}) }
                    item { Summary(R.string.browsers,null,{page=3;browserOnly=true;vm.analyze()}) }
                    item { Summary(R.string.unused_apps,null,{page=6;vm.analyze()}) }
                    item { Summary(R.string.old,scan?.old?.sumOf{it.size}?.let(bytes),{page=2}) }
                    item { Text(stringResource(R.string.overlap),style=MaterialTheme.typography.bodySmall) }
                    item { Text(stringResource(R.string.privacy),style=MaterialTheme.typography.bodyMedium) }
                }
                1 -> {
                    item { Text(stringResource(R.string.duplicate_note)); if(scan==null&&!state.scanning) Text(stringResource(R.string.scan_first)) }
                    scan?.groups?.forEach { group ->
                        item {
                            Text(stringResource(if(group.exact) R.string.exact else R.string.similar),style=MaterialTheme.typography.titleMedium)
                        }
                        items(group.files) { file ->
                            FileCard(file,bytes(file.size),!deletionBusy&&!state.scanning,{review=file})
                        }
                    }
                    if(scan!=null&&scan.groups.isEmpty()) item { Text(stringResource(R.string.no_matches)) }
                }
                2 -> {
                    item {
                        Text(stringResource(R.string.saf_note))
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick={pickDocuments.launch(arrayOf("*/*"))},enabled=!state.scanning&&!deletionBusy) { Text(stringResource(R.string.pick_files)) }
                            OutlinedButton(onClick={pickTree.launch(null)},enabled=!state.scanning&&!deletionBusy) { Text(stringResource(R.string.pick_folder)) }
                        }
                        if(scan==null&&!state.scanning) Text(stringResource(R.string.scan_first))
                    }
                    item { Text(stringResource(R.string.large),style=MaterialTheme.typography.titleMedium) }
                    items(scan?.large.orEmpty()) { file -> FileCard(file,bytes(file.size),!deletionBusy&&!state.scanning,{review=file}) }
                    item { Text(stringResource(R.string.old),style=MaterialTheme.typography.titleMedium) }
                    items(scan?.old.orEmpty()) { file -> FileCard(file,bytes(file.size),!deletionBusy&&!state.scanning,{review=file}) }
                    item { Text(stringResource(R.string.empty_folders),style=MaterialTheme.typography.titleMedium); Text(stringResource(R.string.empty_note)) }
                    items(scan?.folders.orEmpty()) { folder -> Text(folder,modifier=Modifier.padding(8.dp)) }
                }
                3 -> {
                    item {
                        Text(stringResource(if(browserOnly) R.string.browsers else R.string.apps),style=MaterialTheme.typography.headlineMedium)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { FilterChip(!browserOnly,{browserOnly=false},label={Text(stringResource(R.string.apps))});FilterChip(browserOnly,{browserOnly=true},label={Text(stringResource(R.string.browsers))}) }
                        Text(stringResource(if(browserOnly) R.string.browser_safe else R.string.cache_note))
                        if(!state.usage) Button(onClick={settings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))}) { Text(stringResource(R.string.usage_access)) }
                        else Button(onClick=vm::analyze,enabled=!state.analyzing&&!batch.active&&!batch.measuring) { Text(stringResource(R.string.refresh)) }
                        if(state.analyzing) LinearProgressIndicator(Modifier.fillMaxWidth())
                        state.apps?.let { Text(stringResource(R.string.app_count,it.apps.size,it.failed)) }
                    }
                    val visible = state.apps?.apps.orEmpty().filter { !browserOnly || it.browser }
                    val eligible = visible.filter { it.cache > 0 && it.packageName !in state.protectedApps }
                    val selected = eligible.filter { it.packageName in batch.selected }
                    if(batch.active || batch.measuring) item {
                        Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            Text(stringResource(R.string.cache_progress,batch.index.coerceAtMost(batch.queue.size),batch.queue.size),style=MaterialTheme.typography.titleLarge)
                            LinearProgressIndicator(progress={ if(batch.queue.isEmpty()) 0f else batch.index.toFloat()/batch.queue.size },modifier=Modifier.fillMaxWidth())
                            if(batch.measuring) {
                                Text(stringResource(R.string.cache_measuring))
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            } else batch.current?.let { app ->
                                Text(app.label,style=MaterialTheme.typography.headlineSmall)
                                Text(stringResource(R.string.cache_size,bytes(app.cache)))
                                Text(stringResource(R.string.cache_instructions))
                                Button(onClick={
                                    try {
                                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+app.packageName)))
                                        vm.cacheOpened()
                                    } catch(e:Exception) { scope.launch { snackbar.showSnackbar(context.getString(R.string.failed)) } }
                                },modifier=Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_settings)) }
                                Button(onClick={vm.nextCache(false)},enabled=batch.opened,modifier=Modifier.fillMaxWidth()) { Text(stringResource(R.string.cache_next)) }
                                OutlinedButton(onClick={vm.nextCache(true)}) { Text(stringResource(R.string.cache_skip)) }
                                TextButton(onClick=vm::finishCache) { Text(stringResource(R.string.cache_finish)) }
                            }
                        } }
                    }
                    if(!batch.active&&!batch.measuring) {
                        batch.report?.let { report -> item {
                            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                Text(stringResource(R.string.cache_report),style=MaterialTheme.typography.titleLarge)
                                Text(stringResource(R.string.cache_reviewed,report.visited,report.skipped))
                                Text(report.reduction?.let { stringResource(R.string.cache_reduced,bytes(it)) } ?: stringResource(R.string.cache_unknown))
                                Text(stringResource(R.string.cache_measured,report.measuredGroups))
                                Text(stringResource(R.string.cache_estimate))
                            } }
                        } }
                        if(eligible.isNotEmpty()) item {
                            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.cache_selected,selected.size),style=MaterialTheme.typography.titleMedium)
                                Text(bytes(selected.groupBy { it.uid }.values.sumOf { group -> group.maxOf { it.cache } }),style=MaterialTheme.typography.headlineMedium)
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Checkbox(checked=selected.size==eligible.size,onCheckedChange={vm.selectAllCache(browserOnly)},enabled=!state.analyzing)
                                    Text(stringResource(R.string.cache_select_all))
                                }
                                Button(onClick={confirmCache=true},enabled=selected.isNotEmpty()&&state.usage&&!state.analyzing,modifier=Modifier.fillMaxWidth()) { Text(stringResource(R.string.cache_clean)) }
                            } }
                        }
                        items(visible,key={it.packageName}) { app ->
                            Card(Modifier.fillMaxWidth()) { Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically) {
                                Checkbox(checked=app.packageName in batch.selected&&app.cache>0,onCheckedChange={vm.toggleCache(app.packageName)},enabled=app.cache>0&&!state.analyzing&&app.packageName !in state.protectedApps)
                                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                                    Text(app.label,style=MaterialTheme.typography.titleMedium)
                                    TextButton(onClick={vm.toggleProtectedApp(app.packageName)}) { Text(stringResource(if(app.packageName in state.protectedApps) R.string.unprotect else R.string.protect)) }
                                    Text(stringResource(R.string.cache_size,bytes(app.cache)),style=MaterialTheme.typography.titleLarge)
                                    Text(stringResource(R.string.total_size,bytes(app.app+app.data)))
                                    OutlinedButton(onClick={settings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+app.packageName)))}) { Text(stringResource(R.string.open_settings)) }
                                }
                            } }
                        }
                    }
                }
                5 -> {
                    item {
                        Text(stringResource(R.string.screenshots),style=MaterialTheme.typography.headlineMedium)
                        Text(stringResource(R.string.screenshot_note))
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            listOf(0,7,30,90).forEach { n -> FilterChip(screenshotDays==n,{screenshotDays=n},label={Text(if(n==0) stringResource(R.string.all_items) else stringResource(R.string.days,n))}) }
                        }
                        FilterChip(screenshotSize,{screenshotSize=!screenshotSize},label={Text(stringResource(R.string.sort_size))})
                    }
                    val cutoff=System.currentTimeMillis()-screenshotDays*86_400_000L
                    val shots=scan?.screenshots.orEmpty().filter { screenshotDays==0 || it.modified in 1 until cutoff }.let { if(screenshotSize) it.sortedByDescending { f -> f.size } else it }
                    val allowed=shots.filter { shot -> shot.uri.toString() !in state.protectedFiles && scan?.groups.orEmpty().none { g -> g.exact && shot in g.files } }
                    val selected=allowed.filter { it.uri.toString() in selectedShots }.take(500)
                    item {
                        Row(verticalAlignment=Alignment.CenterVertically) { Checkbox(checked=allowed.isNotEmpty()&&allowed.all { it.uri.toString() in selectedShots },onCheckedChange={v -> selectedShots=if(v) allowed.map{it.uri.toString()}.toSet() else emptySet() });Text(stringResource(R.string.all_items)) }
                        Button(onClick={pendingShots=selected.toList();confirmShots=true},enabled=selected.isNotEmpty()&&!state.scanning&&!deletionBusy) { Text(stringResource(R.string.delete)+" ("+selected.size+") · "+bytes(selected.sumOf{it.size})) }
                    }
                    items(shots,key={it.uri.toString()}) { shot ->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Checkbox(checked=shot.uri.toString() in selectedShots,onCheckedChange={v -> selectedShots=if(v) selectedShots+shot.uri.toString() else selectedShots-shot.uri.toString()},enabled=shot in allowed&&!state.scanning&&!deletionBusy)
                            Box(Modifier.weight(1f)) { FileCard(shot,bytes(shot.size),!state.scanning&&!deletionBusy,{review=shot}) }
                        }
                    }

                }
                6 -> {
                    item {
                        Text(stringResource(R.string.unused_apps),style=MaterialTheme.typography.headlineMedium)
                        Text(stringResource(R.string.unused_note))
                        if(!state.usage) Button(onClick={settings(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))}){Text(stringResource(R.string.usage_access))}
                        else OutlinedButton(onClick=vm::analyze,enabled=!state.analyzing){Text(stringResource(R.string.refresh))}
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) { listOf(30,60,90).forEach { n -> FilterChip(unusedDays==n,{unusedDays=n},label={Text(stringResource(R.string.days,n))}) } }
                    }
                    val candidates=state.apps?.apps.orEmpty().filter { unusedFor(it,unusedDays,System.currentTimeMillis()) && it.packageName !in state.protectedApps }.sortedByDescending { it.app+it.data }
                    items(candidates,key={it.packageName}) { app ->
                        Card { Column(Modifier.padding(16.dp)) {
                            Text(app.label,style=MaterialTheme.typography.titleLarge)
                            Text(bytes(app.app+app.data))
                            Text(DateFormat.getDateInstance().format(Date(app.lastUsed)))
                            Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick={settings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+app.packageName)))}){Text(stringResource(R.string.open_settings))}
                                TextButton(onClick={settings(Intent(Intent.ACTION_DELETE,Uri.parse("package:"+app.packageName)))}){Text(stringResource(R.string.uninstall_app))}
                            }
                            TextButton(onClick={vm.toggleProtectedApp(app.packageName)}){Text(stringResource(R.string.protect))}
                        } }
                    }
                }
                7 -> {
                    item { Text(stringResource(R.string.clean_hub),style=MaterialTheme.typography.headlineMedium) }
                    item { Summary(R.string.duplicates,null,{page=1}) }
                    item { Summary(R.string.screenshots,null,{page=5}) }
                    item { Summary(R.string.large,null,{page=2}) }
                    item { Summary(R.string.browsers,null,{page=3;browserOnly=true;vm.analyze()}) }
                }
                8 -> {
                    item { Text(stringResource(R.string.history_title),style=MaterialTheme.typography.headlineMedium);Text(stringResource(R.string.history_note));TextButton(onClick=vm::clearHistory){Text(stringResource(R.string.clear_history))} }
                    items(state.history) { entry ->
                        val p=entry.split("|")
                        if(p.size==4) Card { Column(Modifier.padding(16.dp)) {
                            Text(DateFormat.getDateTimeInstance().format(Date(p[0].toLongOrNull() ?: 0)))
                            Text(stringResource(if(p[1]=="cache") R.string.apps else R.string.files)+" · "+p[2])
                            Text(p[3].toLongOrNull()?.takeIf{it>=0}?.let(bytes) ?: "—")
                        } }
                    }
                }
                4 -> {
                    item {
                        Row(verticalAlignment=Alignment.CenterVertically) { Text(stringResource(R.string.periodic_scan),modifier=Modifier.weight(1f));Switch(checked=state.periodic,onCheckedChange=vm::setPeriodic) }
                        Text(stringResource(R.string.periodic_note),style=MaterialTheme.typography.bodySmall)
                    }
                    item {
                        Text(stringResource(R.string.large_threshold),style=MaterialTheme.typography.titleMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            listOf(10,50,100,500,1000).forEach { n -> FilterChip(selected=state.threshold==n,onClick={vm.setThreshold(n)},label={Text("$n MB")}) }
                        }
                    }
                    item {
                        Text(stringResource(R.string.old_threshold),style=MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            listOf(30,90,180).forEach { n -> FilterChip(selected=state.days==n,onClick={vm.setDays(n)},label={Text(stringResource(R.string.days,n))}) }
                        }
                        Text(stringResource(R.string.next_scan))
                    }
                    if(Build.VERSION.SDK_INT>=33) item { OutlinedButton(onClick={settings(Intent(Settings.ACTION_APP_LOCALE_SETTINGS,Uri.parse("package:"+context.packageName)))}) { Text(stringResource(R.string.language)) } }
                    item {
                        Text("NordClean "+BuildConfig.VERSION_NAME+" · Kutija",style=MaterialTheme.typography.titleMedium)
                        OutlinedButton(onClick={showAbout=true}) { Text(stringResource(R.string.about)) }
                        Text(stringResource(R.string.privacy))
                        OutlinedButton(onClick={settings(Intent(Intent.ACTION_VIEW,Uri.parse("https://buymeacoffee.com/wjkrddbhyx")))}) { Text("Buy Me a Coffee") }
                    }
                }
            }
        }
    }
    if(confirmShots) {
                        AlertDialog(onDismissRequest={confirmShots=false},title={Text(stringResource(R.string.delete)+" ("+pendingShots.size+")")},text={Text(stringResource(R.string.delete_note))},confirmButton={TextButton(onClick={
                            confirmShots=false;deletionBusy=true
                            scope.launch {
                                try {
                                    val request=vm.files.screenshotDeleteRequest(pendingShots,state.scan?.groups.orEmpty(),state.protectedFiles)
                                    pendingCount=pendingShots.size;pendingBytes=pendingShots.sumOf{it.size}
                                    delete.launch(IntentSenderRequest.Builder(request.intentSender).build())
                                    // Selection is cleared only after Android confirms deletion.
                                } catch(e:CancellationException){deletionBusy=false;throw e}
                                catch(e:Exception){deletionBusy=false;pendingCount=0;pendingBytes=0;snackbar.showSnackbar(context.getString(R.string.delete_failed))}
                            }
                        }){Text(stringResource(R.string.delete))}},dismissButton={TextButton(onClick={confirmShots=false}){Text(stringResource(R.string.cancel))}})
                    }
    if(confirmCache) AlertDialog(onDismissRequest={confirmCache=false},title={Text(stringResource(R.string.cache_clean))},text={Text(stringResource(R.string.cache_confirm))},confirmButton={TextButton(onClick={confirmCache=false;vm.beginCache(browserOnly)}){Text(stringResource(R.string.cache_start))}},dismissButton={TextButton(onClick={confirmCache=false}){Text(stringResource(R.string.cancel))}})
    review?.let { file ->
        AlertDialog(onDismissRequest={review=null},title={Text(file.name)},text={
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                if(file.image) AsyncImage(model=file.uri,contentDescription=file.name,contentScale=ContentScale.Fit,modifier=Modifier.fillMaxWidth().height(220.dp))
                Text(bytes(file.size))
                Text(stringResource(R.string.delete_note))
                TextButton(onClick={vm.toggleProtectedFile(file.uri)}) { Text(stringResource(if(file.uri.toString() in state.protectedFiles) R.string.unprotect else R.string.protect)) }
            }
        },confirmButton={
            TextButton(enabled=file.uri.toString() !in state.protectedFiles && !state.scanning && !deletionBusy,onClick={
                review=null
                deletionBusy=true
                scope.launch {
                    try {
                        if(file.document) {
                            val ok=vm.files.deleteDocument(file)
                            deletionBusy=false
                            if(ok) vm.recordHistory("files",1,file.size)
                            vm.scan()
                            snackbar.showSnackbar(context.getString(if(ok) R.string.refreshed else R.string.failed))
                        } else {
                            val request=vm.files.deleteRequest(file,state.scan?.groups.orEmpty())
                            pendingCount=1;pendingBytes=file.size
                            delete.launch(IntentSenderRequest.Builder(request.intentSender).build())
                        }
                    } catch(e:CancellationException) { deletionBusy=false;throw e }
                    catch(e:Exception) { deletionBusy=false;snackbar.showSnackbar(context.getString(R.string.delete_failed));vm.scan() }
                }
            }) { Text(stringResource(R.string.delete),color=MaterialTheme.colorScheme.error) }
        },dismissButton={TextButton(onClick={review=null}){Text(stringResource(R.string.cancel))}})
    }
}
@Composable
private fun Summary(label: Int, amount: String?, onClick:()->Unit) {
    val tint=when(label){R.string.duplicates->Color(0xFFF4C9E6);R.string.screenshots->Color(0xFFDDD2FF);R.string.browsers->Color(0xFFBDE5FF);R.string.unused_apps->Color(0xFFFFD6AF);R.string.apps->Color(0xFFB7EBD8);else->Color(0xFFFFE6A3)}
    Card(onClick=onClick,modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(24.dp),colors=CardDefaults.cardColors(containerColor=tint,contentColor=Color(0xFF19252C))) { Row(Modifier.padding(20.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(stringResource(label),modifier=Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
        Text(amount ?: "—",style=MaterialTheme.typography.titleLarge)
    } }
}
@Composable
private fun FileCard(file: StoredFile, size:String, enabled:Boolean, onClick:()->Unit) {
    Card(modifier=Modifier.fillMaxWidth()) { Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        if(file.image) AsyncImage(model=file.uri,contentDescription=file.name,contentScale=ContentScale.Crop,modifier=Modifier.size(64.dp))
        Column(Modifier.weight(1f)) { Text(file.name,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodyMedium); Text(size,style=MaterialTheme.typography.bodySmall); TextButton(onClick=onClick,enabled=enabled,contentPadding=PaddingValues(0.dp)) { Text(stringResource(R.string.review),maxLines=1) } }
    } }
}
