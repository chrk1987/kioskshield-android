package com.android.kiosk.data.channel

import android.util.Log
import android.util.Xml
import com.android.kiosk.data.model.PolicyVideo
import com.android.kiosk.data.model.VideoCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.net.HttpURLConnection
import java.net.URL

object ChannelFetcher {

    private const val TAG                    = "ChannelFetcher"
    private const val TIMEOUT_MS             = 12_000
    private const val MAX_VIDEOS             = 2000
    private const val INNERTUBE_KEY_FALLBACK = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"

    val JUNK_UI_STRINGS = setOf(
        "Share", "Save", "Like", "Dislike", "Report", "Subscribe",
        "Watch later", "Add to queue", "Add to playlist", "Save to playlist",
        "Download", "Not interested", "Don't recommend channel", "More actions",
        "Close", "Dismiss", "Cancel", "OK", "Yes", "No",
        "View channel", "Go to channel", "Open playlist"
    )

    sealed class ChannelInput {
        data class DirectId(val channelId: String) : ChannelInput()
        data class Handle(val path: String) : ChannelInput()
    }

    fun parseInput(input: String): ChannelInput? {
        val s = input.trim()
        if (s.matches(Regex("UC[a-zA-Z0-9_\\-]{22}")))
            return ChannelInput.DirectId(s)
        Regex("""youtube\.com/channel/(UC[a-zA-Z0-9_\-]{22})""").find(s)
            ?.groupValues?.get(1)?.let { return ChannelInput.DirectId(it) }
        Regex("""youtube\.com/(@[a-zA-Z0-9._\-]+)""").find(s)
            ?.groupValues?.get(1)?.let { return ChannelInput.Handle(it) }
        Regex("""youtube\.com/(user/[a-zA-Z0-9._\-]+)""").find(s)
            ?.groupValues?.get(1)?.let { return ChannelInput.Handle(it) }
        if (s.startsWith("@") && s.length > 1 && !s.contains("/"))
            return ChannelInput.Handle(s)
        return null
    }

    suspend fun resolve(input: ChannelInput): Pair<String, String>? = withContext(Dispatchers.IO) {
        when (input) {
            is ChannelInput.DirectId -> resolveDirect(input.channelId)
            is ChannelInput.Handle   -> resolveHandle(input.path)
        }
    }

    /**
     * Fetches up to MAX_VIDEOS videos for a channel.
     * onProgress is called from the IO thread after each continuation page; callers that need
     * to update UI should dispatch to main thread inside the lambda (e.g. runOnUiThread {}).
     */
    suspend fun fetchChannelVideos(
        channelId: String,
        channelTitle: String,
        onProgress: ((fetched: Int, page: Int) -> Unit)? = null
    ): List<PolicyVideo> = withContext(Dispatchers.IO) {
        try {
            val videos = fetchVideosViaPage(channelId, channelTitle, onProgress)
            if (videos.isNotEmpty()) videos else fetchVideosViaRss(channelId, channelTitle)
        } catch (e: Exception) {
            Log.e(TAG, "fetchChannelVideos failed for $channelId", e)
            emptyList()
        }
    }

    /** Quick RSS check: returns true if any of the 15 latest videos is not already cached. */
    suspend fun quickCheckHasNewVideos(channelId: String, knownIds: Set<String>): Boolean =
        withContext(Dispatchers.IO) {
            try {
                val xml = fetchUrl(
                    "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"
                ) ?: return@withContext false
                parseAtomFeed(xml, "").any { it.id !in knownIds }
            } catch (e: Exception) {
                Log.e(TAG, "quickCheckHasNewVideos failed for $channelId", e)
                false
            }
        }

    // -------------------------------------------------------------------------
    // Page scraping + continuation-API helpers

