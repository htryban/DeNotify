@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.trydent.denotify.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.denotify.DeNotifyListener
import com.trydent.denotify.LiveItem
import com.trydent.denotify.core.*
import java.util.UUID

@Composable
fun LiveScreen(pad: PaddingValues) {
    val ctx = LocalContext.current
    val live by DeNotifyListener.live.collectAsStateWithLifecycle()
    val rules by RuleStore.rules.collectAsStateWithLifecycle()
    var picked by remember { mutableStateOf<LiveItem?>(null) }

    DisposableEffect(Unit) {
        DeNotifyListener.setLiveVisible(true)
        onDispose { DeNotifyListener.setLiveVisible(false) }
    }

    // Which rule would act on each item. Rules that hide things win over copy-code for the label.
    fun caughtBy(i: LiveItem): String? {
        val t = NotifText(i.title, i.body, i.shortBody)
        val r = rules.filter { RuleMatcher.wouldFire(it, i.pkg, t) }.minByOrNull { when (it.action) { Action.COPY_CODE -> 1; Action.COOLDOWN -> 2; else -> 0 } }
        return r?.let { it.name ?: it.patterns.firstOrNull() ?: "rule" }
    }

    if (!live.connected) {
        Box(Modifier.padding(pad).fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("Notification access is off or the listener is not connected. Enable it in Settings.")
        }
        return
    }

    val groups = live.active.groupBy { it.pkg }
    LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (groups.isEmpty()) item { Text("No active notifications.", Modifier.padding(16.dp)) }
        groups.forEach { (pkg, list) ->
            item(key = "h$pkg") {
                Row(Modifier.padding(top = 8.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppIcon(pkg, 24.dp)
                    Text(AppCache.label(ctx, pkg), style = MaterialTheme.typography.titleSmall)
                }
            }
            items(list, key = { it.key }) { NotifCard(it, caughtBy(it), null) { picked = it } }
        }
        if (live.snoozed.isNotEmpty()) {
            item(key = "hh") { Text("Hidden by DeNotify", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp, start = 4.dp)) }
            items(live.snoozed, key = { "s" + it.key }) { i ->
                NotifCard(i, caughtBy(i), { DeNotifyListener.instance?.unhide(i.key) }) { picked = i }
            }
        }
    }

    picked?.let { NewRuleSheet(it) { picked = null } }
}

@Composable
private fun NotifCard(i: LiveItem, caught: String?, onUnhide: (() -> Unit)?, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (onUnhide != null) Text(AppCache.label(ctx, i.pkg), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            if (i.title.isNotBlank()) Text(i.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (i.body.isNotBlank()) Text(i.body, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (i.ongoing) AssistChip({}, { Text("ongoing") })
                if (i.silent) AssistChip({}, { Text("silent") })
                if (i.channel.isNotBlank()) AssistChip({}, { Text(i.channel, maxLines = 1) })
            }
            if (caught != null) Text("Caught by: $caught", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
            if (onUnhide != null) TextButton(onUnhide) { Text("Unhide") }
        }
    }
}

/** One part of the notification a rule is being made from; [used] = the rule looks at this part. */
@Composable
private fun NotifPart(label: String, value: String, used: Boolean) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium,
            color = if (used) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value.trim().ifEmpty { "(empty)" }, style = MaterialTheme.typography.bodyMedium, maxLines = 8, overflow = TextOverflow.Ellipsis,
            color = if (used && value.isNotBlank()) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun NewRuleSheet(item: LiveItem, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val hasTitle = item.title.isNotBlank()
    val hasBody = item.body.isNotBlank()
    var field by remember { mutableStateOf(if (hasTitle) Field.TITLE else if (hasBody) Field.BODY else Field.ANY) }
    var action by remember { mutableStateOf(Action.HIDE) }
    var text by remember { mutableStateOf(item.title.ifBlank { item.body }.trim()) }
    val rule = Rule(
        id = "r" + UUID.randomUUID().toString().take(8), packages = listOf(item.pkg), field = field,
        patterns = if ((action == Action.COPY_CODE || action == Action.COOLDOWN) && text.isBlank()) emptyList() else listOf(text.trim()).filter { it.isNotEmpty() },
        action = action,
    )
    // Picking a part fills in that part's own text, so the rule matches this notification by default.
    fun pick(f: Field) {
        if (f == field) return
        field = f
        when (f) {
            Field.TITLE -> text = item.title.trim()
            Field.BODY -> text = item.body.trim()
            Field.ANY -> {} // whatever matched the title or the text still matches here
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("New rule from this", style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppIcon(item.pkg, 24.dp); Text(AppCache.label(ctx, item.pkg))
            }
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    NotifPart("Title", item.title, field != Field.BODY)
                    NotifPart("Text", item.body, field != Field.TITLE)
                }
            }
            Text("Match in", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field.entries.forEach {
                    FilterChip(field == it, { pick(it) }, { Text(fieldLabel(it).replaceFirstChar { c -> c.uppercase() }) },
                        enabled = when (it) { Field.TITLE -> hasTitle; Field.BODY -> hasBody; Field.ANY -> true })
                }
            }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(fieldLabel(field).replaceFirstChar { c -> c.uppercase() } + " contains (edit down to the part that matters)") }, minLines = 1, maxLines = 4)
            Text("Action", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(Action.HIDE to "Hide", Action.DISMISS to "Dismiss", Action.COPY_CODE to "Copy code", Action.COOLDOWN to "Cooldown").forEach { (a, l) ->
                    FilterChip(action == a, { action = a }, { Text(l) })
                }
            }
            MatchPreview(rule, item)
            Button(
                onClick = {
                    RuleStore.updateRules { it + rule }
                    DeNotifyListener.instance?.applyToActive()
                    onDismiss()
                },
                enabled = text.isNotBlank() || action == Action.COPY_CODE || action == Action.COOLDOWN,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save rule") }
        }
    }
}
