package com.example.questvr

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.view.Choreographer
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONObject
import java.net.URLEncoder

/** Hospeda a WebView e redireciona o desenho dela para uma textura OpenGL. */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class WebPanelHost(activity: Activity) : FrameLayout(activity) {
    companion object {
        const val WIDTH = 1200
        const val HEIGHT = 720
        const val HOME = "https://www.google.com"
    }

    /** Chamado na thread de UI quando a URL muda. */
    var onUrlChanged: (String) -> Unit = {}

    private var surface: Surface? = null
    private var running = false
    private val webView: WebView

    private val tick = object : Choreographer.FrameCallback {
        private var last = 0L
        override fun doFrame(now: Long) {
            if (!running) return
            if (now - last > 30_000_000L) { last = now; invalidate() } // ~30 fps
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    init {
        setWillNotDraw(false)
        // Densidade 240 dpi => a página enxerga 800x480 px CSS, bom para ler em VR.
        val config = Configuration(activity.resources.configuration).apply { densityDpi = 240 }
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
        addView(webView, LayoutParams(WIDTH, HEIGHT))
        webView.loadUrl(HOME)
    }

    fun attach(texture: SurfaceTexture) = post {
        surface?.release()
        texture.setDefaultBufferSize(WIDTH, HEIGHT)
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
        webView.onResume()
        running = true
        Choreographer.getInstance().postFrameCallback(tick)
    }

    fun pause() {
        running = false
        Choreographer.getInstance().removeFrameCallback(tick)
        webView.onPause()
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
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, u * WIDTH, v * HEIGHT, 0)
        webView.dispatchTouchEvent(down)
        down.recycle()
        postDelayed({
            val up = MotionEvent.obtain(t, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                u * WIDTH, v * HEIGHT, 0)
            webView.dispatchTouchEvent(up)
            up.recycle()
        }, 60)
    }

    fun load(input: String) = post {
        val s = input.trim()
        if (s.isEmpty()) return@post
        val url = when {
            s.startsWith("http://") || s.startsWith("https://") -> s
            !s.contains(' ') && s.contains('.') -> "https://$s"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(s, "UTF-8")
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