    private fun fetchVideosViaPage(
        channelId: String,
        channelTitle: String,
        onProgress: ((fetched: Int, page: Int) -> Unit)? = null
    ): List<PolicyVideo> {
        val html = fetchPageHtml("https://www.youtube.com/channel/$channelId/videos")
            ?: return emptyList()

        if (!html.contains("ytInitialData")) {
            Log.w(TAG, "fetchVideosViaPage: ytInitialData absent for $channelId (${html.length} bytes) — likely consent gate")
            return emptyList()
        }

        val apiKey = Regex("\"INNERTUBE_API_KEY\":\"([^\"]+)\"")
            .find(html)?.groupValues?.get(1) ?: INNERTUBE_KEY_FALLBACK

        val videos = mutableListOf<PolicyVideo>()
        val firstBatch = parseVideoItems(html, channelTitle)
        Log.d(TAG, "fetchVideosViaPage: page 1 → ${firstBatch.size} videos for $channelId")
        videos.addAll(firstBatch)
        if (videos.isEmpty()) return emptyList()
        onProgress?.invoke(videos.size, 1)

        var token = extractContinuationToken(html)
        var page  = 2
        while (token != null && videos.size < MAX_VIDEOS) {
            val json = fetchContinuationPage(apiKey, token) ?: break
            val batch = parseVideoItems(json, channelTitle)
            Log.d(TAG, "fetchVideosViaPage: page $page → ${batch.size} videos (total ${videos.size + batch.size})")
            if (batch.isEmpty()) break
            videos.addAll(batch)
            onProgress?.invoke(videos.size, page)
            token = extractContinuationToken(json)
            page++
        }
        return videos.distinctBy { it.id }.take(MAX_VIDEOS)
    }

