@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.trydent.denotify.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.denotify.core.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

fun newReplyId() = "p" + java.util.UUID.randomUUID().toString().take(8)

fun minutesLabel(min: Int): String = when {
    min % 1440 == 0 -> (min / 1440).let { "$it day${if (it == 1) "" else "s"}" }
    min % 60 == 0 -> (min / 60).let { "$it hour${if (it == 1) "" else "s"}" }
    else -> "$min minute${if (min == 1) "" else "s"}"
}

fun oncePhrase(min: Int) = when (min) {
    0 -> "to every message"
    60 -> "at most once an hour per person"
    1440 -> "at most once a day per person"
    10080 -> "at most once a week per person"
    else -> "at most once every ${minutesLabel(min)} per person"
}

/** The rule as a sentence; the parts in [bold] are the ones that say something. */
@Composable
private fun ReplySentence(r: ReplyRule) {
    val ctx = LocalContext.current
    fun join(l: List<String>) = l.joinToString(" or ")
    val who = if (r.from.none { it.isNotBlank() }) "anyone" else join(r.from.filter { it.isNotBlank() })
    val where = if (r.source == ReplySource.SMS) null
        else if (r.apps.isEmpty()) "any app" else join(r.apps.map { AppCache.label(ctx, it) })
    val text = when (r.match) {
        ReplyMatch.ANY -> "any text"
        else -> (if (r.match == ReplyMatch.CONTAINS) "contains " else "matches ") + join(r.patterns.map { if (r.match == ReplyMatch.REGEX && it.length > 32) "a pattern" else "“$it”" }).ifEmpty { "…" }
    }
    val hl = SpanStyle(fontWeight = FontWeight.Medium, background = MaterialTheme.colorScheme.primaryContainer,
        color = MaterialTheme.colorScheme.onPrimaryContainer)
    Text(buildAnnotatedString {
        fun b(s: String) = withStyle(hl) { append(s) }
        append("When "); b(who)
        append(if (r.source == ReplySource.SMS) " texts you" else " messages you")
        if (where != null) { append(" in "); b(where) }
        append(" with text that "); b(text)
        append(", reply "); b("“${r.reply}”")
        if (r.delayMin > 0) { append(" after "); b(minutesLabel(r.delayMin)) }
        append(if (r.delayMin > 0) ", " else " ")
        append(oncePhrase(r.oncePerSenderMin)); append(".")
    }, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun RepliesScreen(pad: PaddingValues, onEdit: (ReplyRule) -> Unit) {
    val replies by RuleStore.replies.collectAsStateWithLifecycle()
    LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (replies.isEmpty()) item { Text("No replies yet. Tap New reply to answer messages automatically.", Modifier.padding(16.dp)) }
        items(replies, key = { it.id }) { r -> ReplyCard(r, onEdit) }
    }
}

@Composable
private fun ReplyCard(r: ReplyRule, onEdit: (ReplyRule) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().clickable { onEdit(r) }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp, 12.dp, 8.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.name.ifBlank { "Reply" }, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Switch(r.enabled, { v -> RuleStore.updateReplies { l -> l.map { if (it.id == r.id) it.copy(enabled = v) else it } } })
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Edit") }, { menu = false; onEdit(r) })
                        DropdownMenuItem({ Text("Duplicate") }, {
                            menu = false
                            RuleStore.updateReplies { l -> l + r.copy(id = newReplyId(), name = r.name + " copy", hits = 0, lastHitAt = 0) }
                        })
                        DropdownMenuItem({ Text("Delete") }, { menu = false; RuleStore.updateReplies { l -> l.filter { it.id != r.id } } })
                    }
                }
            }
            Box(Modifier.padding(end = 8.dp)) { ReplySentence(r) }
            Text(
                if (r.hits == 0) "Never replied" else "Replied ${r.hits} time${if (r.hits == 1) "" else "s"}, last " +
                    SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(r.lastHitAt)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun ReplyPresetDialog(onPick: (ReplyRule) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New reply") },
        text = {
            Column {
                ReplyPresets.all.forEach { (label, make) ->
                    Text(label, Modifier.fillMaxWidth().clickable { onPick(make(newReplyId())) }.padding(vertical = 12.dp),
                        style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
