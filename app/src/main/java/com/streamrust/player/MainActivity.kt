package com.streamrust.player

import android.annotation.SuppressLint
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {
    private lateinit var input: EditText
    private lateinit var status: TextView
    private lateinit var playerView: PlayerView
    private lateinit var webView: WebView
    private lateinit var root: LinearLayout
    private var player: ExoPlayer? = null
    private lateinit var chromeClient: WebChromeClient
    private var activePage = ""
    private val mediaStarted = AtomicBoolean(false)
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var originalSystemUi = 0

    private lateinit var filterManager: FilterListManager
    @Volatile private var adblockReady = false
    @Volatile private var blockedCount = 0
    private var queuedPage: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        filterManager = FilterListManager(applicationContext)
        configureWebView()
        configurePlayer()
        filterManager.initialize { ready, detail ->
            adblockReady = ready
            runOnUiThread {
                status.text = if (ready) "Protección activa · $detail" else "No se pudieron cargar filtros."
                queuedPage?.let { page ->
                    queuedPage = null
                    loadPageInWebView(page)
                }
            }
        }
    }

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
            setBackgroundColor(Color.rgb(16, 16, 16))
        }
        root.addView(TextView(this).apply {
            text = "StreamRust"
            textSize = 24f
            setTextColor(Color.WHITE)
        })

        input = EditText(this).apply {
            hint = "Pega el enlace de la página"
            textSize = 16f
            setSingleLine(true)
            isHorizontalScrollBarEnabled = false
            setTextColor(Color.WHITE)
            setHintTextColor(0xFFAAAAAA.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundColor(0xFF242424.toInt())
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            setHorizontallyScrolling(true)
            setOnEditorActionListener { _, action, _ ->
                if (action == android.view.inputmethod.EditorInfo.IME_ACTION_GO) {
                    resolveAndLoad(); true
                } else false
            }
        }
        root.addView(input, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(16) })

        val go = Button(this).apply {
            text = "REPRODUCIR"
            setOnClickListener { resolveAndLoad() }
        }
        root.addView(go, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })

        status = TextView(this).apply {
            text = "Pega un enlace para iniciar."
            textSize = 13f
            setTextColor(0xFFBBBBBB.toInt())
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        playerView = PlayerView(this).apply {
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setBackgroundColor(Color.BLACK)
        }
        root.addView(playerView, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })

        webView = WebView(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.BLACK)
        }
        root.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(10) })
        setContentView(root)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = false
            loadsImagesAutomatically = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = WebSettings.getDefaultUserAgent(this@MainActivity)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.addJavascriptInterface(MediaBridge(), "StreamRustBridge")

        chromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView?, isDialog: Boolean, isUserGesture: Boolean,
                resultMsg: android.os.Message?
            ): Boolean = false

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) return
                customView = view
                customViewCallback = callback
                originalSystemUi = window.decorView.systemUiVisibility
                window.decorView.systemUiVisibility = (
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
                (window.decorView as ViewGroup).addView(
                    view, ViewGroup.LayoutParams(-1, -1)
                )
            }

            override fun onHideCustomView() {
                customView?.let { (window.decorView as ViewGroup).removeView(it) }
                customView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                window.decorView.systemUiVisibility = originalSystemUi
            }
        }

        webView.webChromeClient = chromeClient
        if (androidx.webkit.WebViewFeature.isFeatureSupported(
                androidx.webkit.WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) {
            androidx.webkit.ServiceWorkerControllerCompat.getInstance().setServiceWorkerClient(
                object : androidx.webkit.ServiceWorkerClientCompat() {
                    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
                        val accept = request.requestHeaders["Accept"] ?: ""
                        val blocked = adblockReady && NativeAdblock.shouldBlock(
                            request.url.toString(), activePage, accept,
                            request.isForMainFrame, false
                        )
                        if (!blocked) return null
                        blockedCount++
                        return WebResourceResponse(
                            "text/plain", "utf-8", 204, "Blocked",
                            mapOf("Cache-Control" to "no-store"),
                            java.io.ByteArrayInputStream(ByteArray(0))
                        )
                    }
                }
            )
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val scheme = request?.url?.scheme?.lowercase(Locale.ROOT) ?: return true
                return scheme != "https" && scheme != "http"
            }

            override fun shouldInterceptRequest(
                view: WebView?, request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                val accept = request.requestHeaders["Accept"] ?: ""
                val blocked = adblockReady && NativeAdblock.shouldBlock(
                    uri.toString(), activePage, accept,
                    request.isForMainFrame, false
                )
                if (blocked) blockedCount++
                return if (blocked) {
                    WebResourceResponse(
                        "text/plain", "utf-8",
                        204, "Blocked", mapOf("Cache-Control" to "no-store"),
                        java.io.ByteArrayInputStream(ByteArray(0))
                    )
                } else null
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url.isNullOrBlank()) return
                injectMediaProbe()
                injectCosmeticFilters()
                status.text = "Protección activa · buscando video…"
            }
        }
    }

    private fun configurePlayer() {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(httpFactory)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .build().also { exo ->
                playerView.player = exo
                exo.addListener(object : androidx.media3.common.Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        status.text = "La fuente no pudo reproducirse (${error.errorCodeName}). Probando el reproductor de la página."
                        showWebView()
                    }
                })
            }
    }

    private fun resolveAndLoad() {
        val raw = input.text.toString().trim()
        val page = normalizeUrl(raw)
        if (page == null) {
            status.text = "Introduce una dirección web válida."
            return
        }
        input.setText(page)
        activePage = page
        mediaStarted.set(false)
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(input.windowToken, 0)
        player?.stop()
        status.text = "Analizando…"

        Thread {
            val candidates = runCatching { RustExtractor.extractCandidates(page) }
                .getOrDefault("")
                .lineSequence().map { it.trim() }
                .filter { isHttpUrl(it) }.distinct().toList()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (candidates.isNotEmpty()) {
                    playDirect(candidates.first(), page)
                } else if (!adblockReady) {
                    queuedPage = page
                    status.text = "Preparando bloqueador completo antes de abrir la página…"
                    showWebView()
                } else {
                    loadPageInWebView(page)
                }
            }
        }.start()
    }

    private fun loadPageInWebView(page: String) {
        activePage = page
        blockedCount = 0
        showWebView()
        webView.loadUrl(page)
        status.text = "Protección activa · cargando reproductor…"
    }

    private fun injectMediaProbe() {
        val js = """
        (function(){
          if (window.__streamRustProbeInstalled) return;
          window.__streamRustProbeInstalled = true;
          const seen = new Set();
          function scan(doc) {
            try {
              doc.querySelectorAll('video, video source, audio source').forEach(function(el) {
                const u = el.currentSrc || el.src || el.getAttribute('src');
                if (u && /^https?:/i.test(u) && !seen.has(u)) {
                  seen.add(u);
                  window.StreamRustBridge.onMediaFound(u, document.location.href);
                }
              });
              doc.querySelectorAll('iframe').forEach(function(frame) {
                try { if (frame.contentDocument) scan(frame.contentDocument); } catch(e) {}
              });
            } catch(e) {}
          }
          scan(document);
          const observer = new MutationObserver(function(){ scan(document); });
          observer.observe(document.documentElement, {childList:true, subtree:true, attributes:true});
          document.addEventListener('play', function(){ scan(document); }, true);
          setInterval(function(){ scan(document); }, 1800);
        })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private inner class MediaBridge {
        @JavascriptInterface
        fun onMediaFound(url: String, pageUrl: String) {
            if (!isHttpUrl(url) || mediaStarted.get()) return
            runOnUiThread {
                if (mediaStarted.compareAndSet(false, true)) {
                    playDirect(url, pageUrl.ifBlank { activePage })
                }
            }
        }
    }

    private fun playDirect(mediaUrl: String, pageUrl: String) {
        val cookie = runCatching { CookieManager.getInstance().getCookie(pageUrl) }.getOrNull()
        val headers = mutableMapOf(
            "User-Agent" to WebSettings.getDefaultUserAgent(this),
            "Referer" to pageUrl,
            "Accept" to "*/*"
        )
        if (!cookie.isNullOrBlank()) headers["Cookie"] = cookie

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(20000)
        val sourceFactory = DefaultMediaSourceFactory(this).setDataSourceFactory(httpFactory)
        player?.let { exo ->
            exo.stop()
            val mime = when {
                mediaUrl.contains(".m3u8", true) -> MimeTypes.APPLICATION_M3U8
                mediaUrl.contains(".mpd", true) -> MimeTypes.APPLICATION_MPD
                mediaUrl.substringBefore('?').endsWith(".mp4", true) -> MimeTypes.VIDEO_MP4
                else -> null
            }
            val item = MediaItem.Builder().setUri(Uri.parse(mediaUrl)).apply {
                if (mime != null) setMimeType(mime)
            }.build()
            // Replace source factory to attach page cookies/referer to this request.
            val replacement = ExoPlayer.Builder(this)
                .setMediaSourceFactory(sourceFactory)
                .build()
            replacement.addListener(object : androidx.media3.common.Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    status.text = "No se pudo reproducir la fuente (${error.errorCodeName})."
                    showWebView()
                }
            })
            playerView.player = null
            exo.release()
            player = replacement
            playerView.player = replacement
            replacement.setMediaItem(item)
            replacement.prepare()
            replacement.playWhenReady = true
            webView.visibility = View.GONE
            playerView.visibility = View.VISIBLE
            status.text = "Reproduciendo video."
        }
    }

    private fun showWebView() {
        playerView.visibility = View.GONE
        webView.visibility = View.VISIBLE
    }

    private fun normalizeUrl(raw: String): String? {
        if (raw.isBlank()) return null
        val candidate = if (raw.startsWith("http://", true) || raw.startsWith("https://", true))
            raw else "https://$raw"
        return if (isHttpUrl(candidate)) candidate else null
    }

    private fun isHttpUrl(value: String): Boolean = runCatching {
        val u = URL(value)
        (u.protocol.equals("http", true) || u.protocol.equals("https", true)) &&
            !u.host.isNullOrBlank()
    }.getOrDefault(false)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onBackPressed() {
        if (customView != null) {
            chromeClient.onHideCustomView()
        } else if (webView.visibility == View.VISIBLE) {
            webView.visibility = View.GONE
            playerView.visibility = View.VISIBLE
        } else {
            super.onBackPressed()
        }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        playerView.player = null
        player?.release()
        player = null
        webView.removeJavascriptInterface("StreamRustBridge")
        webView.destroy()
        super.onDestroy()
    }
}