    private fun fetchPageHtml(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout          = TIMEOUT_MS
                readTimeout             = TIMEOUT_MS
                instanceFollowRedirects = true
                requestMethod           = "GET"
                setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/124.0.6367.155 Safari/537.36")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                setRequestProperty("Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Cookie", "SOCS=CAESHAgBEhIaAB; CONSENT=YES+cb")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_OK)
                conn.inputStream.bufferedReader().use { it.readText() }
            else {
                Log.w(TAG, "fetchPageHtml HTTP $code for $url")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "fetchPageHtml failed: $url", e)
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun parseVideoItems(content: String, channelTitle: String): List<PolicyVideo> {
        val rv  = content.split("\"videoRenderer\":{").size - 1
        val crv = content.split("\"compactVideoRenderer\":{").size - 1
        val lv  = content.split("\"lockupViewModel\":{").size - 1
        Log.d(TAG, "parseVideoItems: len=${content.length} videoRenderer=$rv compact=$crv lockup=$lv")

        val videoIdPat = Regex("\"videoId\":\"([a-zA-Z0-9_\\-]{11})\"")
        val runsTitle  = Regex("\"title\":\\{\"runs\":\\[\\{\"text\":\"([^\"]{1,300})\"")

        // Prefer lockupViewModel (2024+ format) — its title regex is immune to the
        // "Share" menu-item false-match that affects the old runs-based regex.
        return when {
            lv  > 0 -> parseLockupViewModel(content, channelTitle)
            rv  > 0 -> parseByMarker(content, channelTitle,
                marker     = "\"videoRenderer\":{",
                idRegex    = videoIdPat,
                titleRegex = runsTitle,
                chunkSize  = 3000)
            crv > 0 -> parseByMarker(content, channelTitle,
                marker     = "\"compactVideoRenderer\":{",
                idRegex    = videoIdPat,
                titleRegex = runsTitle,
                chunkSize  = 3000)
            else -> {
                Log.w(TAG, "parseVideoItems: no known renderer found")
                emptyList()
            }
        }
    }

    private fun parseByMarker(
        content: String, channelTitle: String,
        marker: String, idRegex: Regex, titleRegex: Regex, chunkSize: Int
    ): List<PolicyVideo> {
        val videos = mutableListOf<PolicyVideo>()
        var searchStart = 0
        while (videos.size < MAX_VIDEOS) {
            val idx = content.indexOf(marker, searchStart)
            if (idx == -1) break
            searchStart = idx + marker.length
            val chunk = content.substring(idx, minOf(idx + chunkSize, content.length))
            val idMatch = idRegex.find(chunk) ?: continue
            val id = idMatch.groupValues[1]
            // Search for title AFTER the videoId so we skip share/menu elements that
            // may contain "title":{"runs":[{"text":"Share"}]} before the real title.
            val afterId = chunk.substring(idMatch.range.last + 1)
            val title = titleRegex.findAll(afterId)
                .mapNotNull { m -> cleanTitle(m.groupValues[1]) }
                .firstOrNull { it !in JUNK_UI_STRINGS }
                ?: continue
            if (id.isNotBlank())
                videos.add(PolicyVideo(id = id, title = title, description = channelTitle,
                    category = VideoCategory.OTHER))
        }
        return videos
    }

    /**
     * Parses the modern YouTube channel page format (2024+) that uses lockupViewModel.
     * Targets "contentId":"ID","contentType":"LOCKUP_CONTENT_TYPE_VIDEO" directly so we skip
     * non-video lockups. Title lives before contentId in the JSON, so we search backwards.
     */
    private fun parseLockupViewModel(content: String, channelTitle: String): List<PolicyVideo> {
        val videos = mutableListOf<PolicyVideo>()
        val videoLockupRegex = Regex(
            "\"contentId\":\"([a-zA-Z0-9_\\-]{11})\",\"contentType\":\"LOCKUP_CONTENT_TYPE_VIDEO\""
        )
        val titleRegex = Regex("\"title\":\\{\"content\":\"([^\"]{5,250})\"")

        for (match in videoLockupRegex.findAll(content)) {
            if (videos.size >= MAX_VIDEOS) break
            val id = match.groupValues[1]
            val windowStart = maxOf(0, match.range.first - 8000)
            val window = content.substring(windowStart, match.range.first)

            // lastOrNull: the video's own metadata title is the LAST non-junk entry before
            // contentId; earlier entries in the 8000-char window may belong to previous videos.
            // buttonViewModel filter: skip titles that appear inside action-button objects.
            val title = titleRegex.findAll(window)
                .mapNotNull { m ->
                    val pre = window.substring(maxOf(0, m.range.first - 200), m.range.first)
                    if ("buttonViewModel" in pre) null else cleanTitle(m.groupValues[1])
                }
                .lastOrNull { it !in JUNK_UI_STRINGS }
                ?: continue

            if (id.isNotBlank())
                videos.add(PolicyVideo(id = id, title = title, description = channelTitle,
                    category = VideoCategory.OTHER))
        }
        Log.d(TAG, "parseLockupViewModel: ${videos.size} videos parsed")
        return videos
    }

    private fun cleanTitle(raw: String) = raw
        .replace("\\u0026", "&").replace("\\\\", "\\")
        .replace("\\\"", "\"").replace("\\'", "'")
        .replace("\\n", " ").trim()
        .takeIf { it.length > 3 }

    private fun extractContinuationToken(content: String): String? =
        Regex("\"continuationCommand\":\\{\"token\":\"([^\"]+)\"").find(content)?.groupValues?.get(1)

    private fun fetchContinuationPage(apiKey: String, token: String): String? {
        val escaped = token.replace("\\", "\\\\").replace("\"", "\\\"")
        val url  = "https://www.youtube.com/youtubei/v1/browse?key=$apiKey&prettyPrint=false"
        val body = """{"context":{"client":{"hl":"en","gl":"US","clientName":"WEB","clientVersion":"2.20240101.00.00"}},"continuation":"$escaped"}"""
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout    = TIMEOUT_MS
                requestMethod  = "POST"
                doOutput       = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 10; Pixel 4) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
                setRequestProperty("X-YouTube-Client-Name",    "1")
                setRequestProperty("X-YouTube-Client-Version", "2.20240101.00.00")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode == HttpURLConnection.HTTP_OK)
                conn.inputStream.bufferedReader().use { it.readText() }
            else {
                Log.w(TAG, "Continuation HTTP ${conn.responseCode}")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "fetchContinuationPage failed", e)
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun fetchVideosViaRss(channelId: String, channelTitle: String): List<PolicyVideo> {
        val xml = fetchUrl("https://www.youtube.com/feeds/videos.xml?channel_id=$channelId")
            ?: return emptyList()
        return parseAtomFeed(xml, channelTitle)
    }

