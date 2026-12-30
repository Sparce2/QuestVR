package com.example.questvr

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max

/** Roda os jogos de assets (Cidade em Conflito e Mundo de Blocos) em tela cheia, já em modo VR. */
class GameActivity : Activity() {
    companion object {
        /** Pasta do jogo dentro de assets: "game" (tiro) ou "mundo" (blocos). */
        const val EXTRA_GAME = "jogo"
        private const val HOST = "appassets.androidplatform.net"
        /** Controle "virtual" no formato padrão da Gamepad API, alimentado pelo Android. */
        private const val SHIM = "<script>window.__pad={connected:false,axes:[0,0,0,0]," +
            "buttons:Array.from({length:17},function(){return{pressed:false,value:0}})};" +
            "navigator.getGamepads=function(){return[window.__pad]};</script>"
    }

    private lateinit var web: WebView
    private var game = "game"
    private val keys = BooleanArray(17)
    private val axes = FloatArray(4)
    private var hatX = 0f
    private var hatY = 0f
    private var leftTrigger = 0f
    private var rightTrigger = 0f

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setSustainedPerformanceMode(Settings(this).on("sustain"))
        if (intent.getStringExtra(EXTRA_GAME) == "mundo") game = "mundo"
        web = WebView(this)
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true // créditos e calibração
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url
                if (url.host != HOST) return null
                val path = url.path?.removePrefix("/") ?: return null
                return try {
                    var stream = assets.open(path)
                    if (path == "$game/index.html") {
                        val html = stream.bufferedReader().use { it.readText() }
                        stream = ByteArrayInputStream(html.replaceFirst("<head>", "<head><script>window.APP_CFG=${Settings(this@GameActivity).gameConfig()};</script>$SHIM").toByteArray())
                    }
                    val mime = when (path.substringAfterLast('.')) {
                        "html" -> "text/html"
                        "js" -> "application/javascript"
                        "css" -> "text/css"
                        else -> "application/octet-stream"
                    }
                    WebResourceResponse(mime, "utf-8", stream)
                } catch (e: IOException) {
                    null
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                request.url.host != HOST

            override fun onPageFinished(view: WebView, url: String) {
                // O tiro já tem modo VR; o de blocos recebe o nosso depois que o jogo carrega.
                val start = if (game == "mundo")
                    "if(!window.VR){var s=document.createElement('script');s.src='vr.js';document.body.appendChild(s)}"
                else "setTimeout(function(){document.getElementById('btnVR').click()},500)"
                view.evaluateJavascript(start, null)
            }
        }
        setContentView(web)
        web.loadUrl("https://$HOST/$game/index.html")
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
    }

    override fun onPause() {
        // O jogo de blocos salva de 15 em 15 s; salva também ao sair.
        if (game == "mundo") web.evaluateJavascript("window.__v9&&window.__v9.autoSave()", null)
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val index = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> 0      // ✕
            KeyEvent.KEYCODE_BUTTON_B -> 1      // ○
            KeyEvent.KEYCODE_BUTTON_X -> 2      // □
            KeyEvent.KEYCODE_BUTTON_Y -> 3      // △
            KeyEvent.KEYCODE_BUTTON_L1 -> 4
            KeyEvent.KEYCODE_BUTTON_R1 -> 5
            KeyEvent.KEYCODE_BUTTON_L2 -> 6
            KeyEvent.KEYCODE_BUTTON_R2 -> 7
            KeyEvent.KEYCODE_BUTTON_SELECT -> 8 // SHARE
            KeyEvent.KEYCODE_BUTTON_START -> 9  // OPTIONS
            KeyEvent.KEYCODE_BUTTON_THUMBL -> 10
            KeyEvent.KEYCODE_BUTTON_THUMBR -> 11
            KeyEvent.KEYCODE_DPAD_UP -> 12
            KeyEvent.KEYCODE_DPAD_DOWN -> 13
            KeyEvent.KEYCODE_DPAD_LEFT -> 14
            KeyEvent.KEYCODE_DPAD_RIGHT -> 15
            else -> return super.dispatchKeyEvent(event)
        }
        keys[index] = event.action == KeyEvent.ACTION_DOWN
        send()
        return true // impede que ○ vire "voltar" e feche o jogo
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (!ev.isFromSource(InputDevice.SOURCE_JOYSTICK)) return super.dispatchGenericMotionEvent(ev)
        axes[0] = ev.getAxisValue(MotionEvent.AXIS_X)
        axes[1] = ev.getAxisValue(MotionEvent.AXIS_Y)
        axes[2] = ev.getAxisValue(MotionEvent.AXIS_Z)
        axes[3] = ev.getAxisValue(MotionEvent.AXIS_RZ)
        hatX = ev.getAxisValue(MotionEvent.AXIS_HAT_X)
        hatY = ev.getAxisValue(MotionEvent.AXIS_HAT_Y)
        leftTrigger = max(ev.getAxisValue(MotionEvent.AXIS_LTRIGGER), ev.getAxisValue(MotionEvent.AXIS_BRAKE))
        rightTrigger = max(ev.getAxisValue(MotionEvent.AXIS_RTRIGGER), ev.getAxisValue(MotionEvent.AXIS_GAS))
        send()
        return true
    }

    private var pending = false

    /** O controle gera centenas de eventos por segundo; o jogo só precisa de um por quadro. */
    private fun send() {
        if (pending) return
        pending = true
        Choreographer.getInstance().postFrameCallback { pending = false; flush() }
    }

    private fun flush() {
        val pressed = keys.copyOf()
        if (leftTrigger > 0.4f) pressed[6] = true
        if (rightTrigger > 0.4f) pressed[7] = true
        if (abs(hatY) > 0.5f) pressed[if (hatY < 0) 12 else 13] = true
        if (abs(hatX) > 0.5f) pressed[if (hatX < 0) 14 else 15] = true
        val buttons = pressed.joinToString(",") { "{pressed:$it,value:${if (it) 1 else 0}}" }
        web.evaluateJavascript(
            "if(window.__pad){__pad.connected=true;__pad.axes=[${axes.joinToString(",")}];__pad.buttons=[$buttons]}", null)
    }
}
