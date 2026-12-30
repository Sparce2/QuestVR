package com.example.questvr

import android.app.Activity
import android.opengl.GLES30
import android.util.DisplayMetrics
import android.util.Log
import android.view.Surface
import org.json.JSONObject
import kotlin.concurrent.thread
import kotlin.math.atan
import kotlin.math.tan

/** Recebe a imagem da SteamVR pelo ALVR e desenha com a distorção das nossas lentes. */
class SteamRenderer(
    private val activity: Activity,
    private val cfg: Settings,
    private val pose: VrPose,
    private val controllers: VrControllers,
    private val eyeSize: Int
) {
    private lateinit var lens: Program
    private val quad = floats(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    private val metrics = DisplayMetrics()
    private var width = 1
    private var height = 1
    private var graphics = false
    private var lobby = IntArray(2)
    private var stream = IntArray(2)
    @Volatile private var streaming = false
    private var showingStream = false
    private var trackingThread: Thread? = null
    private val head = FloatArray(4)

    private val eyeTan = tan(Math.toRadians(cfg["fov"] / 2.0)).toFloat()
    private val half = atan(eyeTan)
    /** esquerda, direita, cima, baixo (radianos) */
    private val fov = floatArrayOf(-half, half, half, -half)
    private val ipd = 0.063f

    /** Todos os métodos abaixo rodam na mesma thread de desenho. */
    fun attach(surface: Surface): Boolean {
        if (!graphics) {
            AlvrNative.createGraphics(eyeSize, eyeSize)
            graphics = true
            lobby = AlvrNative.lobbyTextureIds()
        }
        if (!AlvrNative.attachWindow(surface)) return false
        if (!::lens.isInitialized) lens = Program(Shaders.LENS_VS, Shaders.LENS_FS)
        return true
    }

    fun resize(w: Int, h: Int) {
        width = w
        height = h
        @Suppress("DEPRECATION")
        activity.windowManager.defaultDisplay.getRealMetrics(metrics)
    }

    fun drawFrame() {
        handleEvents()
        pose.read(head)
        if (streaming && AlvrNative.renderStream(head, fov)) showingStream = true
        else if (!streaming) AlvrNative.renderLobby(head, fov, ipd)
        AlvrNative.bindContext()
        drawLenses(if (showingStream) stream else lobby)
        AlvrNative.swap()
    }

    private fun handleEvents() {
        while (true) {
            val event = AlvrNative.pollEvent() ?: return
            when (event[0]) {
                1 -> AlvrNative.updateHud()
                2 -> startStream(event[1], event[2], event[3], event[4] != 0)
                3 -> stopStream()
                4 -> createDecoder(event[1])
            }
        }
    }

    private fun video(): JSONObject? = runCatching {
        JSONObject(AlvrNative.settingsJson()).getJSONObject("video")
    }.onFailure { Log.w("QuestVR", "Configurações do ALVR ilegíveis", it) }.getOrNull()

    private fun startStream(w: Int, h: Int, refresh: Int, foveated: Boolean) {
        stopTracking()
        val f = video()?.optJSONObject("foveated_encoding")?.optJSONObject("Enabled")
        val foveation = if (foveated && f != null) floatArrayOf(
            f.optDouble("center_size_x").toFloat(), f.optDouble("center_size_y").toFloat(),
            f.optDouble("center_shift_x").toFloat(), f.optDouble("center_shift_y").toFloat(),
            f.optDouble("edge_ratio_x").toFloat(), f.optDouble("edge_ratio_y").toFloat()) else null
        stream = AlvrNative.startStream(w, h, foveation)
        streaming = true
        showingStream = false

        AlvrNative.sendViewParams(fov, ipd)
        val profile = AlvrNative.pathId("/interaction_profiles/oculus/touch_controller")
        AlvrNative.sendProfile(AlvrNative.pathId("/user/hand/left"), profile)
        AlvrNative.sendProfile(AlvrNative.pathId("/user/hand/right"), profile)
        activity.runOnUiThread { controllers.active = true }
        startTracking(if (refresh in 30..144) refresh else 60)
    }

    private fun stopStream() {
        stopTracking()
        streaming = false
        showingStream = false
        activity.runOnUiThread { controllers.active = false }
        AlvrNative.stopStream()
    }

    private fun createDecoder(codec: Int) {
        val video = video()
        val options = video?.optJSONArray("mediacodec_extra_options")
        val keys = ArrayList<String>()
        val types = ArrayList<Int>()
        val values = ArrayList<String>()
        for (i in 0 until (options?.length() ?: 0)) {
            val pair = options!!.optJSONArray(i) ?: continue
            val property = pair.optJSONObject(1) ?: continue
            val type = listOf("Float", "Int32", "Int64", "String").indexOf(
                property.optJSONObject("ty")?.optString("variant") ?: property.optString("ty"))
            val value = property.optString("value")
            val valid = when (type) {
                0 -> value.toFloatOrNull() != null
                1 -> value.toIntOrNull() != null
                2 -> value.toLongOrNull() != null
                3 -> true
                else -> false
            }
            if (!valid) continue
            keys.add(pair.optString(0)); types.add(type); values.add(value)
        }
        AlvrNative.createDecoder(codec,
            (video?.optDouble("max_buffering_frames", 2.0) ?: 2.0).toFloat(),
            (video?.optDouble("buffering_history_weight", 0.9) ?: 0.9).toFloat(),
            video?.optBoolean("force_software_decoder") ?: false,
            keys.toTypedArray(), types.toIntArray(), values.toTypedArray())
    }

    /** Manda a cabeça e as "mãos" para o PC, duas vezes por quadro. */
    private fun startTracking(refresh: Int) {
        val ids = longArrayOf(
            AlvrNative.pathId("/user/head"),
            AlvrNative.pathId("/user/hand/left"),
            AlvrNative.pathId("/user/hand/right"))
        trackingThread = thread(name = "questvr-steam-tracking") {
            val q = FloatArray(4)
            val poses = FloatArray(21)
            val interval = 1000L / (refresh * 2)
            while (!Thread.currentThread().isInterrupted) {
                pose.read(q)
                for (i in 0..2) q.copyInto(poses, i * 7)
                poses[4] = 0f; poses[5] = 1.6f; poses[6] = 0f
                // Sem sensores nas mãos: ficam à frente e seguem o olhar, para apontar menus.
                VrPose.rotate(q, -0.2f, -0.25f, -0.35f, poses, 11)
                VrPose.rotate(q, 0.2f, -0.25f, -0.35f, poses, 18)
                poses[12] += 1.6f
                poses[19] += 1.6f
                // Previsão: o quadro só aparece daqui a uns 50 ms.
                AlvrNative.sendTracking(System.nanoTime() + 50_000_000L, ids, poses)
                try { Thread.sleep(interval) } catch (_: InterruptedException) { return@thread }
            }
        }
    }

    private fun stopTracking() {
        trackingThread?.let {
            it.interrupt()
            it.join(500)
        }
        trackingThread = null
    }

    /** Chame na thread de desenho antes de fechar a tela. */
    fun release() {
        stopTracking()
        streaming = false
        if (graphics) AlvrNative.destroyGraphics()
        graphics = false
    }

    private fun drawLenses(textures: IntArray) {
        val halfW = width / metrics.xdpi * 25.4f / 2
        val h = height / metrics.ydpi * 25.4f
        // O ALVR mexe no estado do OpenGL: devolve tudo ao padrão.
        // O wgpu conta com o VAO dele continuar ligado: guarda e devolve.
        val vao = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_VERTEX_ARRAY_BINDING, vao, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindSampler(0, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glColorMask(true, true, true, true)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        lens.use()
        lens.attribute("aPos", quad, 2, 2, 0)
        GLES30.glUniform1i(lens.uniform("uTex"), 0)
        GLES30.glUniform2f(lens.uniform("uViewMm"), halfW, h)
        GLES30.glUniform1f(lens.uniform("uTan"), eyeTan)
        GLES30.glUniform2f(lens.uniform("uK"), 0.34f * cfg["dist"], 0.55f * cfg["dist"])
        GLES30.glUniform1f(lens.uniform("uScreenToLens"), 42f * cfg["imageSize"] / 100f)
        for (eye in 0..1) {
            val cx = if (eye == 0) halfW - cfg["lens"] / 2 else cfg["lens"] / 2
            GLES30.glViewport(eye * width / 2, 0, width / 2, height)
            GLES30.glUniform2f(lens.uniform("uCenterMm"), cx, h / 2 + cfg["offsetY"])
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textures[eye])
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(vao[0])
    }
}
