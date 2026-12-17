package com.trydent.denotify.ui

import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.denotify.BuildConfig
import com.trydent.denotify.update.CheckPhase
import com.trydent.denotify.update.InstallPhase
import com.trydent.denotify.update.UpdateOffer
import com.trydent.denotify.update.Updater

/** "DeNotify 0.4 · 9.1 MB · Dec 3". */
fun UpdateOffer.summary(ctx: android.content.Context, withName: Boolean = true): String = buildList {
    if (withName) add("DeNotify $version")
    if (this@summary.size > 0) add(Formatter.formatShortFileSize(ctx, this@summary.size))
    if (published > 0) add(DateUtils.formatDateTime(ctx, published, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH))
}.joinToString(" · ")

/** "Downloading… 3.1 MB of 9.1 MB". */
fun downloadingText(ctx: android.content.Context, done: Long, total: Long): String =
    if (total <= 0) "Downloading… ${Formatter.formatShortFileSize(ctx, done)}"
    else "Downloading… ${Formatter.formatShortFileSize(ctx, done)} of ${Formatter.formatShortFileSize(ctx, total)}"

/** Release notes are Markdown; without a renderer, drop the markup that would show as clutter. */
private fun plainNotes(md: String): String = md.lines().joinToString("\n") { line ->
    line.replace(Regex("^#{1,6}\\s+"), "").replace(Regex("^\\s*[-*]\\s+"), "• ")
        .replace("**", "").replace("__", "").replace(Regex("`([^`]*)`"), "$1")
        .replace(Regex("\\[([^]]+)]\\(([^)]+)\\)"), "$1")
}.trim()

/**
 * The top bar's update pill. Shown while a newer, not skipped version is known; it follows the
 * download and install. Tapping it opens [UpdateSheet].
 */
