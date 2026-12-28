package com.example.questvr

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONObject
import java.net.URLEncoder

/** Hospeda a WebView e redireciona o desenho dela para uma textura OpenGL. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class WebPanelHost(activity: Activity, private val cfg: Settings) : FrameLayout(activity) {
    companion object {
        private val HOMES = listOf("https://www.google.com", "https://duckduckgo.com",
            "https://www.bing.com", "https://search.brave.com")
        private val QUERIES = listOf("https://www.google.com/search?q=", "https://duckduckgo.com/?q=",
            "https://www.bing.com/search?q=", "https://search.brave.com/search?q=")
        private const val IS_TEXT_FIELD = "(function(){var e=document.activeElement;return !!e&&" +
            "(e.tagName=='TEXTAREA'||e.isContentEditable||(e.tagName=='INPUT'&&" +
            "!/^(button|submit|checkbox|radio|range|file|color|image|reset)$/.test(e.type)))})()"
        const val WIDTH = 1200
        const val HEIGHT = 720
    }

    /** Chamado na thread de UI quando a URL muda. */
    var onUrlChanged: (String) -> Unit = {}

    /** Chamado na thread de UI quando o clique caiu num campo de texto. */
    var onTextField: () -> Unit = {}
    private val defaultAgent: String

    /** Maior tamanho 5:3 que cabe na tela: a página continua com 800x480 px CSS. */
    val viewWidth: Int
    val viewHeight: Int

    private var surface: Surface? = null
    private var running = false
    private var resumed = false
    private var active = false
    private val webView: WebView

    private val tick = object : Choreographer.FrameCallback {
        private var last = 0L
        override fun doFrame(now: Long) {
            if (!running) return
            val interval = if (cfg.int("webFps") == 1) 14_000_000L else 30_000_000L
            if (now - last > interval) { last = now; invalidate() }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        setWillNotDraw(false)
        // Densidade 240 dpi => a página enxerga 800x480 px CSS, bom para ler em VR.
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        activity.windowManager.defaultDisplay.getRealMetrics(metrics)
        val long = maxOf(metrics.widthPixels, metrics.heightPixels)
        val short = minOf(metrics.widthPixels, metrics.heightPixels)
        viewWidth = minOf(long, short * 5 / 3, 2000)
        viewHeight = viewWidth * 3 / 5
        val config = Configuration(activity.resources.configuration).apply { densityDpi = 240 * viewWidth / WIDTH }
        webView = object : WebView(activity.createConfigurationContext(config)) {
            // Impede o teclado do Android de cobrir a visão estéreo.
            override fun onCheckIsTextEditor() = false
            override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? = null
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = false
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme
                return scheme != "http" && scheme != "https" // bloqueia intent:, market: etc.
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                onUrlChanged(url)
            }
        }
        defaultAgent = webView.settings.userAgentString
        addView(webView, LayoutParams(viewWidth, viewHeight))
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true) // manter login
        configure()
        webView.loadUrl(home())
    }

    private fun home() = HOMES[cfg.int("search")]

    fun goHome() = post { webView.loadUrl(home()) }

    fun applySettings() = post { configure() }

    private fun configure() {
        val s = webView.settings
        s.textZoom = cfg.int("zoom")
        val js = cfg.on("js")
        val desktop = cfg.on("desktop")
        val agent = if (desktop) defaultAgent.replace(Regex("\\(Linux;[^)]*\\)"), "(X11; Linux x86_64)")
            .replace("Mobile ", "") else defaultAgent
        val changed = s.userAgentString != agent || s.javaScriptEnabled != js
        s.javaScriptEnabled = js
        s.userAgentString = agent
        if (changed && webView.url != null) webView.reload()
    }

    fun clearData() = post {
        // Não apaga o armazenamento local, onde o jogo guarda créditos.
        CookieManager.getInstance().removeAllCookies(null)
        webView.clearCache(true)
        webView.clearHistory()
    }

    fun attach(texture: SurfaceTexture) = post {
        surface?.release()
        texture.setDefaultBufferSize(viewWidth, viewHeight)
        surface = Surface(texture)
    }

    override fun draw(canvas: Canvas) {
        val target = surface ?: return
        if (!target.isValid) return
        val c = target.lockHardwareCanvas()
        try {
            c.drawColor(Color.WHITE)
            super.draw(c)
        } finally {
            target.unlockCanvasAndPost(c)
        }
    }

    fun resume() {
        resumed = true
        update()
    }

    fun pause() {
        resumed = false
        update()
    }

    /** O renderizador liga isto só enquanto o navegador ou o cinema aparecem. */
    fun setActive(on: Boolean) = post {
        if (!on) webView.evaluateJavascript(
            "document.querySelectorAll('video,audio').forEach(function(m){m.pause()})", null)
        active = on
        update()
    }

    private fun update() {
        val want = resumed && active
        if (want == running) return
        running = want
        if (want) {
            webView.onResume()
            Choreographer.getInstance().postFrameCallback(tick)
        } else {
            Choreographer.getInstance().removeFrameCallback(tick)
            webView.onPause()
        }
    }

    fun destroy() {
        surface?.release()
        surface = null
        removeView(webView)
        webView.destroy()
    }

    // As funções abaixo podem ser chamadas de qualquer thread.

    fun click(u: Float, v: Float) = post {
        webView.requestFocus()
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, u * viewWidth, v * viewHeight, 0)
        webView.dispatchTouchEvent(down)
        down.recycle()
        postDelayed({
            val up = MotionEvent.obtain(t, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                u * viewWidth, v * viewHeight, 0)
            webView.dispatchTouchEvent(up)
            up.recycle()
            if (cfg.on("autoKeyboard")) postDelayed({
                webView.evaluateJavascript(IS_TEXT_FIELD) { if (it == "true") onTextField() }
            }, 350)
        }, 60)
    }

    fun load(input: String) = post {
        val s = input.trim()
        if (s.isEmpty()) return@post
        val url = when {
            s.startsWith("http://") || s.startsWith("https://") -> s
            !s.contains(' ') && s.contains('.') -> "https://$s"
            else -> QUERIES[cfg.int("search")] + URLEncoder.encode(s, "UTF-8")
        }
        webView.loadUrl(url)
    }

    fun back() = post { if (webView.canGoBack()) webView.goBack() }
    fun forward() = post { if (webView.canGoForward()) webView.goForward() }
    fun reload() = post { webView.reload() }
    fun scroll(dy: Int) = post {
        // Funciona também em páginas que rolam um elemento interno.
        webView.evaluateJavascript(
            "(function(){var e=document.elementFromPoint(innerWidth/2,innerHeight/2);" +
                "while(e&&e!==document.body&&e!==document.documentElement){" +
                "if(e.scrollHeight>e.clientHeight+4&&/(auto|scroll)/.test(getComputedStyle(e).overflowY))" +
                "{e.scrollBy(0,$dy);return}e=e.parentElement}window.scrollBy(0,$dy)})()", null)
    }

    fun type(text: String) = post {
        webView.evaluateJavascript(
            "document.execCommand('insertText',false,${JSONObject.quote(text)})", null)
    }

    fun backspace() = post { webView.evaluateJavascript("document.execCommand('delete')", null) }

    fun enter() = post {
        webView.requestFocus()
        webView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        webView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    }
}
