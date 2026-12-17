package com.trydent.denotify.update

import com.trydent.denotify.BuildConfig
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant

/** Asks GitHub Releases which version is newest. One request per call: the unauthenticated API allows 60 an hour. */
object UpdateChecker {
    const val API_URL = "https://api.github.com/repos/htryban/DeNotify/releases?per_page=10"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** The newest release newer than [current] (null: up to date). Throws on network or parse errors. */
    fun newest(source: String?, prereleases: Boolean, current: String = BuildConfig.VERSION_NAME): UpdateOffer? {
        val conn = (URL(source ?: API_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "DeNotify/${BuildConfig.VERSION_NAME}")
        }
        val text = try {
            // No releases yet can come back as 404: up to date.
            if (conn.responseCode == 404) return null
            if (conn.responseCode !in 200..299) throw IllegalStateException(
                if (conn.responseCode == 403 || conn.responseCode == 429) "GitHub is limiting requests right now, try again later"
                else "GitHub answered ${conn.responseCode}",
            )
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (_: FileNotFoundException) {
            return null
        } finally {
            conn.disconnect()
        }
        return pick(json.decodeFromString(ListSerializer(GhRelease.serializer()), text), prereleases, current)
    }

    internal fun pick(releases: List<GhRelease>, prereleases: Boolean, current: String): UpdateOffer? {
        val best = releases
            .filter { !it.draft && (prereleases || !it.prerelease) && it.tag.isNotBlank() }
            .filter { r -> r.assets.any { it.name.endsWith(".apk", true) && it.url.isNotBlank() } }
            .maxByOrNull { Version.parse(it.tag) } ?: return null
        if (Version.parse(best.tag) <= Version.parse(current)) return null
        val apk = best.assets.first { it.name.endsWith(".apk", true) && it.url.isNotBlank() }
        return UpdateOffer(
            version = best.tag.trim().removePrefix("v").removePrefix("V"),
            tag = best.tag,
            title = best.name.orEmpty(),
            notes = best.body.orEmpty(),
            htmlUrl = best.htmlUrl.orEmpty(),
            assetUrl = apk.url,
            size = apk.size,
            digest = apk.digest.orEmpty(),
            published = best.publishedAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0,
        )
    }
}
