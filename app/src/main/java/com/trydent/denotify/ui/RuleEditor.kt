@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.trydent.denotify.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.denotify.DeNotifyListener
import com.trydent.denotify.LiveItem
import com.trydent.denotify.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

fun actionLabel(a: Action) = when (a) { Action.HIDE -> "hide"; Action.DISMISS -> "dismiss"; Action.COPY_CODE -> "copy the code"; Action.COOLDOWN -> "stay quiet" }
fun fieldLabel(f: Field) = when (f) { Field.TITLE -> "title"; Field.BODY -> "text"; Field.ANY -> "title or text" }

/** Each kind of token gets its own colour so a rule reads at a glance: apps, what's matched, and what happens. */
@Composable
fun tokenColors(key: String, action: Action): Pair<Color, Color> {
    val c = MaterialTheme.colorScheme
    return when (key) {
        "apps" -> c.secondaryContainer to c.onSecondaryContainer
        "field", "mode" -> c.surfaceContainerHighest to c.onSurface
        "text" -> c.primaryContainer to c.onPrimaryContainer
        else -> when (action) { // action and duration
            Action.HIDE, Action.DISMISS -> c.errorContainer to c.onErrorContainer
            Action.COPY_CODE, Action.COOLDOWN -> c.tertiaryContainer to c.onTertiaryContainer
        }
    }
}

/**
 * BuzzKill-style sentence: tappable highlighted tokens that each edit one part of the rule.
 * [large] = the editor's roomy version: full-size buttons with an outline and an edit icon.
 */
@Composable
fun RuleSentence(rule: Rule, large: Boolean = false, onChange: (Rule) -> Unit) {
    val ctx = LocalContext.current
    var dialog by remember { mutableStateOf<String?>(null) }
    val noPatterns = rule.patterns.isEmpty()

    val textStyle = if (large) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.bodyMedium

    @Composable fun W(s: String) = Text(s, style = textStyle, modifier = Modifier.padding(vertical = 2.dp))
    @Composable fun T(s: String, key: String, pkg: String? = null) {
        val (bg, fg) = tokenColors(key, rule.action)
        if (large) {
            Surface(
                onClick = { dialog = key },
                shape = MaterialTheme.shapes.small,
                color = bg,
                contentColor = fg,
                border = BorderStroke(1.dp, fg.copy(alpha = 0.4f)),
            ) {
                Row(Modifier.heightIn(min = 48.dp).padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pkg != null) AppIcon(pkg, 24.dp)
                    Text(s, Modifier.weight(1f, fill = false), style = textStyle.copy(fontWeight = FontWeight.Medium))
                    if (key == "text") Icon(Icons.Filled.Edit, null, Modifier.size(18.dp))
                    else Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(24.dp))
                }
            }
            return
        }
        Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = bg,
            contentColor = fg,
            modifier = Modifier.clickable { dialog = key },
        ) {
            Row(Modifier.padding(start = if (pkg != null) 3.dp else 6.dp, end = 6.dp, top = 1.dp, bottom = 1.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (pkg != null) AppIcon(pkg, 16.dp)
                Text(s, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
            }
        }
    }

    // Each app and each pattern is its own token, joined by plain "or" words.
    // A trailing comma is glued to the token before it so it never wraps onto its own line.
    @Composable fun Glued(content: @Composable () -> Unit) =
        Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f, fill = false)) { content() }; W(",") }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(if (large) 10.dp else 5.dp),
        verticalArrangement = Arrangement.spacedBy(if (large) 14.dp else 4.dp),
        itemVerticalAlignment = if (large) Alignment.CenterVertically else Alignment.Top,
    ) {
        W("When")
        if (rule.packages.isEmpty()) T("any app", "apps")
        else rule.packages.forEachIndexed { i, p ->
            if (i > 0) W("or")
            T(AppCache.label(ctx, p), "apps", p)
        }
        W("posts a notification")
        if (noPatterns && rule.action == Action.COOLDOWN) {
            W("in a conversation that just alerted,")
        } else if (noPatterns && rule.action == Action.COPY_CODE) {
            W("containing a verification code,")
        } else {
            W("whose"); T(fieldLabel(rule.field), "field")
            T(if (rule.mode == Mode.CONTAINS) "contains" else "matches", "mode")
            if (noPatterns) Glued { T(if (large) "add text" else "…", "text") }
            else rule.patterns.forEachIndexed { i, pat ->
                if (i > 0) W("or")
                if (i == rule.patterns.lastIndex) Glued { T("“$pat”", "text") } else T("“$pat”", "text")
            }
        }
        T(actionLabel(rule.action), "action")
        when (rule.action) {
            Action.COPY_CODE -> W("(and keep it).")
            Action.COOLDOWN -> { W("for"); T(durationLabel(rule.cooldownSec), "duration"); W("after each alert.") }
            else -> W("it.")
        }
    }

    when (dialog) {
        "apps" -> AppPickerDialog(rule.packages, { dialog = null }) { onChange(rule.copy(packages = it)); dialog = null }
        "field" -> FieldDialog(rule.field, { dialog = null }) { onChange(rule.copy(field = it)); dialog = null }
        "mode" -> ModeDialog(rule.mode, { dialog = null }) { onChange(rule.copy(mode = it)); dialog = null }
        "text" -> if (rule.mode == Mode.REGEX) RegexDialog(rule, { dialog = null }) { onChange(rule.copy(patterns = it)); dialog = null }
        else PatternsDialog(rule, { dialog = null }) { onChange(rule.copy(patterns = it)); dialog = null }
        "action" -> ActionDialog(rule.action, { dialog = null }) { onChange(rule.copy(action = it)); dialog = null }
        "duration" -> DurationDialog(rule.cooldownSec, { dialog = null }) { onChange(rule.copy(cooldownSec = it)); dialog = null }
    }
}

