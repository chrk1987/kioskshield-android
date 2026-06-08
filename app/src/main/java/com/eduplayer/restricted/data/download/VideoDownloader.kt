package com.android.kiosk.data.download

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class StreamFormat(
    val itag: Int,
    val qualityLabel: String,
    val url: String,
    val contentLength: Long = 0L
)

object VideoDownloader {

    private const val TAG             = "VideoDownloader"
    private const val PREFS_DOWNLOADS = "edu_downloads"
    private const val TIMEOUT_MS      = 15_000
    private const val INNERTUBE_KEY   = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"

    private val QUALITY_ORDER = listOf("144p", "240p", "360p", "480p", "720p", "1080p")

    private data class ClientConfig(
        val name: String,
        val version: String,
        val androidSdkVersion: Int = 0
    )

    private val CLIENTS = listOf(
        ClientConfig("ANDROID_TESTSUITE", "1.9", 30),
        ClientConfig("ANDROID_VR", "1.57.29", 30),
        ClientConfig("IOS", "19.29.1"),
        ClientConfig("TVHTML5_SIMPLY_EMBEDDED_PLAYER", "2.0")
    )

    // -------------------------------------------------------------------------
    // Public API

    /** Returns available muxed MP4 stream formats for the given video, sorted lowest → highest. */
    suspend fun getFormats(videoId: String): List<StreamFormat> = withContext(Dispatchers.IO) {
        for (client in CLIENTS) {
            try {
                val json = fetchPlayerJson(videoId, client) ?: continue
                val formats = parseFormats(json)
                if (formats.isNotEmpty()) {
                    Log.i(TAG, "getFormats: got ${formats.size} formats via ${client.name}")
                    return@withContext formats
                }
                Log.d(TAG, "${client.name} got 200 but empty formats for $videoId")
            } catch (e: Exception) {
                Log.w(TAG, "getFormats ${client.name} failed for $videoId", e)
            }
        }
        Log.w(TAG, "getFormats: all clients returned empty for $videoId")
        emptyList()
    }

    /** Enqueues the download via system DownloadManager and persists the download ID. */
    fun enqueueDownload(
        context: Context,
        format: StreamFormat,
        videoId: String,
        videoTitle: String
    ): Long {
        val safeTitle = videoTitle.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(160)
        val fileName  = "$safeTitle-${format.qualityLabel}.mp4"
        val request = DownloadManager.Request(Uri.parse(format.url)).apply {
            setTitle(videoTitle)
            setDescription("Downloading ${format.qualityLabel}…")
            setNotificationVisibility(
                DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
            )
            setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            addRequestHeader(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 11; Pixel 5) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
            )
            addRequestHeader("Referer", "https://www.youtube.com/")
        }
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val id = dm.enqueue(request)
        context.getSharedPreferences(PREFS_DOWNLOADS, Context.MODE_PRIVATE)
            .edit().putLong("dlid_$videoId", id).apply()
        Log.i(TAG, "Enqueued download $id for $videoId @ ${format.qualityLabel}")
        return id
    }

    fun getDownloadedFileUri(context: Context, videoId: String): Uri? {
        val prefs      = context.getSharedPreferences(PREFS_DOWNLOADS, Context.MODE_PRIVATE)
        val downloadId = prefs.getLong("dlid_$videoId", -1L)
        if (downloadId == -1L) return null

        val dm     = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val cursor = dm.query(DownloadManager.Query().setFilterById(downloadId))
        cursor.use {
            if (!it.moveToFirst()) return null
            val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            if (status != DownloadManager.STATUS_SUCCESSFUL) return null
            val uriStr = it.getString(
                it.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)
            ) ?: return null
            return Uri.parse(uriStr)
        }
    }

    // -------------------------------------------------------------------------
    // Private helpers

    private fun fetchPlayerJson(videoId: String, client: ClientConfig): String? {
        val url  = "https://www.youtube.com/youtubei/v1/player?key=$INNERTUBE_KEY&prettyPrint=false"
        val body = buildRequestBody(videoId, client)
        val userAgent = when (client.name) {
            "IOS" -> "com.google.ios.youtube/${client.version} (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X)"
            else  -> "com.google.android.youtube/${client.version} (Linux; U; Android 11) gzip"
        }

        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = TIMEOUT_MS
                readTimeout    = TIMEOUT_MS
                requestMethod  = "POST"
                doOutput       = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("X-Goog-Api-Format-Version", "2")
                setRequestProperty("X-Youtube-Bootstrap-Logged-In", "false")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode == HttpURLConnection.HTTP_OK)
                conn.inputStream.bufferedReader().use { it.readText() }
            else {
                Log.w(TAG, "Player API HTTP ${conn.responseCode} for $videoId via ${client.name}")
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "fetchPlayerJson ${client.name} failed for $videoId: ${e.javaClass.simpleName}: ${e.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun buildRequestBody(videoId: String, client: ClientConfig): String {
        return when (client.name) {
            "IOS" -> """{"videoId":"$videoId","context":{"client":{"clientName":"IOS","clientVersion":"${client.version}","deviceModel":"iPhone16,2","hl":"en","gl":"US","osName":"iPhone","osVersion":"17.5.1"}}}"""
            "TVHTML5_SIMPLY_EMBEDDED_PLAYER" -> """{"videoId":"$videoId","context":{"client":{"clientName":"TVHTML5_SIMPLY_EMBEDDED_PLAYER","clientVersion":"2.0","hl":"en","gl":"US"}}}"""
            else  -> """{"videoId":"$videoId","context":{"client":{"clientName":"${client.name}","clientVersion":"${client.version}","androidSdkVersion":${client.androidSdkVersion},"hl":"en","gl":"US","osName":"Android","osVersion":"11","platform":"MOBILE"}}}"""
        }
    }

    private data class PlayerResponse(
        @SerializedName("streamingData") val streamingData: StreamingData?
    )

    private data class StreamingData(
        @SerializedName("formats") val formats: List<YtFormat>?
    )

    private data class YtFormat(
        @SerializedName("itag")            val itag: Int = 0,
        @SerializedName("url")             val url: String? = null,
        @SerializedName("signatureCipher") val signatureCipher: String? = null,
        @SerializedName("mimeType")        val mimeType: String? = null,
        @SerializedName("qualityLabel")    val qualityLabel: String? = null,
        @SerializedName("contentLength")   val contentLength: String? = null
    )

    private fun parseFormats(json: String): List<StreamFormat> {
        val response = try {
            Gson().fromJson(json, PlayerResponse::class.java)
        } catch (e: Exception) {
            Log.e(TAG, "JSON parse failed", e)
            return emptyList()
        }
        val rawFormats = response.streamingData?.formats ?: return emptyList()
        return rawFormats
            .filter { it.url != null }
            .filter { it.mimeType?.startsWith("video/mp4") == true }
            .map { f ->
                StreamFormat(
                    itag          = f.itag,
                    qualityLabel  = f.qualityLabel ?: itagLabel(f.itag),
                    url           = f.url!!,
                    contentLength = f.contentLength?.toLongOrNull() ?: 0L
                )
            }
            .sortedBy { QUALITY_ORDER.indexOf(it.qualityLabel).takeIf { i -> i >= 0 } ?: 99 }
            .distinctBy { it.qualityLabel }
    }

    private fun itagLabel(itag: Int) = when (itag) {
        17   -> "144p"
        36   -> "240p"
        18   -> "360p"
        22   -> "720p"
        else -> "mp4"
    }
}
