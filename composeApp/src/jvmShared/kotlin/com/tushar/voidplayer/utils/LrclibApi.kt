package com.tushar.voidplayer.utils

import com.tushar.voidplayer.data.LyricsSearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder

/**
 * Privacy-preserving client for the LRCLIB open synchronized lyrics API.
 * Free, open-source, and does not require API keys or tracking telemetry.
 */
object LrclibApi {

    private const val BASE_URL = "https://lrclib.net/api"
    private const val TIMEOUT_MS = 5000
    private const val MAX_RESPONSE_BYTES = 1024 * 1024

    @Volatile
    var appVersion: String = "2.6.0"

    private fun userAgent(): String = "VoidPlayer/$appVersion (https://github.com/TUSHAR91316/Void-Player)"

    suspend fun getLyrics(
        trackName: String,
        artistName: String,
        albumName: String? = null,
        durationSeconds: Int? = null
    ): LyricsSearchResult? = withContext(Dispatchers.IO) {
        if (trackName.isBlank() || artistName.isBlank()) return@withContext null

        try {
            val cleanTitle = cleanSearchTerm(trackName)
            val cleanArtist = cleanSearchTerm(artistName)

            val params = StringBuilder()
            params.append("track_name=").append(URLEncoder.encode(cleanTitle, "UTF-8"))
            params.append("&artist_name=").append(URLEncoder.encode(cleanArtist, "UTF-8"))

            if (!albumName.isNullOrBlank() && !albumName.contains("unknown", ignoreCase = true)) {
                params.append("&album_name=").append(URLEncoder.encode(cleanSearchTerm(albumName), "UTF-8"))
            }
            if (durationSeconds != null && durationSeconds > 0) {
                params.append("&duration=").append(durationSeconds)
            }

            val (responseCode, responseText) = JvmHttpClient.get(
                urlString = "$BASE_URL/get?$params",
                userAgent = userAgent(),
                timeoutMs = TIMEOUT_MS,
                maxBytes = MAX_RESPONSE_BYTES
            )
            if (responseCode == HttpURLConnection.HTTP_OK && responseText != null) {
                return@withContext parseJsonResult(JSONObject(responseText))
            } else if (responseCode == HttpURLConnection.HTTP_NOT_FOUND) {
                val wantedArtist = normalizeArtist(cleanArtist)
                if (wantedArtist.isBlank() || durationSeconds == null || durationSeconds <= 0) return@withContext null
                val searchResults = searchLyrics("$cleanTitle $cleanArtist")
                return@withContext searchResults
                    .asSequence()
                    .filter {
                        val foundArtist = normalizeArtist(it.artistName)
                        foundArtist.isNotBlank() && (foundArtist == wantedArtist || foundArtist.contains(wantedArtist) || wantedArtist.contains(foundArtist))
                    }
                    .map { result -> result to kotlin.math.abs(result.durationSeconds - durationSeconds) }
                    .filter { (_, deltaSeconds) -> deltaSeconds <= 3 }
                    .minByOrNull { (_, deltaSeconds) -> deltaSeconds }
                    ?.first
            }
        } catch (e: Throwable) {
            System.err.println("LrclibApi: Failed to get lyrics: ${e.message}")
        }
        null
    }

    suspend fun searchLyrics(query: String): List<LyricsSearchResult> = withContext(Dispatchers.IO) {
        val cleanQuery = cleanSearchTerm(query)
        if (cleanQuery.isBlank()) return@withContext emptyList()

        val results = mutableListOf<LyricsSearchResult>()
        try {
            val encodedQuery = URLEncoder.encode(cleanQuery, "UTF-8")
            val (code, responseText) = JvmHttpClient.get(
                urlString = "$BASE_URL/search?q=$encodedQuery",
                userAgent = userAgent(),
                timeoutMs = TIMEOUT_MS,
                maxBytes = MAX_RESPONSE_BYTES
            )
            if (code == HttpURLConnection.HTTP_OK && responseText != null) {
                val jsonArray = JSONArray(responseText)
                for (i in 0 until jsonArray.length()) {
                    parseJsonResult(jsonArray.getJSONObject(i))?.let { results.add(it) }
                }
            }
        } catch (e: Throwable) {
            System.err.println("LrclibApi: Failed to search lyrics: ${e.message}")
        }
        results
    }

    private fun parseJsonResult(json: JSONObject): LyricsSearchResult? {
        val id = json.optLong("id", 0L)
        val track = json.optString("trackName", "")
        val artist = json.optString("artistName", "")
        val album = json.optString("albumName", "")
        val duration = json.optInt("duration", 0)
        val synced = json.optString("syncedLyrics", "").takeIf { it.isNotBlank() }
        val plain = json.optString("plainLyrics", "").takeIf { it.isNotBlank() }

        if (synced == null && plain == null) return null

        return LyricsSearchResult(
            id = id,
            trackName = track,
            artistName = artist,
            albumName = album,
            durationSeconds = duration,
            syncedLyrics = synced,
            plainLyrics = plain
        )
    }

    internal fun cleanSearchTerm(term: String): String {
        return term.replace(Regex("(?i)\\.(mp3|flac|m4a|ogg|opus|wav|aac|wma)$"), "")
            .replace(Regex("""(?i)\(official(\s+video|\s+audio|\s+music\s+video)?\)"""), "")
            .replace(Regex("""(?i)\[official(\s+video|\s+audio)?\]"""), "")
            .replace(Regex("""(?i)\(lyric(\s+video)?\)"""), "")
            .replace(Regex("""(?i)\[remastered[^\]]*\]"""), "")
            .replace(Regex("""(?i)\(remastered[^\)]*\)"""), "")
            .replace(Regex("""(?i)\(feat\.[^\)]*\)"""), "")
            .trim()
    }

    private fun normalizeArtist(artist: String): String = artist
        .lowercase()
        .replace(Regex("[^\\p{L}\\p{N}]"), "")
}