@Composable
fun UpdatePill(onUpdated: (String) -> Unit) {
    val st by Updater.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        Updater.onResume()
        Updater.checkIfDue()
        Updater.consumeJustUpdated()?.let(onUpdated)
        onPauseOrDispose { }
    }
    val offer = st.bannerOffer
    // Keeps the pill's content while it animates out.
    val last = remember { arrayOfNulls<UpdateOffer>(1) }
    if (offer != null) last[0] = offer
    var open by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(offer == null) { if (offer == null) open = false }

    AnimatedVisibility(
        visible = offer != null,
        enter = fadeIn() + scaleIn(initialScale = 0.8f),
        exit = fadeOut() + scaleOut(targetScale = 0.8f),
    ) {
        val o = offer ?: last[0] ?: return@AnimatedVisibility
        val phase = st.install
        val failed = phase is InstallPhase.Failed
        val fg = if (failed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer
        Surface(
            onClick = { open = true },
            shape = CircleShape,
            color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = fg,
            modifier = Modifier.padding(end = 4.dp).heightIn(min = 36.dp),
        ) {
            Row(Modifier.padding(start = 10.dp, end = 14.dp).heightIn(min = 36.dp).animateContentSize(), verticalAlignment = Alignment.CenterVertically) {
                val ring = Modifier.size(18.dp)
                when {
                    phase is InstallPhase.Downloading && phase.total > 0 -> CircularProgressIndicator(
                        progress = { (phase.done.toFloat() / phase.total).coerceIn(0f, 1f) },
                        modifier = ring, color = fg, trackColor = fg.copy(alpha = 0.24f), strokeWidth = 2.5.dp,
                    )
                    phase is InstallPhase.Downloading || phase == InstallPhase.Verifying || phase == InstallPhase.Installing ->
                        CircularProgressIndicator(ring, color = fg, strokeWidth = 2.5.dp)
                    failed -> Icon(Icons.Filled.ErrorOutline, null, ring)
                    else -> Icon(Icons.Filled.SystemUpdate, null, ring)
                }
                Spacer(Modifier.width(8.dp))
                Text(pillText(o, phase), style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }

    if (open) last[0]?.let { UpdateSheet(it, onDismiss = { open = false }) }
}

private fun pillText(o: UpdateOffer, phase: InstallPhase): String = when (phase) {
    InstallPhase.Idle -> "Update to ${o.version}"
    InstallPhase.NeedsPermission -> "Allow updates"
    is InstallPhase.Downloading -> if (phase.total > 0) "${(phase.done * 100 / phase.total).coerceIn(0, 100)}%" else "Downloading"
    InstallPhase.Verifying -> "Checking"
    is InstallPhase.AwaitingConfirm -> "Confirm update"
    InstallPhase.Installing -> "Installing"
    is InstallPhase.Failed -> "Update failed"
}

/** The release (title, size, date, notes) and everything to do with it: update, skip, progress, problems. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateSheet(offer: UpdateOffer, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val st by Updater.state.collectAsStateWithLifecycle()
    val phase = st.install
    val open = { url: String -> runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; Unit }
    val tertiary = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.tertiary, contentColor = MaterialTheme.colorScheme.onTertiary, modifier = Modifier.size(44.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.SystemUpdate, null) }
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(offer.title.ifBlank { "DeNotify ${offer.version}" }, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(offer.summary(ctx, withName = false), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (offer.htmlUrl.isNotBlank()) IconButton({ open(offer.htmlUrl) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, "View on GitHub") }
        }
        val notes = plainNotes(offer.notes)
        SelectionContainer {
            Text(
                notes.ifBlank { "No release notes." },
                Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = if (notes.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
        }
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (phase) {
                InstallPhase.Idle -> Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ Updater.skip(); onDismiss() }) { Text("Skip this version") }
                    Spacer(Modifier.weight(1f))
                    Button(Updater::install, colors = tertiary) { Text("Update") }
                }
                InstallPhase.NeedsPermission -> {
                    Text("Android needs your OK once before DeNotify can install its own updates.", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(Updater::cancel) { Text("Not now") }
                        Spacer(Modifier.weight(1f))
                        Button(Updater::openInstallPermission, colors = tertiary) { Text("Allow") }
                    }
                }
                is InstallPhase.Downloading -> {
                    if (phase.total > 0) LinearProgressIndicator(progress = { (phase.done.toFloat() / phase.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(downloadingText(ctx, phase.done, phase.total), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(Updater::cancel) { Text("Cancel") }
                    }
                }
                InstallPhase.Verifying -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Checking the download…", style = MaterialTheme.typography.bodyMedium)
                }
                is InstallPhase.AwaitingConfirm -> {
                    Text("Confirm the update in the system dialog", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(Updater::cancel) { Text("Cancel") }
                        Spacer(Modifier.weight(1f))
                        Button(Updater::showPrompt, colors = tertiary) { Text("Show prompt") }
                    }
                }
                InstallPhase.Installing -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Installing… DeNotify restarts when it's done.", style = MaterialTheme.typography.bodyMedium)
                }
                is InstallPhase.Failed -> {
                    Text(phase.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(Updater::cancel) { Text("Dismiss") }
                        Spacer(Modifier.weight(1f))
                        Button(Updater::install, colors = tertiary) { Text("Try again") }
                    }
                }
            }
        }
    }
}

/** Settings' "Updates" card: version, check now / update, and the two switches. */
@Composable
fun UpdatesCard() {
    val ctx = LocalContext.current
    val upd by Updater.state.collectAsStateWithLifecycle()
    var auto by remember { mutableStateOf(Updater.autoCheck) }
    var pre by remember { mutableStateOf(Updater.prereleases) }
    var sheet by remember { mutableStateOf(false) }
    val offer = upd.offer
    val phase = upd.install
    val busy = upd.check is CheckPhase.Checking || phase.busy
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Updates", style = MaterialTheme.typography.titleMedium)
            Text("DeNotify ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodyMedium)
            Text(
                when {
                    upd.check is CheckPhase.Checking -> "Checking…"
                    phase is InstallPhase.Downloading -> downloadingText(ctx, phase.done, phase.total)
                    phase is InstallPhase.Verifying -> "Checking the download…"
                    phase is InstallPhase.Installing -> "Installing…"
                    phase is InstallPhase.AwaitingConfirm -> "Confirm the update in the system dialog"
                    phase is InstallPhase.NeedsPermission -> "Allow DeNotify to install updates, then try again"
                    phase is InstallPhase.Failed -> phase.message
                    upd.check is CheckPhase.Failed -> (upd.check as CheckPhase.Failed).message
                    offer != null -> "Version ${offer.version} is available"
                    upd.checkedAt > 0 -> "Up to date · checked " + DateUtils.getRelativeTimeSpanString(upd.checkedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    else -> "Look for a newer version on GitHub"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (phase is InstallPhase.Failed || upd.check is CheckPhase.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    phase is InstallPhase.Downloading -> TextButton(Updater::cancel) { Text("Cancel") }
                    phase is InstallPhase.AwaitingConfirm -> {
                        TextButton(Updater::cancel) { Text("Cancel") }
                        Button(Updater::showPrompt) { Text("Show prompt") }
                    }
                    phase is InstallPhase.NeedsPermission -> Button(Updater::openInstallPermission) { Text("Allow") }
                    offer != null && !busy -> {
                        Button(Updater::install) { Text(if (phase is InstallPhase.Failed) "Try again" else "Update") }
                        OutlinedButton({ sheet = true }) { Text("What's new") }
                    }
                    else -> OutlinedButton(Updater::checkNow, enabled = !busy) { Text("Check for updates") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Check automatically", style = MaterialTheme.typography.bodyLarge)
                    Text("Look for a new version when DeNotify opens, at most every 6 hours", style = MaterialTheme.typography.bodySmall)
                }
                Switch(auto, { auto = it; Updater.setAutoCheck(it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Include pre-releases", style = MaterialTheme.typography.bodyLarge)
                    Text("Offer test versions too", style = MaterialTheme.typography.bodySmall)
                }
                Switch(pre, { pre = it; Updater.setPrereleases(it) })
            }
        }
    }
    if (sheet && offer != null) UpdateSheet(offer) { sheet = false }
}
