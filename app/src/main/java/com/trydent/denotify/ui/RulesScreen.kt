@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.trydent.denotify.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.denotify.core.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RulesScreen(pad: PaddingValues, onEdit: (Rule) -> Unit) {
    val rules by RuleStore.rules.collectAsStateWithLifecycle()
    LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (rules.isEmpty()) item { Text("No rules yet. Tap New rule, or tap a notification on the Live tab.", Modifier.padding(16.dp)) }
        items(rules, key = { it.id }) { r -> RuleCard(r, onEdit) }
    }
}

@Composable
private fun RuleCard(r: Rule, onEdit: (Rule) -> Unit) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val missing = r.packages.filter { !AppCache.installed(ctx, it) && it != "android" }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp, 12.dp, 8.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RuleIcons(r.packages)
                Spacer(Modifier.width(12.dp))
                Text(r.name ?: "Rule", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Switch(r.enabled, { v -> RuleStore.updateRules { l -> l.map { if (it.id == r.id) it.copy(enabled = v) else it } } })
                Box {
                    IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Edit") }, { menu = false; onEdit(r) })
                        DropdownMenuItem({ Text("Duplicate") }, {
                            menu = false
                            RuleStore.updateRules { l ->
                                l + r.copy(id = "r" + java.util.UUID.randomUUID().toString().take(8), name = (r.name ?: "Rule") + " copy", hits = 0, lastHitAt = 0)
                            }
                        })
                        DropdownMenuItem({ Text("Delete") }, { menu = false; RuleStore.updateRules { l -> l.filter { it.id != r.id } } })
                    }
                }
            }
            Box(Modifier.padding(end = 8.dp)) {
                RuleSentence(r) { upd -> RuleStore.updateRules { l -> l.map { if (it.id == r.id) upd else it } } }
            }
            FlowRow(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
                Text(
                    if (r.hits == 0) "Never fired" else "Fired ${r.hits} time${if (r.hits == 1) "" else "s"}, last " +
                        SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(r.lastHitAt)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (missing.isNotEmpty()) AssistChip({}, { Text("not installed: ${missing.size}") },
                    leadingIcon = { Icon(Icons.Filled.Warning, null, Modifier.size(16.dp)) })
            }
        }
    }
}

/** Up to three overlapping app icons for the rule's apps; a neutral badge when it applies to any app. */
@Composable
private fun RuleIcons(pkgs: List<String>) {
    if (pkgs.isEmpty()) {
        Surface(Modifier.size(32.dp), shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Apps, null, Modifier.size(20.dp)) }
        }
        return
    }
    val shown = pkgs.take(3)
    Box(Modifier.width(32.dp + 14.dp * (shown.size - 1)).height(32.dp)) {
        shown.forEachIndexed { i, p ->
            Box(Modifier.offset(x = 14.dp * i)) { AppIcon(p, 32.dp) }
        }
    }
}
