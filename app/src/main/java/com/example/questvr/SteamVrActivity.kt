package com.example.questvr

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.min

/** Modo SteamVR: o celular aparece como óculos no programa ALVR do PC. */
class SteamVrActivity : Activity() {
    private lateinit var tracker: HeadTracker
    private lateinit var controllers: VrControllers
    private var renderer: SteamRenderer? = null
    private val drawThread = HandlerThread("questvr-steam-draw")
    private lateinit var draw: Handler
    private val frame = object : Runnable {
        override fun run() {
            renderer?.drawFrame()
            draw.post(this)  // o swap já espera o quadro da tela
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        tracker = HeadTracker(this).also { it.predictionSeconds = 0.05f }
        val pose = VrPose(tracker)
        controllers = VrControllers(onRecenter = pose::recenter, onExit = ::finish)

        @Suppress("DEPRECATION")
        val display = windowManager.defaultDisplay
        val size = android.graphics.Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        val eyeSize = min(size.x, size.y)
        // Os desenhos do ALVR exigem OpenGL ES 3.1; sem isso o processo seria abortado.
        val gles = getSystemService(android.app.ActivityManager::class.java)
            .deviceConfigurationInfo.reqGlEsVersion
        if (gles < 0x30001) {
            Toast.makeText(this, "Este aparelho não tem OpenGL ES 3.1, exigido pelo modo SteamVR.",
                Toast.LENGTH_LONG).show()
            finish()
            return
        }
        try {
            @Suppress("DEPRECATION")
            AlvrNative.initialize(this, eyeSize, eyeSize, display.refreshRate.coerceIn(60f, 90f))
        } catch (e: LinkageError) {
            // Na segunda tentativa o Java lança NoClassDefFoundError em vez de UnsatisfiedLinkError.
            android.util.Log.e("QuestVR", "Falha ao carregar o ALVR", e)
            Toast.makeText(this, "Este aparelho não é compatível com o modo SteamVR.",
                Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val steam = SteamRenderer(this, Settings(this), pose, controllers, eyeSize)
        renderer = steam
        drawThread.start()
        draw = Handler(drawThread.looper)

        val view = SurfaceView(this)
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) {
                draw.post {
                    draw.removeCallbacks(frame)
                    AlvrNative.detachWindow()
                    steam.resize(w, h)
                    if (steam.attach(holder.surface)) draw.post(frame)
                }
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) = onDrawThread {
                draw.removeCallbacks(frame)
                AlvrNative.detachWindow()
            }
        })
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> controllers.tap(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> controllers.tap(false)
            }
            true
        }
        setContentView(view)
        hideBars()
        Toast.makeText(this, "No PC, abra o ALVR e clique em Trust neste aparelho.",
            Toast.LENGTH_LONG).show()
    }

    @Suppress("DEPRECATION")
    private fun hideBars() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    /** Roda na thread de desenho e espera terminar. */
    private fun onDrawThread(block: () -> Unit) {
        val done = CountDownLatch(1)
        draw.post { block(); done.countDown() }
        done.await(2, TimeUnit.SECONDS)
    }

    override fun onResume() {
        super.onResume()
        if (renderer == null) return
        tracker.start()
        AlvrNative.resume()
    }

    override fun onPause() {
        if (renderer != null) {
            controllers.releaseAll()
            AlvrNative.pause()
            tracker.stop()
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (renderer != null) {
            onDrawThread {
                draw.removeCallbacks(frame)
                renderer?.release()
                AlvrNative.detachWindow()
            }
            drawThread.quitSafely()
            AlvrNative.destroy()
        }
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent) =
        controllers.key(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent) =
        controllers.motion(event) || super.dispatchGenericMotionEvent(event)
}
