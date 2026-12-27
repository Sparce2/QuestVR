package com.example.questvr

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.os.SystemClock
import android.util.DisplayMetrics
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.atan2
import kotlin.math.min

/** Toda a lógica de cena e interação roda na thread GL. */
class VrRenderer(
    private val activity: Activity,
    private val view: GLSurfaceView,
    private val web: WebPanelHost,
    private val tracker: HeadTracker
) : GLSurfaceView.Renderer {

    private val prefs = activity.getPreferences(Context.MODE_PRIVATE)
    // Valores iniciais de calibração (ajustáveis dentro do VR).
    private var lensSeparationMm = prefs.getFloat("lens", 63f)
    private var distortion = prefs.getFloat("dist", 1f)
    private val screenToLensMm = 42f
    private val k1 = 0.34f
    private val k2 = 0.55f
    private val eyeTan = 1.2f // ~100° renderizados por olho
    private val eyeOffset = 0.032f

    private val toolbar = Ui.toolbar()
    private val browser = Ui.browser()
    private val theaterScreen = Ui.theater()
    private val theaterBar = Ui.theaterBar()
    private val dock = Ui.dock()
    private val keyboard = Ui.keyboard()
    private val panels = listOf(toolbar, browser, theaterScreen, theaterBar, dock, keyboard)

    private var theater = false
    private var typing = false
    private var editingAddress = false
    private var symbols = false
    private var shift = false
    private var gazeClick = true
    private var url = WebPanelHost.HOME
    private var draft = ""

    private var hit: Hit? = null
    private var targetKey: String? = null
    private var gazeStart = 0L
    private var fired = false
    private val anchor = FloatArray(3)
    private val forward = FloatArray(3)
    private var yaw = 0f
    private var recenterPending = true
    private var frames = 0

    private lateinit var skyProgram: Program
    private lateinit var panelProgram: Program
    private lateinit var webProgram: Program
    private lateinit var cursorProgram: Program
    private lateinit var lensProgram: Program
    private val quad = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)

    private var webTexture = 0
    private var surfaceTexture: SurfaceTexture? = null
    @Volatile private var webFrame = false
    private val texMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }

    private var width = 1
    private var height = 1
    private var eyeSize = 1024
    private val fbo = IntArray(2)
    private val fboTexture = IntArray(2)

    private val head = FloatArray(16)
    private val viewM = FloatArray(16)
    private val eyeView = FloatArray(16)
    private val projection = FloatArray(16)
    private val mvp = FloatArray(16)
    private val invRot = FloatArray(9)

    init {
        web.onUrlChanged = { u -> view.queueEvent { url = u; toolbar.dirty = true } }
        refresh()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        skyProgram = Program(Shaders.SKY_VS, Shaders.SKY_FS)
        panelProgram = Program(Shaders.PANEL_VS, Shaders.panelFs(false))
        webProgram = Program(Shaders.PANEL_VS, Shaders.panelFs(true))
        cursorProgram = Program(Shaders.CURSOR_VS, Shaders.CURSOR_FS)
        lensProgram = Program(Shaders.LENS_VS, Shaders.LENS_FS)

        for (p in panels) if (!p.isWeb) {
            p.texture = newTexture(GLES20.GL_TEXTURE_2D)
            p.dirty = true
        }
        webTexture = newTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        surfaceTexture?.release()
        surfaceTexture = SurfaceTexture(webTexture).also {
            it.setOnFrameAvailableListener { webFrame = true }
            web.attach(it)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w
        height = h
        eyeSize = min(h * 13 / 10, 1536)
        if (fbo[0] != 0 && GLES20.glIsFramebuffer(fbo[0])) {
            GLES20.glDeleteFramebuffers(2, fbo, 0)
            GLES20.glDeleteTextures(2, fboTexture, 0)
        }
        GLES20.glGenFramebuffers(2, fbo, 0)
        for (i in 0..1) {
            fboTexture[i] = newTexture(GLES20.GL_TEXTURE_2D)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGB, eyeSize, eyeSize, 0,
                GLES20.GL_RGB, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[i])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D, fboTexture[i], 0)
        }
        val near = 0.1f
        Matrix.frustumM(projection, 0, -near * eyeTan, near * eyeTan, -near * eyeTan, near * eyeTan, near, 50f)
    }

    private fun newTexture(target: Int): Int {
        val id = IntArray(1)
        GLES20.glGenTextures(1, id, 0)
        GLES20.glBindTexture(target, id[0])
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        return id[0]
    }

    override fun onDrawFrame(gl: GL10?) {
        if (webFrame) {
            webFrame = false
            surfaceTexture?.updateTexImage()
            surfaceTexture?.getTransformMatrix(texMatrix)
        }
        updateHead()
        updateGaze()
        for (p in panels) if (!p.isWeb && p.visible && p.dirty) upload(p)

        for (eye in 0..1) drawEye(eye)
        drawLenses()
    }

    private fun updateHead() {
        tracker.viewMatrix(head)
        // Recentraliza após o sensor estabilizar.
        if (recenterPending && ++frames > 30) {
            yaw = Math.toDegrees(atan2(-head[2].toDouble(), head[10].toDouble())).toFloat()
            recenterPending = false
        }
        Matrix.rotateM(viewM, 0, head, 0, -yaw, 0f, 1f, 0f)
        forward[0] = -viewM[2]
        forward[1] = -viewM[6]
        forward[2] = -viewM[10]
    }

    private fun upload(p: Panel) {
        val hover = hit?.takeIf { it.panel === p }?.button?.id
        val active = mutableSetOf<String>()
        if (gazeClick) active.add("gaze")
        if (typing) active.add("keyboard")
        if (shift) active.add("shift")
        if (editingAddress) active.add("address")
        p.paint(hover, if (editingAddress) "$draft|" else url, active)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, p.texture)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, p.bitmap!!, 0)
    }

    // ---------- Interação ----------

    private fun updateGaze() {
        val old = hit
        hit = panels.asSequence()
            .mapNotNull { it.hit(forward[0], forward[1], forward[2]) }
            .minByOrNull { it.distance }
        val now = SystemClock.uptimeMillis()
        val h = hit
        val key = when {
            h == null -> null
            h.button != null -> "${panels.indexOf(h.panel)}:${h.button.id}"
            h.panel.isWeb -> "web"
            else -> null
        }
        if (old?.button?.id != h?.button?.id) {
            old?.panel?.dirty = true
            h?.panel?.dirty = true
        }
        // Na página, o temporizador reinicia se o olhar se mover (> ~1,5°).
        val moved = key == "web" &&
            anchor[0] * forward[0] + anchor[1] * forward[1] + anchor[2] * forward[2] < 0.99966f
        if (key != targetKey || moved) {
            targetKey = key
            gazeStart = now
            fired = false
            forward.copyInto(anchor)
        }
        if (gazeClick || h?.button?.id == "gaze") {
            if (key != null && !fired && now - gazeStart >= dwell()) {
                fired = true
                click()
            }
        }
    }

    private fun dwell() = if (targetKey == "web") 2000L else 1300L

    fun click() {
        val h = hit ?: return
        val b = h.button
        if (b != null) action(b.id) else if (h.panel.isWeb) web.click(h.u, h.v)
    }

    fun back() {
        when {
            typing -> action("close")
            theater -> action("theater")
            else -> web.back()
        }
    }

    fun recenter() {
        yaw = Math.toDegrees(atan2(-head[2].toDouble(), head[10].toDouble())).toFloat()
    }

    fun action(id: String) {
        when {
            id.startsWith("key:") -> {
                val s = id.substring(4)
                if (editingAddress) draft += s else web.type(s)
                if (shift) { shift = false; Ui.layoutKeys(keyboard, symbols, shift) }
            }
            id == "back" -> web.back()
            id == "forward" -> web.forward()
            id == "reload" -> web.reload()
            id == "game" -> activity.runOnUiThread {
                activity.startActivity(Intent(activity, GameActivity::class.java))
            }
            id == "home" -> web.load(WebPanelHost.HOME)
            id == "up" -> web.scroll(-300)
            id == "down" -> web.scroll(300)
            id == "address" -> { typing = true; editingAddress = true; draft = "" }
            id == "keyboard" -> { typing = !typing; editingAddress = false }
            id == "close" -> { typing = false; editingAddress = false }
            id == "shift" -> { shift = !shift; Ui.layoutKeys(keyboard, symbols, shift) }
            id == "symbols" -> { symbols = !symbols; Ui.layoutKeys(keyboard, symbols, shift) }
            id == "backspace" -> if (editingAddress) draft = draft.dropLast(1) else web.backspace()
            id == "enter" -> {
                if (editingAddress) web.load(draft) else web.enter()
                typing = false
                editingAddress = false
            }
            id == "theater" -> { theater = !theater; typing = false; editingAddress = false }
            id == "recenter" -> recenter()
            id == "gaze" -> gazeClick = !gazeClick
            id == "lensLess" -> calibrate(-1f, 0f)
            id == "lensMore" -> calibrate(1f, 0f)
            id == "distLess" -> calibrate(0f, -0.1f)
            id == "distMore" -> calibrate(0f, 0.1f)
        }
        refresh()
    }

    private fun calibrate(lens: Float, dist: Float) {
        lensSeparationMm = (lensSeparationMm + lens).coerceIn(54f, 74f)
        distortion = (distortion + dist).coerceIn(0f, 1.6f)
        prefs.edit().putFloat("lens", lensSeparationMm).putFloat("dist", distortion).apply()
    }

    private fun refresh() {
        toolbar.visible = !theater
        browser.visible = !theater
        theaterScreen.visible = theater
        theaterBar.visible = theater
        dock.visible = !theater && !typing
        keyboard.visible = typing
        if (keyboard.buttons.isEmpty()) Ui.layoutKeys(keyboard, symbols, shift)
        for (p in panels) p.dirty = true
    }

    // ---------- Desenho ----------

    private fun drawEye(eye: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[eye])
        GLES20.glViewport(0, 0, eyeSize, eyeSize)
        GLES20.glDisable(GLES20.GL_BLEND)
        val shiftX = if (eye == 0) eyeOffset else -eyeOffset

        // Céu: usa apenas a rotação (inversa = transposta).
        for (c in 0..2) for (r in 0..2) invRot[c * 3 + r] = viewM[r * 4 + c]
        skyProgram.use()
        GLES20.glUniformMatrix3fv(skyProgram.uniform("uInvRot"), 1, false, invRot, 0)
        GLES20.glUniform1f(skyProgram.uniform("uTan"), eyeTan)
        skyProgram.attribute("aPos", quad, 2, 2, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        viewM.copyInto(eyeView)
        eyeView[12] += shiftX
        Matrix.multiplyMM(mvp, 0, projection, 0, eyeView, 0)
        for (p in panels) if (p.visible) drawPanel(p)

        // Cursor preso à cabeça, na profundidade do que está sendo olhado.
        val d = (hit?.distance ?: 3f) * 0.96f
        Matrix.translateM(mvp, 0, projection, 0, shiftX, 0f, -d)
        Matrix.scaleM(mvp, 0, d * 0.018f, d * 0.018f, 1f)
        val counting = targetKey != null && !fired && gazeClick
        val progress = if (counting)
            ((SystemClock.uptimeMillis() - gazeStart) / dwell().toFloat()).coerceIn(0f, 1f) else 0f
        cursorProgram.use()
        GLES20.glUniformMatrix4fv(cursorProgram.uniform("uMvp"), 1, false, mvp, 0)
        GLES20.glUniform1f(cursorProgram.uniform("uProgress"), progress)
        cursorProgram.attribute("aPos", quad, 2, 2, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawPanel(p: Panel) {
        val program = if (p.isWeb) webProgram else panelProgram
        program.use()
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (p.isWeb) {
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, webTexture)
            GLES20.glUniformMatrix4fv(program.uniform("uTexMatrix"), 1, false, texMatrix, 0)
        } else {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, p.texture)
        }
        GLES20.glUniform1i(program.uniform("uTex"), 0)
        GLES20.glUniformMatrix4fv(program.uniform("uMvp"), 1, false, mvp, 0)
        GLES20.glUniform2f(program.uniform("uSize"), p.pw.toFloat(), p.ph.toFloat())
        GLES20.glUniform1f(program.uniform("uRadius"), if (p.isWeb) 36f else min(p.ph * 0.45f, 56f))
        program.attribute("aPos", p.mesh, 3, 5, 0)
        program.attribute("aUv", p.mesh, 2, 5, 3)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, p.vertexCount)
    }

    @Suppress("DEPRECATION")
    private fun drawLenses() {
        val dm = DisplayMetrics()
        activity.windowManager.defaultDisplay.getRealMetrics(dm)
        val halfW = width / dm.xdpi * 25.4f / 2
        val h = height / dm.ydpi * 25.4f

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        lensProgram.use()
        lensProgram.attribute("aPos", quad, 2, 2, 0)
        GLES20.glUniform1i(lensProgram.uniform("uTex"), 0)
        GLES20.glUniform2f(lensProgram.uniform("uViewMm"), halfW, h)
        GLES20.glUniform1f(lensProgram.uniform("uScreenToLens"), screenToLensMm)
        GLES20.glUniform1f(lensProgram.uniform("uTan"), eyeTan)
        GLES20.glUniform2f(lensProgram.uniform("uK"), k1 * distortion, k2 * distortion)
        for (eye in 0..1) {
            val cx = if (eye == 0) halfW - lensSeparationMm / 2 else lensSeparationMm / 2
            GLES20.glViewport(eye * width / 2, 0, width / 2, height)
            GLES20.glUniform2f(lensProgram.uniform("uCenterMm"), cx, h / 2)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTexture[eye])
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
    }
}
