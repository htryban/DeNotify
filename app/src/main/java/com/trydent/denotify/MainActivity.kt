@file:OptIn(ExperimentalMaterial3Api::class)

package com.trydent.denotify

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.denotify.core.*
import com.trydent.denotify.ui.*
import com.trydent.denotify.ui.theme.DeNotifyTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent { DeNotifyTheme { DeNotifyRoot() } }
    }
}

private enum class Tab(val label: String) { Rules("Rules"), Live("Live"), Activity("Activity") }

@Composable
private fun DeNotifyRoot() {
    var tab by remember { mutableStateOf(Tab.Rules) }
    var settings by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Pair<Rule, Boolean>?>(null) }
    val snack = remember { SnackbarHostState() }
    var updated by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(updated) { updated?.let { snack.showSnackbar("Updated to $it"); updated = null } }

    editing?.let { (rule, isNew) ->
        RuleEditorScreen(rule, isNew) { editing = null }
        return
    }
    if (settings) {
        BackHandler { settings = false }
        SettingsScreen { settings = false }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("DeNotify") },
                actions = {
                    UpdatePill { updated = it }
                    if (tab == Tab.Activity) IconButton({ RuleStore.clearLog() }) { Icon(Icons.Filled.DeleteSweep, "Clear") }
                    IconButton({ settings = true }) { Icon(Icons.Filled.Settings, "Settings") }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = {
                            Icon(when (t) { Tab.Rules -> Icons.Filled.Rule; Tab.Live -> Icons.Filled.Notifications; Tab.Activity -> Icons.Filled.History }, null)
                        },
                        label = { Text(t.label) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) },
        floatingActionButton = {
            if (tab == Tab.Rules) ExtendedFloatingActionButton(
                onClick = { editing = Rule(id = "r" + UUID.randomUUID().toString().take(8), action = Action.HIDE) to true },
                icon = { Icon(Icons.Filled.Add, null) }, text = { Text("New rule") },
            )
        },
    ) { pad ->
        when (tab) {
            Tab.Rules -> RulesScreen(pad) { editing = it to false }
            Tab.Live -> LiveScreen(pad)
            Tab.Activity -> ActivityScreen(pad)
        }
    }
}

@Composable
private fun ActivityScreen(pad: PaddingValues) {
    val log by RuleStore.log.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val fmt = remember { SimpleDateFormat("MMM d HH:mm:ss", Locale.getDefault()) }
    LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (log.isEmpty()) item { Text("Nothing yet. Actions DeNotify takes show up here.", Modifier.padding(16.dp)) }
        items(log) { e ->
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(12.dp)) {
                    Text("${e.rule}: ${e.action} (${e.result})", style = MaterialTheme.typography.titleSmall)
                    Text("${AppCache.label(ctx, e.pkg)}${if (e.title.isNotBlank()) ": " + e.title else ""}", style = MaterialTheme.typography.bodyMedium)
                    Text(fmt.format(Date(e.time)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun SettingsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(false) }
    var codesVisible by remember { mutableStateOf(true) }
    var paused by remember { mutableStateOf(RuleStore.paused) }
    var autoPaste by remember { mutableStateOf(RuleStore.autoPaste) }
    var msg by remember { mutableStateOf<String?>(null) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                granted = ctx.packageName in NotificationManagerCompat.getEnabledListenerPackages(ctx)
                codesVisible = CodeAccess.allowed(ctx)
            }
        }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(RuleStore.exportJson().toByteArray()) } }
            .onSuccess { msg = "Exported" }.onFailure { msg = "Export failed" }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val t = runCatching { ctx.contentResolver.openInputStream(uri)?.use { String(it.readBytes()) } }.getOrNull()
            msg = if (t != null && RuleStore.importJson(t)) "Imported" else "Import failed"
        }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
    }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Notification access", style = MaterialTheme.typography.titleMedium)
                    Text(if (granted) "Granted" else "Not granted: DeNotify can't see notifications")
                    Button({ ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Open settings") }
                    if (granted && !codesVisible) {
                        Text("Android hides verification codes from DeNotify, so it can't copy them. Allow it once with root or adb:",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Text(CodeAccess.COMMAND, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace))
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("DeNotify paused", style = MaterialTheme.typography.titleMedium)
                    Text("Ignore every notification until turned off", style = MaterialTheme.typography.bodySmall)
                }
                Switch(paused, { paused = it; RuleStore.setPaused(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-paste codes", style = MaterialTheme.typography.titleMedium)
                    Text(if (AutoPaste.canToggle(ctx)) "For 2 minutes after a code is copied, paste it into a code field when you tap it. The code stays on the clipboard."
                         else "Needs WRITE_SECURE_SETTINGS (grant with root)", style = MaterialTheme.typography.bodySmall)
                }
                Switch(autoPaste, { autoPaste = it; RuleStore.setAutoPaste(it); if (!it) AutoPaste.disarm(ctx, "turned off") })
            }
            PageAckCard()
            UpdatesCard()
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ export.launch("denotify-rules.json") }) { Text("Export rules") }
                OutlinedButton({ import.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text("Import rules") }
            }
            msg?.let { Text(it) }
        }
    }
}


@Composable
private fun PageAckCard() {
    val ctx = LocalContext.current
    val need = arrayOf(android.Manifest.permission.RECEIVE_SMS, android.Manifest.permission.SEND_SMS)
    fun hasPerms() = need.all { ctx.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }
    var perms by remember { mutableStateOf(hasPerms()) }
    var on by remember { mutableStateOf(PageAck.enabled(ctx)) }
    var senders by remember { mutableStateOf(PageAck.senders(ctx)) }
    var clear by remember { mutableStateOf(PageAck.clearThread(ctx)) }
    var test by remember { mutableStateOf("") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms = hasPerms() }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Page Ack", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            !perms -> "Needs SMS permission"
                            on -> "Replies to PagerDuty pages with their Ack code"
                            else -> "Off: pages are only logged"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(on, { on = it; PageAck.setEnabled(ctx, it) })
            }
            if (!perms) Button({ ask.launch(need) }) { Text("Grant SMS permission") }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Clear PagerDuty texts", style = MaterialTheme.typography.bodyLarge)
                    Text("Once PagerDuty confirms the ack, remove the page and its reply from Messages' notifications. " +
                        "DeNotify's own notification for the page stays.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(clear, { clear = it; PageAck.setClearThread(ctx, it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(senders, { senders = it }, Modifier.weight(1f), label = { Text("Sender numbers (comma separated)") },
                    singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Phone))
                TextButton({ PageAck.setSenders(ctx, senders) }, enabled = senders.trim() != PageAck.senders(ctx)) { Text("Save") }
            }
            OutlinedTextField(test, { test = it }, Modifier.fillMaxWidth(), label = { Text("Test a page (nothing is sent)") },
                placeholder = { Text("ALRT #1 … Reply 4: Ack, 6: Resolv") }, minLines = 1, maxLines = 3)
            if (test.isNotBlank()) {
                val code = com.trydent.denotify.core.AckParser.ackCode(test)
                Text(if (code == null) "No Ack code found" else "Would reply $code", style = MaterialTheme.typography.labelLarge,
                    color = if (code == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            }
        }
    }
}
