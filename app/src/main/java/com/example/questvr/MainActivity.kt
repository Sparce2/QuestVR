package com.example.questvr

import android.app.Activity
import android.content.Intent
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout

class MainActivity : Activity() {
    private lateinit var glView: GLSurfaceView
    private lateinit var web: WebPanelHost
    private lateinit var tracker: HeadTracker
    private lateinit var renderer: VrRenderer
    private lateinit var cfg: Settings
    private var downTime = 0L
    private var stickScrollAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashReport.take(this)?.let { report ->
            startActivity(Intent(this, CrashActivity::class.java).putExtra("report", report))
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        // Impede o teclado do celular de abrir sobre a visão VR.
        window.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)

        cfg = Settings(this)
        tracker = HeadTracker(this)
        glView = GLSurfaceView(this)
        web = WebPanelHost(this, cfg)
        renderer = VrRenderer(this, glView, web, tracker, cfg)

        glView.setEGLContextClientVersion(2)
        glView.preserveEGLContextOnPause = true
        glView.setRenderer(renderer)

        // A WebView fica ATRÁS da GLSurfaceView: ela é desenhada numa textura.
        val root = FrameLayout(this)
        root.addView(web, FrameLayout.LayoutParams(web.viewWidth, web.viewHeight))
        root.addView(glView, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        applyScreen()
    }

    /** Brilho e taxa de atualização escolhidos em Ajustes > Tela. */
    @Suppress("DEPRECATION")
    fun applyScreen() {
        val level = cfg.int("screen")
        val attributes = window.attributes
        attributes.screenBrightness = if (level == 0) -1f else level * 0.25f
        val fastest = windowManager.defaultDisplay.supportedModes.maxOf { it.refreshRate }
        attributes.preferredRefreshRate = if (cfg.on("refresh")) fastest else 0f
        window.attributes = attributes
        window.setSustainedPerformanceMode(cfg.on("sustain"))
    }

    override fun onResume() {
        super.onResume()
        if (!::renderer.isInitialized) return
        hideSystemBars()
        tracker.start()
        glView.onResume()
        web.resume()
        renderer.pauseAudio(false)
        glView.queueEvent { renderer.onReturn() }
    }

    override fun onPause() {
        if (!::renderer.isInitialized) return super.onPause()
        renderer.pcGamepad.reset()
        renderer.pauseAudio(true)
        web.pause()
        glView.onPause()
        tracker.stop()
        super.onPause()
    }

    override fun onDestroy() {
        if (!::renderer.isInitialized) return super.onDestroy()
        renderer.shutdownPc()
        web.destroy()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        }
    }

    /** Toque na tela: curto = clicar onde olha; longo = recentralizar. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) downTime = ev.eventTime
        if (ev.actionMasked == MotionEvent.ACTION_UP) {
            val long = ev.eventTime - downTime > 600
            glView.queueEvent { if (long) renderer.recenter() else renderer.click() }
        }
        return true
    }

    /** Controle Bluetooth / gamepad. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Jogando no PC, o controle vai para o PC (Share + Options volta ao menu).
        if (renderer.pcCapturesGamepad && renderer.pcGamepad.isGamepad(event.source) &&
            renderer.pcGamepad.key(event)) return true
        var code = event.keyCode
        if (cfg.int("confirm") == 1) code = when (code) {
            KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_BUTTON_B
            KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BUTTON_A
            else -> code
        }
        val action: (() -> Unit)? = when (code) {
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER -> ({ renderer.click() })
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> ({ renderer.back() })
            KeyEvent.KEYCODE_BUTTON_Y -> ({ renderer.recenter() })
            KeyEvent.KEYCODE_BUTTON_X -> ({ renderer.action("keyboard") })
            KeyEvent.KEYCODE_BUTTON_START -> ({ renderer.action("theater") })
            KeyEvent.KEYCODE_BUTTON_L1 -> ({ renderer.action("back") })
            KeyEvent.KEYCODE_BUTTON_R1 -> ({ renderer.action("forward") })
            KeyEvent.KEYCODE_DPAD_UP -> ({ renderer.action("up") })
            KeyEvent.KEYCODE_DPAD_DOWN -> ({ renderer.action("down") })
            else -> null
        }
        // Teclas injetadas na página vão direto à WebView e não passam por aqui.
        if (action == null) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) glView.queueEvent(action)
        return true
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (renderer.pcCapturesGamepad && renderer.pcGamepad.isGamepad(ev.source) &&
            renderer.pcGamepad.motion(ev)) return true
        val y = ev.getAxisValue(MotionEvent.AXIS_Y)
        if (Math.abs(y) > 0.5f && ev.eventTime - stickScrollAt > 120) {
            stickScrollAt = ev.eventTime
            web.scroll((y * 120).toInt())
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }
}
