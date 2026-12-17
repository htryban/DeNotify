package com.trydent.denotify.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import com.trydent.denotify.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** An update that can't go ahead; [message] is what the sheet says. */
class UpdateException(message: String) : Exception(message)

/** Downloads the APK, checks it really is a newer build of this app, and hands it to the system installer. */
class UpdateInstaller(context: Context) {
    private val context = context.applicationContext
    private val dir get() = File(context.cacheDir, "updates")

    /** Downloads [offer]'s APK into the cache; [onProgress] gets bytes done and the total (0: unknown). */
    suspend fun download(offer: UpdateOffer, onProgress: (Long, Long) -> Unit): File = withContext(Dispatchers.IO) {
        val name = offer.tag.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".apk"
        val dest = File(dir, name)
        dir.mkdirs()
        dir.listFiles()?.forEach { if (it != dest) it.delete() }
        val part = File(dir, "$name.part")
        val conn = (URL(offer.assetUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "DeNotify/${BuildConfig.VERSION_NAME}")
        }
        val sha = MessageDigest.getInstance("SHA-256")
        try {
            if (conn.responseCode !in 200..299) throw UpdateException("The download failed (${conn.responseCode})")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: offer.size
            var done = 0L
            var last = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        sha.update(buf, 0, n)
                        done += n
                        val now = System.nanoTime()
                        if (now - last > 100_000_000L) { last = now; onProgress(done, total) }
                    }
                }
            }
            onProgress(done, total)
            if (offer.size > 0 && done != offer.size) throw UpdateException("The download is incomplete, try again")
            val want = offer.digest.removePrefix("sha256:").lowercase()
            if (offer.digest.startsWith("sha256:") && want.isNotEmpty()) {
                val got = sha.digest().joinToString("") { "%02x".format(it) }
                if (got != want) throw UpdateException("The download doesn't match what GitHub published")
            }
            dest.delete()
            if (!part.renameTo(dest)) throw UpdateException("Couldn't save the download")
            dest
        } catch (e: Throwable) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    /** Throws [UpdateException] unless [apk] is a newer build of this app signed with the same key. */
    suspend fun verify(apk: File) = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(apk.path, flags) ?: throw UpdateException("The download isn't a valid app")
        if (archive.packageName != context.packageName) throw UpdateException("The download is a different app")
        val installed = pm.getPackageInfo(context.packageName, flags)
        if (PackageInfoCompat.getLongVersionCode(archive) <= PackageInfoCompat.getLongVersionCode(installed)) {
            throw UpdateException("The download isn't newer than the installed app")
        }
        val mine = signers(installed)
        val theirs = signers(archive)
        // A rotated key still lists the old one in its history, which the system accepts too.
        if (mine.isEmpty() || theirs.isEmpty() || !(theirs == mine || history(archive).containsAll(mine))) {
            throw UpdateException("This download isn't signed like your installed app")
        }
    }

    private fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Suppress("DEPRECATION")
    private fun signers(p: PackageInfo): Set<String> =
        if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners.orEmpty().map { hash(it.toByteArray()) }.toSet()
        else p.signatures.orEmpty().map { hash(it.toByteArray()) }.toSet()

    private fun history(p: PackageInfo): Set<String> =
        if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.signingCertificateHistory.orEmpty().map { hash(it.toByteArray()) }.toSet()
        else emptySet()

    /** Writes [apk] into an install session for this user and commits it; the result arrives at [InstallResultReceiver]. */
    suspend fun commit(apk: File) = withContext(Dispatchers.IO) {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            if (Build.VERSION.SDK_INT >= 33) setPackageSource(PackageInstaller.PACKAGE_SOURCE_DOWNLOADED_FILE)
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val intent = Intent(context, InstallResultReceiver::class.java).setAction(InstallResultReceiver.ACTION)
                // Mutable: the system adds the status extras to it.
                val pi = PendingIntent.getBroadcast(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                session.commit(pi.intentSender)
            }
        } catch (e: Throwable) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}
