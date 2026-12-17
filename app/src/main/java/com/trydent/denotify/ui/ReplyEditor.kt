@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.trydent.denotify.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.trydent.denotify.core.*

private val DELAYS = listOf(0, 1, 5, 10, 30, 60)
private val ONCE = listOf(0 to "Every message", 60 to "1 hour", 1440 to "1 day", 10080 to "1 week")

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        content()
    }
}

@Composable
private fun SwitchRow(label: String, hint: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, onChange)
    }
}

private fun lines(s: String) = s.lines().map { it.trim() }.filter { it.isNotEmpty() }

@Composable
fun ReplyEditorScreen(initial: ReplyRule, isNew: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var rule by remember { mutableStateOf(initial) }
    var fromText by remember { mutableStateOf(initial.from.joinToString("\n")) }
    var patternText by remember { mutableStateOf(initial.patterns.joinToString("\n")) }
    var apps by remember { mutableStateOf(false) }
    var customDelay by remember { mutableStateOf(initial.delayMin !in DELAYS) }
    var advanced by remember { mutableStateOf(initial.notifyTitle.isNotBlank() || initial.dedupeKey.isNotBlank() || initial.clearOn.isNotBlank()) }
    var testMsg by remember { mutableStateOf("") }
    var testSender by remember { mutableStateOf("") }
    val need = arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS)
    fun hasPerms() = need.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    var perms by remember { mutableStateOf(hasPerms()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms = hasPerms() }
    BackHandler(onBack = onClose)

    val patterns = lines(patternText)
    val patternError = if (rule.match == ReplyMatch.REGEX) patterns.firstNotNullOfOrNull { p -> ReplyMatcher.regexError(p)?.let { "“$p”: $it" } } else null
    val clearError = rule.clearOn.takeIf { it.isNotBlank() }?.let { ReplyMatcher.regexError(it) }
    val full = rule.copy(from = lines(fromText), patterns = patterns)

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (isNew) "New reply" else "Edit reply") },
            navigationIcon = { IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                TextButton(enabled = patternError == null && clearError == null, onClick = {
                    RuleStore.updateReplies { list ->
                        if (list.any { it.id == full.id }) list.map { if (it.id == full.id) full else it } else list + full
                    }
                    onClose()
                }) { Icon(Icons.Filled.Check, null); Spacer(Modifier.width(4.dp)); Text("Save") }
            },
        )
    }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OutlinedTextField(rule.name, { rule = rule.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)

            Section("Messages from") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(rule.source == ReplySource.CHAT, { rule = rule.copy(source = ReplySource.CHAT) }, { Text("Chat apps") })
                    FilterChip(rule.source == ReplySource.SMS, { rule = rule.copy(source = ReplySource.SMS) }, { Text("Text messages (SMS)") })
                }
                if (rule.source == ReplySource.CHAT) {
                    Text("Answered through the app's own reply button, so it works for Messages (RCS too), WhatsApp, Signal and so on.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ apps = true }) {
                        Text(if (rule.apps.isEmpty()) "Any app" else rule.apps.joinToString { AppCache.label(ctx, it) })
                    }
                } else {
                    Text("Answered with a text message from the same SIM. Works for short codes and doesn't depend on a notification.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!perms) {
                        Text("Needs SMS permission.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Button({ ask.launch(need) }) { Text("Grant SMS permission") }
                    }
                }
            }
            if (apps) AppPickerDialog(rule.apps, { apps = false }) { rule = rule.copy(apps = it); apps = false }

            OutlinedTextField(fromText, { fromText = it }, Modifier.fillMaxWidth(), minLines = 1, maxLines = 5,
                label = { Text("From (one per line, empty = anyone)") },
                supportingText = { Text(if (rule.source == ReplySource.SMS) "Phone numbers, compared by digits" else "Sender or conversation names, any part, ignoring case") })

            Section("Text") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(rule.match == ReplyMatch.ANY, { rule = rule.copy(match = ReplyMatch.ANY) }, { Text("Any message") })
                    FilterChip(rule.match == ReplyMatch.CONTAINS, { rule = rule.copy(match = ReplyMatch.CONTAINS) }, { Text("Contains") })
                    FilterChip(rule.match == ReplyMatch.REGEX, { rule = rule.copy(match = ReplyMatch.REGEX) }, { Text("Regex") })
                }
                if (rule.match != ReplyMatch.ANY) {
                    OutlinedTextField(patternText, { patternText = it }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 6,
                        label = { Text(if (rule.match == ReplyMatch.REGEX) "Regular expressions (one per line)" else "Text to look for (one per line)") },
                        isError = patternError != null,
                        supportingText = {
                            Text(patternError ?: if (rule.match == ReplyMatch.CONTAINS) "Any line matches; ignores case, whole words at the ends"
                                else "Any line matches; use (?<name>…) groups in the reply")
                        })
                }
            }

            OutlinedTextField(rule.reply, { rule = rule.copy(reply = it) }, Modifier.fillMaxWidth(), minLines = 2, maxLines = 6,
                label = { Text("Reply") },
                supportingText = { Text("\$1 or \${name}: regex groups. {sender}, {first}: who wrote.") })

            Section("Delay") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DELAYS.forEach { d ->
                        FilterChip(!customDelay && rule.delayMin == d, { customDelay = false; rule = rule.copy(delayMin = d) },
                            { Text(if (d == 0) "Immediately" else "$d min") })
                    }
                    FilterChip(customDelay, { customDelay = true }, { Text("Custom") })
                }
                if (customDelay) OutlinedTextField(
                    rule.delayMin.toString(), { v -> v.filter { it.isDigit() }.take(4).toIntOrNull()?.let { rule = rule.copy(delayMin = it) } },
                    Modifier.fillMaxWidth(), label = { Text("Minutes") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }

            Section("At most once per person") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ONCE.forEach { (m, label) -> FilterChip(rule.oncePerSenderMin == m, { rule = rule.copy(oncePerSenderMin = m) }, { Text(label) }) }
                    if (ONCE.none { it.first == rule.oncePerSenderMin })
                        FilterChip(true, {}, { Text(minutesLabel(rule.oncePerSenderMin)) })
                }
            }

            SwitchRow("Limit to 3 replies per person per hour",
                if (rule.capRate) "Stops two auto-responders from answering each other forever"
                else "Off: every matching message is answered, however many arrive (for pagers)",
                rule.capRate) { rule = rule.copy(rateCap = it) }

            if (rule.source == ReplySource.CHAT) {
                SwitchRow("Answer in group chats", null, rule.groups) { rule = rule.copy(groups = it) }
                if (rule.delayMin > 0) SwitchRow("Skip if read first", "Drop the reply if you open or answer the conversation before the delay ends",
                    rule.skipIfRead) { rule = rule.copy(skipIfRead = it) }
            }

            Section("Notification") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(rule.notify == ReplyNotify.QUIET, { rule = rule.copy(notify = ReplyNotify.QUIET) }, { Text("Quiet") })
                    FilterChip(rule.notify == ReplyNotify.OFF, { rule = rule.copy(notify = ReplyNotify.OFF) }, { Text("Off") })
                }
                Text("Failures always notify.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            Text(if (advanced) "Advanced ▾" else "Advanced ▸", Modifier.clickable { advanced = !advanced }.padding(vertical = 4.dp),
                style = MaterialTheme.typography.titleSmall)
            if (advanced) {
                OutlinedTextField(rule.notifyTitle, { rule = rule.copy(notifyTitle = it) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Notification title") }, placeholder = { Text("Replied to {sender}") },
                    supportingText = { Text("Same placeholders, plus {reply}") })
                OutlinedTextField(rule.dedupeKey, { rule = rule.copy(dedupeKey = it) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Same-message key") }, placeholder = { Text("blank = the whole text") },
                    supportingText = { Text("A message with a key already answered is skipped") })
                OutlinedTextField(rule.clearOn, { rule = rule.copy(clearOn = it) }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Clear conversation on (regex)") }, isError = clearError != null,
                    supportingText = { Text(clearError ?: "When a message like this arrives from someone you answered, remove the conversation's notification if every message in it was answered or matches this") })
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Test (nothing is sent)", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(testMsg, { testMsg = it }, Modifier.fillMaxWidth(), label = { Text("Incoming message") }, minLines = 1, maxLines = 4)
                    OutlinedTextField(testSender, { testSender = it }, Modifier.fillMaxWidth(), label = { Text("Sender (optional)") }, singleLine = true)
                    if (testMsg.isNotBlank()) {
                        val (ok, why) = ReplyMatcher.test(full, testMsg, testSender)
                        Text(why, style = MaterialTheme.typography.labelLarge, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}