    // -------------------------------------------------------------------------

    private fun resolveDirect(channelId: String): Pair<String, String>? {
        return try {
            val xml = fetchUrl(
                "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"
            ) ?: return null
            val title = extractFeedTitle(xml) ?: return null
            Pair(channelId, title)
        } catch (e: Exception) {
            Log.e(TAG, "resolveDirect failed for $channelId", e)
            null
        }
    }

    private fun resolveHandle(path: String): Pair<String, String>? {
        val bare = path.removePrefix("@").removePrefix("user/")

        // 1. InnerTube browse API — most reliable for modern @handles
        resolveHandleViaInnerTube(path)?.let { return it }

        // 2. Legacy RSS user param — works for old-style usernames
        try {
            val xml = fetchUrl("https://www.youtube.com/feeds/videos.xml?user=$bare")
            if (xml != null) {
                val channelId = extractChannelIdFromFeed(xml)
                val title     = extractFeedTitle(xml)
                // Only accept a valid UC-prefixed 24-char channel ID; ?user= can return
                // non-UC IDs for wrong/legacy channels and would block tier-3 scraping.
                if (channelId != null && channelId.matches(Regex("UC[a-zA-Z0-9_\\-]{22}")) && title != null) {
                    Log.d(TAG, "Resolved $path via RSS user param → $channelId")
                    return Pair(channelId, title)
                } else if (channelId != null) {
                    Log.w(TAG, "RSS user param returned invalid channelId '$channelId' for $path — skipping")
                }
            }
        } catch (_: Exception) { }

        // 3. HTML scraping with consent-bypass cookies (fetchPageHtml, not fetchUrl)
        return try {
            val fullPath = when {
                path.startsWith("@")     -> path
                path.startsWith("user/") -> path
                else                     -> "@$path"
            }
            // fetchPageHtml carries SOCS/CONSENT cookies; fetchUrl does NOT and gets a consent gate
            val html = fetchPageHtml("https://www.youtube.com/$fullPath") ?: return null

            val channelId = Regex("\"channelId\":\"(UC[a-zA-Z0-9_\\-]{22})\"").find(html)?.groupValues?.get(1)
                ?: Regex("channel_id=(UC[a-zA-Z0-9_\\-]{22})").find(html)?.groupValues?.get(1)
                ?: Regex("<link[^>]+rel=\"canonical\"[^>]+href=\"https://www\\.youtube\\.com/channel/(UC[a-zA-Z0-9_\\-]{22})\"").find(html)?.groupValues?.get(1)
                ?: return null

            val title = Regex("<title>([^<]+) - YouTube</title>").find(html)?.groupValues?.get(1)?.trim()
                ?: Regex("<meta[^>]+property=\"og:title\"[^>]+content=\"([^\"]+)\"").find(html)?.groupValues?.get(1)
                ?: bare

            Log.d(TAG, "Resolved $path via HTML scraping → $channelId")
            Pair(channelId, title.replace("&amp;", "&").replace("&#39;", "'"))
        } catch (e: Exception) {
            Log.e(TAG, "resolveHandle HTML scraping failed for $path", e)
            null
        }
    }

