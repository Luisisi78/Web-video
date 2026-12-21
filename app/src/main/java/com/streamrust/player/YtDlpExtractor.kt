package com.streamrust.player

import android.content.Context
import com.chaquo.python.android.AndroidPlatform
import com.chaquo.python.PyObject
import com.chaquo.python.Python
import org.json.JSONObject

class YtDlpExtractor(private val context: Context) {
    data class ExtractedMedia(
        val url: String,
        val headers: Map<String, String>,
        val title: String
    )

    @Synchronized
    fun initialize(): String {
        return try {
            if (!Python.isStarted()) {
                Python.start(AndroidPlatform(context))
            }
            "Extractor listo"
        } catch (e: Exception) {
            "Error del extractor: ${e.message}"
        }
    }

    fun extract(pageUrl: String): ExtractedMedia {
        initialize()

        val py = Python.getInstance()

        // IMPORTANT: pass a real Python dict, not java.util.HashMap.
        // yt-dlp calls options.get(key, default); Java HashMap.get accepts one arg only.
        val options = py.getBuiltins().callAttr("dict")
        val optionMap = options.asMap()
        optionMap[PyObject.fromJava("quiet")] = PyObject.fromJava(true)
        optionMap[PyObject.fromJava("no_warnings")] = PyObject.fromJava(true)
        optionMap[PyObject.fromJava("noplaylist")] = PyObject.fromJava(true)
        optionMap[PyObject.fromJava("skip_download")] = PyObject.fromJava(true)
        optionMap[PyObject.fromJava("format")] = PyObject.fromJava("best")
        optionMap[PyObject.fromJava("extract_flat")] = PyObject.fromJava(false)

        val ytdlpModule = py.getModule("yt_dlp")
        val ytdlpClass = ytdlpModule.get("YoutubeDL") ?: throw IllegalStateException("yt-dlp no disponible")
        val ydl = ytdlpClass.call(options)

        // download=false returns metadata and media URLs without downloading the video.
        val info: PyObject = ydl.callAttr("extract_info", pageUrl, false)
        val sanitized = ydl.callAttr("sanitize_info", info)
        val jsonText = py.getModule("json")
            .callAttr("dumps", sanitized).toString()
        val json = JSONObject(jsonText)

        val title = json.optString("title", "Video")
        val direct = json.optString("url", "")
        val formats = json.optJSONArray("formats")
        val candidates = mutableListOf<JSONObject>()

        if (direct.startsWith("http")) {
            candidates += JSONObject().put("url", direct)
                .put("http_headers", json.optJSONObject("http_headers") ?: JSONObject())
                .put("protocol", json.optString("protocol"))
                .put("format_id", json.optString("format_id"))
        }

        if (formats != null) {
            for (i in 0 until formats.length()) {
                val f = formats.optJSONObject(i) ?: continue
                val u = f.optString("url", "")
                if (!u.startsWith("http")) continue
                val protocol = f.optString("protocol").lowercase()
                val vcodec = f.optString("vcodec")
                if (vcodec == "none") continue
                if (protocol.contains("m3u8") || protocol.contains("http") ||
                    protocol.contains("dash") || protocol.contains("https")) {
                    candidates += f
                }
            }
        }

        val selected = candidates.maxByOrNull { f ->
            val height = f.optInt("height", 0)
            val bitrate = f.optDouble("tbr", 0.0)
            val protocol = f.optString("protocol").lowercase()
            val streamBonus = if (protocol.contains("m3u8") || protocol.contains("dash")) 100000.0 else 0.0
            streamBonus + height * 100.0 + bitrate
        } ?: throw IllegalStateException("yt-dlp no devolvió una URL multimedia reproducible.")

        val headersJson = selected.optJSONObject("http_headers")
            ?: json.optJSONObject("http_headers") ?: JSONObject()
        val headers = mutableMapOf<String, String>()
        val keys = headersJson.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = headersJson.optString(key)
            if (value.isNotBlank()) headers[key] = value
        }
        return ExtractedMedia(selected.getString("url"), headers, title)
    }
}
