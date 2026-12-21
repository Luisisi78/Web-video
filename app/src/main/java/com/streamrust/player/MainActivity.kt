package com.streamrust.player

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.*
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.net.URL

class MainActivity : ComponentActivity() {
    private lateinit var urlInput: EditText
    private lateinit var playButton: Button
    private lateinit var status: TextView
    private lateinit var playerView: PlayerView
    private lateinit var webView: WebView
    private lateinit var fallbackButton: Button
    private var player: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        setupPlayer()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(12))
            setBackgroundColor(0xFF101010.toInt())
        }
        root.addView(TextView(this).apply {
            text = "StreamRust"
            textSize = 23f
            setTextColor(0xFFFFFFFF.toInt())
        })

        urlInput = EditText(this).apply {
            hint = "Pega el enlace de la página"
            setSingleLine(true)
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF999999.toInt())
            setBackgroundColor(0xFF242424.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        root.addView(urlInput, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(16) })

        playButton = Button(this).apply {
            text = "REPRODUCIR"
            setOnClickListener { resolveAndPlay() }
        }
        root.addView(playButton, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })

        status = TextView(this).apply {
            text = "Pega un enlace para buscar una fuente de video."
            textSize = 13f
            setTextColor(0xFFBBBBBB.toInt())
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        playerView = PlayerView(this).apply {
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setBackgroundColor(0xFF000000.toInt())
        }
        root.addView(playerView, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12) })

        fallbackButton = Button(this).apply {
            text = "ABRIR PÁGINA EN MODO COMPATIBILIDAD"
            visibility = View.GONE
            setOnClickListener { openFallbackPage() }
        }
        root.addView(fallbackButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(8) })

        webView = WebView(this).apply {
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            settings.mediaPlaybackRequiresUserGesture = true
            webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean,
                    resultMsg: android.os.Message?): Boolean = false
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    return uri.scheme != "https" && uri.scheme != "http"
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    val script = """(function(){
                        const out=[];
                        document.querySelectorAll('video, video source, source').forEach(e=>{
                          const u=e.currentSrc||e.src;
                          if(u && /^https?:/i.test(u)) out.push(u);
                        });
                        return [...new Set(out)].join('\n');
                    })();"""
                    view?.evaluateJavascript(script) { value ->
                        val decoded = value?.removeSurrounding("\"")
                            ?.replace("\\n", "\n")?.replace("\\/", "/")
                        val found = decoded?.lines()?.firstOrNull { it.startsWith("http") }
                        if (!found.isNullOrBlank()) runOnUiThread { playMedia(found) }
                    }
                }
            }
        }
        root.addView(webView, LinearLayout.LayoutParams(1, 1))
        setContentView(root)
    }

    private fun setupPlayer() {
        player = ExoPlayer.Builder(this).build().also { exo ->
            playerView.player = exo
            exo.addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    status.text = "No se pudo reproducir: ${error.errorCodeName}"
                    fallbackButton.isVisible = true
                }
            })
        }
    }

    private fun resolveAndPlay() {
        val page = urlInput.text.toString().trim()
        if (!isValidHttpUrl(page)) {
            status.text = "Introduce una URL válida http:// o https://."
            return
        }
        playButton.isEnabled = false
        fallbackButton.isVisible = false
        status.text = "Analizando la página…"
        Thread {
            val result = runCatching { RustExtractor.extractCandidates(page) }
            runOnUiThread {
                playButton.isEnabled = true
                val candidates = result.getOrDefault("").lines()
                    .map { it.trim() }.filter { isValidHttpUrl(it) }.distinct()
                if (candidates.isNotEmpty()) {
                    playMedia(candidates.first())
                } else {
                    status.text = "No se encontró una fuente directa. Puede requerir JavaScript, sesión o usar protección."
                    fallbackButton.isVisible = true
                }
            }
        }.start()
    }

    private fun playMedia(mediaUrl: String) {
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
        player?.apply {
            setMediaItem(item)
            prepare()
            playWhenReady = true
        }
        webView.visibility = View.GONE
        webView.layoutParams = LinearLayout.LayoutParams(1, 1)
        playerView.visibility = View.VISIBLE
        status.text = "Preparando reproducción…"
        fallbackButton.isVisible = false
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openFallbackPage() {
        val page = urlInput.text.toString().trim()
        if (!isValidHttpUrl(page)) return
        playerView.visibility = View.GONE
        webView.layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(12)
        }
        webView.visibility = View.VISIBLE
        webView.loadUrl(page)
        status.text = "Modo compatibilidad: ventanas emergentes deshabilitadas."
    }

    private fun isValidHttpUrl(value: String): Boolean = runCatching {
        val uri = URL(value)
        (uri.protocol == "https" || uri.protocol == "http") && uri.host.isNotBlank()
    }.getOrDefault(false)

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        playerView.player = null
        player?.release()
        player = null
        webView.destroy()
        super.onDestroy()
    }
}