    /**
     * Resolves an @handle to (channelId, channelTitle) via the InnerTube browse API.
     * This is the most reliable method — YouTube processes the browseId natively server-side,
     * no consent gates, no HTML scraping fragility.
     */
    private fun resolveHandleViaInnerTube(handle: String): Pair<String, String>? {
        val browseId = if (handle.startsWith("@")) handle
                       else "@${handle.removePrefix("user/")}"
        // No API key — InnerTube browse works without one as of 2025.
        val url  = "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false"
        val clientVersion = "2.20250527.01.00"
        val body = """{"context":{"client":{"hl":"en","gl":"US","clientName":"WEB","clientVersion":"$clientVersion"}},"browseId":"$browseId"}"""
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout    = TIMEOUT_MS
                requestMethod  = "POST"
                doOutput       = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/124.0.6367.155 Safari/537.36")
                setRequestProperty("X-YouTube-Client-Name",    "1")
                setRequestProperty("X-YouTube-Client-Version", clientVersion)
                setRequestProperty("Origin", "https://www.youtube.com")
                setRequestProperty("Referer", "https://www.youtube.com/")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "resolveHandleViaInnerTube HTTP $code for $browseId")
                return null
            }
            val json = conn.inputStream.bufferedReader().use { it.readText() }

            val channelId = Regex("\"channelId\":\"(UC[a-zA-Z0-9_\\-]{22})\"")
                .find(json)?.groupValues?.get(1) ?: return null

            val title = Regex("\"channelMetadataRenderer\":\\{\"title\":\"([^\"]+)\"")
                .find(json)?.groupValues?.get(1)
                ?: Regex("\"title\":\"([^\"]{2,100})\"").find(json)?.groupValues?.get(1)
                ?: browseId.removePrefix("@")

            val cleanTitle = title
                .replace("\\u0026", "&").replace("\\\\", "\\")
                .replace("\\\"", "\"").replace("&#39;", "'").trim()
            Log.d(TAG, "resolveHandleViaInnerTube: $browseId → $channelId ($cleanTitle)")
            Pair(channelId, cleanTitle)
        } catch (e: Exception) {
            Log.e(TAG, "resolveHandleViaInnerTube failed for $browseId", e)
            null
        } finally {
            conn?.disconnect()
        }
    }

    // -------------------------------------------------------------------------
    // XML helpers

    private fun extractFeedTitle(xml: String): String? {
        return try {
            val parser = Xml.newPullParser().also {
                it.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            }
            parser.setInput(xml.reader())
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "entry" -> return null
                        "title" -> return parser.nextText()
                    }
                }
                parser.next()
            }
            null
        } catch (e: Exception) {
            Log.e(TAG, "extractFeedTitle failed", e)
            null
        }
    }

    private fun extractChannelIdFromFeed(xml: String): String? {
        return try {
            val parser = Xml.newPullParser().also {
                it.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            }
            parser.setInput(xml.reader())
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "yt:channelId") {
                    return parser.nextText()
                }
                parser.next()
            }
            null
        } catch (e: Exception) {
            Log.e(TAG, "extractChannelIdFromFeed failed", e)
            null
        }
    }

    internal fun parseAtomFeed(xml: String, channelTitle: String): List<PolicyVideo> {
        val videos = mutableListOf<PolicyVideo>()
        try {
            val parser = Xml.newPullParser().also {
                it.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            }
            parser.setInput(xml.reader())
            var inEntry = false
            var videoId : String? = null
            var title   : String? = null

            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "entry"      -> { inEntry = true; videoId = null; title = null }
                        "yt:videoId" -> if (inEntry) videoId = parser.nextText()
                        "title"      -> if (inEntry && title == null) title = parser.nextText()
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "entry" && inEntry) {
                        val vid = videoId; val ttl = title
                        if (!vid.isNullOrBlank() && !ttl.isNullOrBlank()) {
                            videos.add(PolicyVideo(
                                id          = vid,
                                title       = ttl,
                                description = channelTitle,
                                category    = VideoCategory.OTHER
                            ))
                        }
                        inEntry = false
                    }
                }
                parser.next()
            }
        } catch (e: Exception) {
            Log.e(TAG, "parseAtomFeed failed", e)
        }
        return videos
    }

    // -------------------------------------------------------------------------

    private fun fetchUrl(urlString: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout          = TIMEOUT_MS
                readTimeout             = TIMEOUT_MS
                instanceFollowRedirects = true
                requestMethod           = "GET"
                setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 10; Pixel 4) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            }
            if (conn.responseCode == HttpURLConnection.HTTP_OK)
                conn.inputStream.bufferedReader().use { it.readText() }
            else {
                Log.w(TAG, "HTTP ${conn.responseCode} for $urlString")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "fetchUrl failed: $urlString", e)
            null
        } finally {
            conn?.disconnect()
        }
    }
}
