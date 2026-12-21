package com.streamrust.player

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var urlInput: EditText
    private lateinit var status: TextView
    private lateinit var playerView: PlayerView
    private var player: ExoPlayer? = null
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var ytDlp: YtDlpExtractor
    private var currentPage = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        configurePlayer()
        ytDlp = YtDlpExtractor(this)
        status.text = "Inicializando extractor…"
        worker.execute {
            val result = runCatching { ytDlp.initialize() }
            runOnUiThread {
                status.text = result.fold(
                    onSuccess = { "Extractor listo. Pega un enlace para reproducir." },
                    onFailure = { "No se pudo iniciar yt-dlp: ${it.message ?: it.javaClass.simpleName}" }
                )
            }
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            setBackgroundColor(Color.rgb(16, 16, 16))
        }
        root.addView(TextView(this).apply {
            text = "StreamRust"
            textSize = 25f
            setTextColor(Color.WHITE)
        })
        urlInput = EditText(this).apply {
            hint = "Pega el enlace de la página"
            textSize = 16f
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(0xFFAAAAAA.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(0xFF242424.toInt())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setHorizontallyScrolling(true)
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_GO) { extractAndPlay(); true } else false
            }
        }
        root.addView(urlInput, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(18) })

        root.addView(Button(this).apply {
            text = "REPRODUCIR"
            setOnClickListener { extractAndPlay() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })

        status = TextView(this).apply {
            text = "Pega un enlace. La página no se mostrará."
            textSize = 13f
            setTextColor(0xFFBBBBBB.toInt())
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        playerView = PlayerView(this).apply {
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setBackgroundColor(Color.BLACK)
        }
        root.addView(playerView, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12) })
        setContentView(root)
    }

    private fun configurePlayer() {
        val factory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(25000)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(factory))
            .build().also { exo ->
                playerView.player = exo
                exo.addListener(object : androidx.media3.common.Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        status.text = "No se pudo reproducir la fuente (${error.errorCodeName})."
                    }
                })
            }
    }

    private fun extractAndPlay() {
        val page = normalizeUrl(urlInput.text.toString().trim()) ?: run {
            status.text = "Introduce un enlace http o https válido."
            return
        }
        currentPage = page
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlInput.windowToken, 0)
        player?.stop()
        status.text = "Extrayendo la fuente multimedia sin cargar la página…"

        worker.execute {
            // Cadena: yt-dlp -> extractor web (iframes/APIs JSON/media
            // embebido con Referer y cookies) -> candidatos Rust.
            val ytError = StringBuilder()
            val media = runCatching { ytDlp.extract(page) }
                .onFailure { ytError.append(it.message ?: "yt-dlp no compatible") }
                .getOrNull()
            val web = if (media == null) {
                runCatching { WebExtractor.extract(page) }
                    .onFailure { ytError.append(" · Web: ${it.message}") }
                    .getOrNull()
            } else null
            val rustDirect = if (media == null && web == null) {
                runCatching { RustExtractor.extractCandidates(page) }
                    .getOrDefault("")
                    .lineSequence().map { it.trim() }
                    .firstOrNull { it.startsWith("https://") || it.startsWith("http://") }
            } else null
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when {
                    media != null -> playSource(media.url, page, media.headers, media.title)
                    web != null -> playSource(
                        web.url, web.headers["Referer"] ?: page, web.headers,
                        "${web.title} (${web.via})"
                    )
                    rustDirect != null -> playSource(
                        rustDirect, page,
                        mapOf("Referer" to page),
                        "Fuente directa detectada por Rust"
                    )
                    else -> status.text =
                        "No se encontró una fuente compatible: $ytError"
                }
            }
        }
    }

    private fun playSource(
        mediaUrl: String,
        referer: String,
        extractedHeaders: Map<String, String>,
        title: String
    ) {
        val headers = extractedHeaders.toMutableMap()
        headers.putIfAbsent("Referer", referer)
        headers.putIfAbsent(
            "User-Agent",
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
        )
        val http = DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(25000)
        val sourceFactory = DefaultMediaSourceFactory(this).setDataSourceFactory(http)
        val replacement = ExoPlayer.Builder(this).setMediaSourceFactory(sourceFactory).build()
        playerView.player?.release()
        player = replacement
        playerView.player = replacement
        replacement.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                status.text = "La fuente se extrajo, pero Media3 no pudo reproducirla (${error.errorCodeName})."
            }
        })
        val lower = mediaUrl.lowercase()
        val mime = when {
            lower.contains(".m3u8") -> MimeTypes.APPLICATION_M3U8
            lower.contains(".mpd") -> MimeTypes.APPLICATION_MPD
            lower.substringBefore('?').endsWith(".mp4") -> MimeTypes.VIDEO_MP4
            else -> null
        }
        val item = MediaItem.Builder().setUri(Uri.parse(mediaUrl)).apply {
            if (mime != null) setMimeType(mime)
        }.build()
        replacement.setMediaItem(item)
        replacement.prepare()
        replacement.playWhenReady = true
        status.text = "$title · reproducción directa sin cargar la página."
    }

    private fun normalizeUrl(raw: String): String? {
        if (raw.isBlank()) return null
        val value = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) raw else "https://$raw"
        return runCatching {
            val url = URL(value)
            if ((url.protocol == "http" || url.protocol == "https") && url.host.isNotBlank()) value else null
        }.getOrNull()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        playerView.player = null
        player?.release()
        player = null
        worker.shutdownNow()
        super.onDestroy()
    }
}