/** Where to look: the notification's title, its text, or both. */
@Composable
private fun FieldDialog(cur: Field, onDismiss: () -> Unit, onOk: (Field) -> Unit) =
    ChoiceDialog("Where to look", cur, listOf(
        Field.TITLE to ("Title" to "Only the notification's title"),
        Field.BODY to ("Text" to "Only the text below the title"),
        Field.ANY to ("Title or text" to "Either one"),
    ), onDismiss, onOk)

/** How to compare it with the rule's text. */
@Composable
private fun ModeDialog(cur: Mode, onDismiss: () -> Unit, onOk: (Mode) -> Unit) =
    ChoiceDialog("How to match", cur, listOf(
        Mode.CONTAINS to ("Contains" to "Your text appears anywhere in it. Ignores upper and lower case."),
        Mode.REGEX to ("Matches a pattern" to "For text that varies, like numbers. Uses regular expressions; the text button then opens a helper with a tester."),
    ), onDismiss, onOk)

/** Pick one: tapping a row chooses it and closes. */
@Composable
private fun <T> ChoiceDialog(title: String, cur: T, options: List<Pair<T, Pair<String, String>>>, onDismiss: () -> Unit, onOk: (T) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (v, label) ->
                    Row(Modifier.fillMaxWidth().clickable { onOk(v) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(cur == v, { onOk(v) })
                        Column {
                            Text(label.first, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                            Text(label.second, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PatternsDialog(rule: Rule, onDismiss: () -> Unit, onOk: (List<String>) -> Unit) {
    var text by remember { mutableStateOf(rule.patterns.joinToString("\n")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Text to match") },
        text = {
            Column {
                Text("One per line. The rule fires if any line matches.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 8)
            }
        },
        confirmButton = { TextButton({ onOk(text.lines().map { it.trim() }.filter { it.isNotEmpty() }) }) { Text("OK") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

fun durationLabel(sec: Int) = if (sec < 60) "$sec seconds" else (sec / 60).let { "$it minute${if (it == 1) "" else "s"}" }

@Composable
private fun DurationDialog(cur: Int, onDismiss: () -> Unit, onOk: (Int) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Stay quiet for") },
        text = {
            Column {
                listOf(30, 60, 120, 300, 600, 1800).forEach { s ->
                    Row(Modifier.fillMaxWidth().clickable { onOk(s) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(cur == s, { onOk(s) }); Text(durationLabel(s))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ActionDialog(cur: Action, onDismiss: () -> Unit, onOk: (Action) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Action") },
        text = {
            Column {
                listOf(
                    Action.HIDE to "Hide: remove it from the shade (snoozes ongoing ones)",
                    Action.DISMISS to "Dismiss: same, shown as dismiss",
                    Action.COPY_CODE to "Copy code: copy a 2FA code, keep the notification",
                    Action.COOLDOWN to "Cooldown: after a conversation alerts, later messages in it stay silent for a while",
                ).forEach { (a, d) ->
                    Row(Modifier.fillMaxWidth().clickable { onOk(a) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(cur == a, { onOk(a) }); Text(d, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun AppPickerDialog(selected: List<String>, onDismiss: () -> Unit, onOk: (List<String>) -> Unit) {
    val ctx = LocalContext.current
    val apps by produceState<List<AppInfo>>(emptyList()) { value = withContext(Dispatchers.IO) { AppCache.loadAll(ctx) } }
    var sel by remember { mutableStateOf(selected.toSet()) }
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(false) }
    val known = apps.map { it.pkg }.toSet()
    val shown = (apps.filter { showSystem || !it.system || it.pkg in selected } +
        selected.filter { it !in known }.map { AppInfo(it, it, false, false) })
        .filter { query.isBlank() || it.label.contains(query, true) || it.pkg.contains(query, true) }
        .sortedWith(compareByDescending<AppInfo> { it.pkg in sel }.thenBy { it.label.lowercase() })

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.systemBarsPadding()) {
                TopAppBar(
                    title = { Text("Apps (${if (sel.isEmpty()) "any" else sel.size.toString()})") },
                    navigationIcon = { IconButton(onDismiss) { Icon(Icons.Filled.Close, "Close") } },
                    actions = { TextButton({ onOk(sel.toList()) }) { Text("Done") } },
                )
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    placeholder = { Text("Search apps") }, singleLine = true)
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Show system apps", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(showSystem, { showSystem = it })
                }
                if (apps.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyColumn(Modifier.weight(1f)) {
                    items(shown, key = { it.pkg }) { a ->
                        Row(
                            Modifier.fillMaxWidth().clickable { sel = if (a.pkg in sel) sel - a.pkg else sel + a.pkg }
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AppIcon(a.pkg)
                            Column(Modifier.weight(1f)) {
                                Text(a.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(a.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Checkbox(a.pkg in sel, null)
                        }
                    }
                }
            }
        }
    }
}

/** Live-match preview shared by the full editor and the "new rule from this" sheet. */
@Composable
fun MatchPreview(rule: Rule, source: LiveItem?) {
    val live by DeNotifyListener.live.collectAsStateWithLifecycle()
    val all = live.active + live.snoozed
    val ownMatch = source?.let { RuleMatcher.matches(rule, it.pkg, NotifText(it.title, it.body, it.shortBody)) }
    val others = all.filter { it.key != source?.key && RuleMatcher.matches(rule, it.pkg, NotifText(it.title, it.body, it.shortBody)) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (ownMatch != null) {
            Text(
                if (ownMatch) "Matches this notification ✓" else "Doesn't match this notification ✗",
                color = if (ownMatch) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (!live.connected) {
            Text("Live preview unavailable: notification access is off.", style = MaterialTheme.typography.bodySmall)
        } else {
            Text(
                (if (source != null) "Also matches ${others.size} other" else "Matches ${others.size}") + " active notification" +
                    (if (others.size == 1) "" else "s"),
                style = MaterialTheme.typography.bodyMedium,
            )
            others.take(5).forEach {
                Text("• ${AppCache.label(LocalContext.current, it.pkg)}: ${it.title}", style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun RuleEditorScreen(initial: Rule, isNew: Boolean, onClose: () -> Unit) {
    var rule by remember { mutableStateOf(initial) }
    BackHandler(onBack = onClose)
    DisposableEffect(Unit) {
        DeNotifyListener.setLiveVisible(true)
        onDispose { DeNotifyListener.setLiveVisible(false) }
    }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (isNew) "New rule" else "Edit rule") },
            navigationIcon = { IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                TextButton(onClick = {
                    RuleStore.updateRules { list ->
                        if (list.any { it.id == rule.id }) list.map { if (it.id == rule.id) rule else it } else list + rule
                    }
                    DeNotifyListener.instance?.applyToActive()
                    onClose()
                }) { Icon(Icons.Filled.Check, null); Spacer(Modifier.width(4.dp)); Text("Save") }
            },
        )
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)) {
            OutlinedTextField(rule.name.orEmpty(), { rule = rule.copy(name = it.ifBlank { null }) }, Modifier.fillMaxWidth(),
                label = { Text("Name (optional)") }, singleLine = true)
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("Tap a highlighted part to change it", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    RuleSentence(rule, large = true) { rule = it }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Live check", style = MaterialTheme.typography.titleMedium)
                MatchPreview(rule, null)
            }
        }
    }
}
