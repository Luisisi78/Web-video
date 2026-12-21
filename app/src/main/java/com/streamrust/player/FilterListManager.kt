package com.streamrust.player

import android.content.Context
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Downloads maintained filter subscriptions and initializes the Brave Rust engine.
 * Cached rules are loaded first so a previously used installation is protected immediately.
 */
class FilterListManager(private val context: Context) {
    private val prefs = context.getSharedPreferences("filter_lists", Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor()

    private val sources = listOf(
        "https://easylist.to/easylist/easylist.txt",
        "https://easylist.to/easylist/easyprivacy.txt",
        "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt",
        "https://filters.adtidy.org/extension/ublock/filters/2.txt",
        "https://filters.adtidy.org/extension/ublock/filters/3.txt",
        "https://filters.adtidy.org/extension/ublock/filters/11.txt",
        "https://easylist.to/easylist/fanboy-annoyance.txt"
    )

    fun initialize(onReady: (Boolean, String) -> Unit) {
        executor.execute {
            var combined = prefs.getString("combined_rules", "").orEmpty()
            if (combined.isNotBlank()) {
                val ready = runCatching { NativeAdblock.init(combined) }.getOrDefault(false)
                onReady(ready, "filtros guardados")
            }

            val downloaded = mutableListOf<String>()
            for (source in sources) {
                runCatching {
                    val conn = URL(source).openConnection() as HttpURLConnection
                    conn.connectTimeout = 9000
                    conn.readTimeout = 15000
                    conn.setRequestProperty("User-Agent", "StreamRust/4 Android")
                    conn.instanceFollowRedirects = true
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    conn.disconnect()
                    if (body.length > 1000 && body.startsWith("[").not()) downloaded += body
                }
            }

            if (downloaded.isNotEmpty()) {
                combined = downloaded.joinToString("\n\n")
                prefs.edit().putString("combined_rules", combined).apply()
                val ready = runCatching { NativeAdblock.init(combined) }.getOrDefault(false)
                onReady(ready, "${downloaded.size} listas actualizadas")
            } else if (combined.isBlank()) {
                onReady(false, "sin conexión para descargar filtros")
            }
        }
    }
}
