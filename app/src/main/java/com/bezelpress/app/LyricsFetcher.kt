package com.bezelpress.app

import android.util.LruCache
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

data class LyricLine(
    val timeMs: Long,
    val text: String
)

/**
 * Fetches time-synced LRC lyrics asynchronously from LRCLIB (free, no API key)
 * and caches parsed lines in memory so each track is fetched only once.
 */
object LyricsFetcher {

    private val executor = Executors.newSingleThreadExecutor()
    private val cache = LruCache<String, List<LyricLine>>(32)
    private val inFlight = HashSet<String>()
    private val lrcRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?](.*)""")

    fun getCached(title: String, artist: String): List<LyricLine>? {
        return cache.get(makeKey(title, artist))
    }

    fun fetchIfNeeded(title: String, artist: String, onResult: (List<LyricLine>) -> Unit) {
        val cleanTitle = cleanTrackName(title)
        val cleanArtist = artist.trim()
        if (cleanTitle.isEmpty()) return

        val key = makeKey(title, artist)
        cache.get(key)?.let {
            onResult(it)
            return
        }

        synchronized(inFlight) {
            if (key in inFlight) return
            inFlight.add(key)
        }

        executor.execute {
            val lines = try {
                queryLrclib(cleanTitle, cleanArtist)
            } catch (_: Exception) {
                emptyList()
            }
            cache.put(key, lines)
            synchronized(inFlight) {
                inFlight.remove(key)
            }
            onResult(lines)
        }
    }

    fun findActiveLine(lines: List<LyricLine>, positionMs: Long): String? {
        if (lines.isEmpty()) return null
        var active: String? = null
        for (line in lines) {
            if (line.timeMs <= positionMs + 250L) {
                if (line.text.isNotBlank()) active = line.text
            } else {
                break
            }
        }
        return active
    }

    private fun queryLrclib(title: String, artist: String): List<LyricLine> {
        val encTrack = URLEncoder.encode(title, "UTF-8")
        val encArtist = URLEncoder.encode(artist, "UTF-8")
        val urlStr = if (artist.isNotEmpty()) {
            "https://lrclib.net/api/get?track_name=$encTrack&artist_name=$encArtist"
        } else {
            "https://lrclib.net/api/get?track_name=$encTrack"
        }
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4500
            readTimeout = 4500
            setRequestProperty("User-Agent", "Nuvra/2.2.0 (Android)")
        }
        return try {
            if (conn.responseCode != 200) return emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            val synced = json.optString("syncedLyrics", "")
            if (synced.isBlank() || synced == "null") return emptyList()
            parseLrc(synced)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseLrc(lrc: String): List<LyricLine> {
        val result = ArrayList<LyricLine>()
        lrc.lineSequence().forEach { raw ->
            val match = lrcRegex.find(raw.trim()) ?: return@forEach
            val min = match.groupValues[1].toLongOrNull() ?: return@forEach
            val sec = match.groupValues[2].toLongOrNull() ?: return@forEach
            val fracStr = match.groupValues[3]
            val fracMs = when (fracStr.length) {
                0 -> 0L
                1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                else -> (fracStr.take(3).toLongOrNull() ?: 0L)
            }
            val text = match.groupValues[4].trim()
            val timeMs = (min * 60L + sec) * 1000L + fracMs
            result.add(LyricLine(timeMs, text))
        }
        result.sortBy { it.timeMs }
        return result
    }

    private fun cleanTrackName(title: String): String {
        return title
            .replace(Regex("""\s*\(feat\.[^)]*\)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*\[[^\]]*]"""), "")
            .trim()
    }

    private fun makeKey(title: String, artist: String): String =
        "${title.trim().lowercase()}|${artist.trim().lowercase()}"
}
