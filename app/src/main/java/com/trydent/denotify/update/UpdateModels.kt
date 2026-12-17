package com.trydent.denotify.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A release newer than the installed app, as stored between runs so the banner can show without a request. */
@Serializable
data class UpdateOffer(
    /** "0.2.1": the tag without its leading v. */
    val version: String,
    val tag: String,
    /** Release title, when it has one. */
    val title: String = "",
    /** Release notes (Markdown). */
    val notes: String = "",
    val htmlUrl: String = "",
    val assetUrl: String,
    val size: Long = 0,
    /** "sha256:<hex>" as GitHub reports it; empty when absent. */
    val digest: String = "",
    /** Publish time, epoch ms (0: unknown). */
    val published: Long = 0,
)

/** Where the check stands (Settings shows it). */
sealed interface CheckPhase {
    data object Idle : CheckPhase
    data object Checking : CheckPhase
    data class Failed(val message: String) : CheckPhase
}

/** Where downloading and installing an update stands. */
sealed interface InstallPhase {
    data object Idle : InstallPhase
    /** "Install unknown apps" is off for this app. */
    data object NeedsPermission : InstallPhase
    data class Downloading(val done: Long, val total: Long) : InstallPhase
    data object Verifying : InstallPhase
    /** Handed to the system: its dialog, or the app restarting. */
    data object Installing : InstallPhase
    /** The system's confirm dialog is (or should be) up for install session [sessionId]. */
    data class AwaitingConfirm(val sessionId: Int) : InstallPhase
    data class Failed(val message: String) : InstallPhase

    /** Work in progress that checks and new taps must not disturb. */
    val busy: Boolean get() = this is Downloading || this is Verifying || this is Installing || this is AwaitingConfirm
}

data class UpdateState(
    /** A newer release than the installed one, skipped or not. */
    val offer: UpdateOffer? = null,
    /** Tag the user skipped. */
    val skippedTag: String? = null,
    val check: CheckPhase = CheckPhase.Idle,
    val install: InstallPhase = InstallPhase.Idle,
    /** When the last successful check finished (epoch ms; 0: never). */
    val checkedAt: Long = 0,
    /** Version just updated to; the "Updated to" notice waits for a screen to show it (see [Updater.consumeJustUpdated]). */
    val justUpdated: String? = null,
    /** Stored values are in. */
    val loaded: Boolean = false,
) {
    /** What the top bar's pill shows: the offer, unless skipped. */
    val bannerOffer: UpdateOffer? get() = offer?.takeIf { it.tag != skippedTag }
}

/** The bits of GitHub's release JSON we read. */
@Serializable
internal data class GhRelease(
    @SerialName("tag_name") val tag: String = "",
    val name: String? = null,
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<GhAsset> = emptyList(),
)

@Serializable
internal data class GhAsset(
    val name: String = "",
    val size: Long = 0,
    val digest: String? = null,
    @SerialName("browser_download_url") val url: String = "",
)

/** Dotted version numbers: "v0.2.1" > "0.2"; "0.3.0-beta" sorts below "0.3.0". */
class Version private constructor(private val nums: List<Int>, private val pre: String?) : Comparable<Version> {
    override fun compareTo(other: Version): Int {
        for (i in 0 until maxOf(nums.size, other.nums.size)) {
            val c = nums.getOrElse(i) { 0 }.compareTo(other.nums.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return when {
            pre == other.pre -> 0
            pre == null -> 1
            other.pre == null -> -1
            else -> comparePre(pre, other.pre)
        }
    }

    /** Pre-release tags part by part, numbers as numbers (beta.10 after beta.9), as semver orders them. */
    private fun comparePre(a: String, b: String): Int {
        val x = a.split('.'); val y = b.split('.')
        for (i in 0 until minOf(x.size, y.size)) {
            val n = x[i].toLongOrNull(); val m = y[i].toLongOrNull()
            val c = when {
                n != null && m != null -> n.compareTo(m)
                n != null -> -1
                m != null -> 1
                else -> x[i].compareTo(y[i])
            }
            if (c != 0) return c
        }
        return x.size.compareTo(y.size)
    }

    companion object {
        fun parse(s: String): Version {
            val t = s.trim().removePrefix("v").removePrefix("V").substringBefore('+')
            val nums = t.substringBefore('-').split('.').map { part -> part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
            return Version(nums, t.substringAfter('-', "").ifEmpty { null })
        }
    }
}
