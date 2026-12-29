@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.trydent.denotify.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.denotify.DeNotifyListener
import com.trydent.denotify.LiveItem
import com.trydent.denotify.core.*

/** Exactly the text the rule would search in this notification. */
private fun sampleOf(f: Field, i: LiveItem) = when (f) { Field.TITLE -> i.title; Field.BODY -> i.body; Field.ANY -> i.title + "\n" + i.body }

/** Full-page pattern editor for regex rules: building blocks, a pattern made from a real notification, and a live tester. */
@Composable
fun RegexDialog(rule: Rule, onDismiss: () -> Unit, onOk: (List<String>) -> Unit) {
    val ctx = LocalContext.current
    val live by DeNotifyListener.live.collectAsStateWithLifecycle()
    val candidates = (live.active + live.snoozed).filter { (rule.packages.isEmpty() || it.pkg in rule.packages) && sampleOf(rule.field, it).isNotBlank() }
    var text by remember { mutableStateOf(rule.patterns.joinToString("\n").let { TextFieldValue(it, TextRange(it.length)) }) }
    var sample by remember { mutableStateOf("") }
    var pickNotif by remember { mutableStateOf(false) }
    var pickLine by remember { mutableStateOf(false) }

    val patterns = RegexHelp.patterns(text.text)
    val problems = patterns.mapNotNull { p -> RegexHelp.problem(p)?.let { p to it } }
    val hits = remember(patterns, sample) { RegexHelp.highlights(patterns, sample) }
    val sampleLines = sample.lines().map { it.trim() }.filter { it.isNotEmpty() }

    fun insert(code: String) {
        val a = text.selection.min; val b = text.selection.max
        text = TextFieldValue(text.text.replaceRange(a, b, code), TextRange(a + code.length))
    }
    fun addPattern(line: String) {
        val t = (RegexHelp.patterns(text.text) + RegexHelp.fromExample(line)).distinct().joinToString("\n")
        text = TextFieldValue(t, TextRange(t.length))
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        // The dialog has its own window, which doesn't pick up the app's dark status bar icons.
        val view = LocalView.current
        val lightBars = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let {
                WindowCompat.getInsetsController(it, view).run { isAppearanceLightStatusBars = lightBars; isAppearanceLightNavigationBars = lightBars }
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                TopAppBar(
                    title = { Text("Pattern") },
                    navigationIcon = { IconButton(onDismiss) { Icon(Icons.Filled.Close, "Close") } },
                    actions = { TextButton({ onOk(patterns) }, enabled = problems.isEmpty()) { Text("Done") } },
                    windowInsets = WindowInsets(0),
                )
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text("Pattern (one per line, any can match)") },
                            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                            isError = problems.isNotEmpty(), minLines = 2, maxLines = 6)
                        problems.forEach { (p, why) ->
                            Text("“$p” can't be used: $why", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        }
                        patterns.filter { RegexHelp.matchesEverything(it) }.forEach {
                            Text("“$it” matches every notification. Add some words to narrow it down.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Building blocks", style = MaterialTheme.typography.titleMedium)
                        Text("Ordinary words match themselves. Tap a block to add it at the cursor.", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            RegexHelp.blocks.forEach { b ->
                                AssistChip({ insert(b.code) }, {
                                    Text(b.label)
                                    Spacer(Modifier.width(8.dp))
                                    Text(b.code, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.primary)
                                })
                            }
                        }
                        Text("“Optional” applies to the character just before it. To match a symbol such as . ? ( or + itself, put \\ in front of it.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Try it", style = MaterialTheme.typography.titleMedium)
                        val mark = SpanStyle(background = MaterialTheme.colorScheme.primaryContainer, color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold)
                        OutlinedTextField(sample, { sample = it }, Modifier.fillMaxWidth(), label = { Text("Example ${fieldLabel(rule.field)}") },
                            placeholder = { Text("Type or paste one, or pick a notification") }, minLines = 2, maxLines = 8,
                            visualTransformation = { t ->
                                TransformedText(buildAnnotatedString {
                                    append(t.text)
                                    hits.forEach { if (it.last < t.text.length) addStyle(mark, it.first, it.last + 1) }
                                }, OffsetMapping.Identity)
                            })
                        if (sample.isNotBlank() && patterns.isNotEmpty()) {
                            val ok = patterns.any { RegexHelp.compile(it).getOrNull()?.containsMatchIn(sample) == true }
                            Text(if (ok) "Matches ✓" else "Doesn't match ✗", style = MaterialTheme.typography.labelLarge,
                                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box {
                                OutlinedButton({ pickNotif = true }, enabled = candidates.isNotEmpty()) { Text("Pick a notification") }
                                DropdownMenu(pickNotif, { pickNotif = false }) {
                                    candidates.forEach { i ->
                                        DropdownMenuItem({
                                            Column {
                                                Text(i.title.ifBlank { i.body }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(AppCache.label(ctx, i.pkg), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                            }
                                        }, { sample = sampleOf(rule.field, i).trim(); pickNotif = false }, leadingIcon = { AppIcon(i.pkg, 24.dp) })
                                    }
                                }
                            }
                            Box {
                                FilledTonalButton({ if (sampleLines.size == 1) addPattern(sampleLines[0]) else pickLine = true },
                                    enabled = sampleLines.isNotEmpty()) { Text("Make a pattern from it") }
                                DropdownMenu(pickLine, { pickLine = false }) {
                                    Text("Which line?", Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge)
                                    sampleLines.take(12).forEach { l ->
                                        DropdownMenuItem({ Text(l, maxLines = 2, overflow = TextOverflow.Ellipsis) }, { addPattern(l); pickLine = false })
                                    }
                                }
                            }
                        }
                        Text("“Make a pattern” keeps the words and lets the numbers be anything.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Live check", style = MaterialTheme.typography.titleMedium)
                        if (patterns.isEmpty()) Text("Add a pattern to see what it catches.", style = MaterialTheme.typography.bodyMedium)
                        else MatchPreview(rule.copy(patterns = patterns, enabled = true), null)
                    }
                }
            }
        }
    }
}
