package com.kutija.nordclean.update

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kutija.nordclean.BuildConfig
import com.kutija.nordclean.R

@Composable
fun AboutDialog(vm: UpdateViewModel, close: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val confirmation by vm.confirmation.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var launchError by remember { mutableStateOf(false) }
    var requested by remember { mutableStateOf(false) }
    fun open(intent: Intent) {
        try { ctx.startActivity(intent); launchError=false } catch (_:Exception) { launchError=true }
    }
    fun install() {
        if (ctx.packageManager.canRequestPackageInstalls()) vm.install()
        else open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+ctx.packageName)))
    }
    LaunchedEffect(state.ready, state.progress) {
        if (requested && state.ready && state.progress==null) { requested=false; install() }
    }
    AlertDialog(onDismissRequest=close,title={Text(stringResource(R.string.about))},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text("NordClean "+BuildConfig.VERSION_NAME,style=MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.author)+": Kutija")
            TextButton(onClick={open(Intent(Intent.ACTION_SENDTO,Uri.parse("mailto:t.davor@gmail.com")))}) { Text("t.davor@gmail.com") }
            TextButton(onClick={open(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/tdavor/NordClean")))}) { Text("GitHub") }
            Text(stringResource(R.string.update_privacy))
            if(state.play) Text(stringResource(R.string.update_play))
            else {
                Row(horizontalArrangement=Arrangement.SpaceBetween,modifier=Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.update_auto),modifier=Modifier.weight(1f))
                    Switch(checked=state.enabled,onCheckedChange=vm::setAutomatic)
                }
                OutlinedButton(onClick=vm::check,enabled=!state.checking&&state.progress==null&&!state.installing) { Text(stringResource(R.string.update_check)) }
                if(state.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
                if(state.current) Text(stringResource(R.string.update_current))
                state.release?.let { release ->
                    Text(stringResource(R.string.update_available,release.version),style=MaterialTheme.typography.titleMedium)
                    if(!state.ready) Button(onClick={requested=true;vm.download()},enabled=state.progress==null&&!state.checking&&!state.installing) { Text(stringResource(R.string.update_download)) }
                }
                state.progress?.let { p -> LinearProgressIndicator(progress={p/100f},modifier=Modifier.fillMaxWidth());Text("$p%") }
                if(state.ready&&!state.installing) Button(onClick={install()}) { Text(stringResource(R.string.update_install)) }
                if(state.installing) Text(stringResource(R.string.update_installing))
                confirmation?.let { intent -> Button(onClick={open(intent)}) { Text(stringResource(R.string.update_confirm)) } }
                state.error?.let { error -> Text(stringResource(if(error=="signer") R.string.update_signer else R.string.update_error),color=MaterialTheme.colorScheme.error) }
                if(launchError) Text(stringResource(R.string.failed),color=MaterialTheme.colorScheme.error)
                Text(stringResource(R.string.update_security),style=MaterialTheme.typography.bodySmall)
            }
        }
    },confirmButton={TextButton(onClick=close){Text(stringResource(R.string.close_about))}})
}
