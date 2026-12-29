package com.example.questvr

import android.app.Activity
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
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
    private var glView: GLSurfaceView? = null
    private var renderer: SteamRenderer? = null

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
        try {
            @Suppress("DEPRECATION")
            AlvrNative.initialize(this, eyeSize, eyeSize, display.refreshRate.coerceIn(60f, 90f))
        } catch (e: UnsatisfiedLinkError) {
            Toast.makeText(this, "Este aparelho não é compatível com o modo SteamVR.",
                Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val steam = SteamRenderer(this, Settings(this), pose, controllers, eyeSize)
        renderer = steam
        glView = GLSurfaceView(this).also {
            it.setEGLContextClientVersion(3)
            it.preserveEGLContextOnPause = true
            it.setRenderer(steam)
            it.setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> controllers.tap(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> controllers.tap(false)
                }
                true
            }
            setContentView(it)
        }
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

    override fun onResume() {
        super.onResume()
        val view = glView ?: return
        tracker.start()
        view.onResume()
        AlvrNative.resume()
    }

    override fun onPause() {
        glView?.let { view ->
            controllers.releaseAll()
            AlvrNative.pause()
            if (isFinishing) {
                // Os recursos de vídeo precisam ser liberados na thread GL.
                val done = CountDownLatch(1)
                view.queueEvent { renderer?.release(); done.countDown() }
                done.await(1, TimeUnit.SECONDS)
            }
            view.onPause()
            tracker.stop()
        }
        super.onPause()
    }

    override fun onDestroy() {
        if (glView != null && isFinishing) AlvrNative.destroy()
        super.onDestroy()
    }

    override fun dispatchKeyEvent(event: KeyEvent) =
        controllers.key(event) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent) =
        controllers.motion(event) || super.dispatchGenericMotionEvent(event)
}
