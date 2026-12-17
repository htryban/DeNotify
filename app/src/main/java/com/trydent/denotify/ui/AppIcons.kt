package com.trydent.denotify.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** [system]: preinstalled and nothing a person opens directly (no launcher icon). Messages, Phone, Gmail etc. are not "system". */
data class AppInfo(val pkg: String, val label: String, val system: Boolean, val launcher: Boolean)

object AppCache {
    private val icons = HashMap<String, ImageBitmap?>()
    private val labels = HashMap<String, String>()

    fun label(ctx: Context, pkg: String): String = labels.getOrPut(pkg) {
        try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) { pkg }
    }

    fun installed(ctx: Context, pkg: String): Boolean = try { ctx.packageManager.getApplicationInfo(pkg, 0); true } catch (_: Exception) { false }

    suspend fun icon(ctx: Context, pkg: String): ImageBitmap? {
        synchronized(icons) { if (icons.containsKey(pkg)) return icons[pkg] }
        val bmp = withContext(Dispatchers.IO) {
            try { ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() } catch (_: Exception) { null }
        }
        synchronized(icons) { icons[pkg] = bmp }
        return bmp
    }

    fun loadAll(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val launcher = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.toSet()
        return pm.getInstalledApplications(0).map {
            AppInfo(it.packageName, pm.getApplicationLabel(it).toString(),
                it.flags and ApplicationInfo.FLAG_SYSTEM != 0 && it.packageName !in launcher, it.packageName in launcher)
        }.sortedBy { it.label.lowercase() }
    }
}

@Composable
fun AppIcon(pkg: String, size: Dp = 32.dp) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val bmp by produceState<ImageBitmap?>(null, pkg) { value = AppCache.icon(ctx, pkg) }
    val b = bmp
    if (b != null) Image(b, null, Modifier.size(size))
    else Icon(Icons.Filled.Apps, null, Modifier.size(size))
}
