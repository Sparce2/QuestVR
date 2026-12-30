package com.example.questvr

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.media.AudioManager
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
import kotlin.concurrent.thread
import kotlin.math.asin
import kotlin.math.min
import kotlin.math.tan
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat

/** Toda a lógica de cena e interação roda na thread GL. */
class VrRenderer(
    private val activity: Activity,
    private val view: GLSurfaceView,
    private val web: WebPanelHost,
    private val tracker: HeadTracker,
    private val cfg: Settings
) : GLSurfaceView.Renderer {

    private enum class Screen { MENU, BROWSER, SETTINGS, APPS, PC }

    private val screenToLensMm = 42f
    private var eyeTan = 1.19f

    private val toolbar = Ui.toolbar()
    private val browser = Ui.browser()
    private val theaterScreen = Ui.theater()
    private val theaterBar = Ui.theaterBar()
    private val dock = Ui.dock()
    private val keyboard = Ui.keyboard()
    private val pcScreenPanel = Ui.pcScreen()
    private lateinit var pcBar: Panel
    private val fixed get() = listOf(toolbar, browser, theaterScreen, theaterBar, dock, keyboard, pcScreenPanel)
    private lateinit var menu: Panel
    private lateinit var settingsPanel: Panel
    private var panels = fixed
    private var screen = Screen.MENU
    private var tab = 0
    private var page = 0
    private lateinit var appsPanel: Panel
    private lateinit var pcPanel: Panel

    // ---- PC (Quest VR PC) ----
    private var pcStatus = "Ainda não conectado. Ligue o servidor no PC e toque em Conectar."
    @Volatile private var pcConnected = false
    private var pcIp = ""
    private var editingPcIp = false
    /** "flat" = tela plana (Death Stranding); "immersive" = 360 (Minecraft). */
    private var pcMode = "immersive"
    private var pcStats = ""
    @Volatile private var pendingPcBitmap: Bitmap? = null
    private var pcBitmap: Bitmap? = null
    private var pcTexWidth = 0
    private var pcTexHeight = 0
    private val pcQuat = FloatArray(4)
    private val pcClient: PcClient = PcClient(activity,
        onFrame = { bitmap ->
            // Só o quadro mais novo interessa; o atrasado volta para reuso.
            synchronized(this) {
                pendingPcBitmap?.let { releasePc(it) }
                pendingPcBitmap = bitmap
            }
        },
        onStatus = { message, connected ->
            view.queueEvent {
                pcStatus = message
                if (connected && !pcConnected) pcHintUntil = SystemClock.uptimeMillis() + 6000
                pcConnected = connected
                if (screen == Screen.PC) rebuild() else refresh()
            }
        },
        onMode = { mode ->
            view.queueEvent {
                if (pcMode != mode) {
                    pcMode = mode
                    store.edit().putString("pcMode", mode).apply()
                    rebuild()
                }
            }
        },
        onStats = { stats ->
            view.queueEvent {
                if (pcStats != stats) {
                    pcStats = stats
                    if (::pcBar.isInitialized) pcBar.dirty = true
                }
            }
        })
    /** Controle do celular enviado ao PC enquanto a tela do jogo está aberta. */
    val pcGamepad = PcGamepad(
        send = { json, active -> pcClient.sendGamepad(json, active) },
        onExit = { view.queueEvent { action("menu") } })
    @Volatile var pcCapturesGamepad = false
        private set
    /** 360°: a tela acompanha a cabeça, como num óculos de verdade. */
    private var pcLock = false
    private var pcMuted = false
    private var pcHintUntil = 0L
    private var npot = false
    private val headView = FloatArray(16)
    private val headMvp = FloatArray(16)
    private var apps = emptyList<AppEntry>()
    private val store = activity.getSharedPreferences("apps", Context.MODE_PRIVATE)
    private var favorites = store.getStringSet("fav", emptySet())!!.toSet()
    private var filter = 0
    private var appPage = 0
    private var editing = false
    private var pendingExit = ""
    private var notice = ""
    private var maxTexture = 2048
    private var clock = ""
    private var fpsText = ""
    private var frameCount = 0
    private var secondAt = 0L
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val metrics = DisplayMetrics()
    private var cinema = false
    private var webActive = false
    private var suppressGaze = true

    private var theater = false
    private var typing = false
    private var editingAddress = false
    private var symbols = false
    private var shift = false
    private var url = ""
    private var draft = ""

    private val audio = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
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

    private var rebuildTargets = false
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
        web.onTextField = {
            view.queueEvent {
                if (screen == Screen.BROWSER && !typing) { typing = true; editingAddress = false; refresh() }
            }
        }
        Ui.layoutKeys(keyboard, symbols, shift)
        pcMode = store.getString("pcMode", "immersive") ?: "immersive"
        pcClient.sendMode(pcMode)
        pcIp = store.getString("pcIp", "") ?: ""
        pcLock = store.getBoolean("pcLock360", false)
        pcMuted = store.getBoolean("pcMuted", false)
        pcClient.muted = pcMuted
        rebuild()
    }

    private fun releasePc(bitmap: Bitmap) = pcClient.release(bitmap)

    /** App em segundo plano: sem som do PC. */
    fun pauseAudio(paused: Boolean) { pcClient.muted = paused || pcMuted }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        skyProgram = Program(Shaders.SKY_VS, Shaders.SKY_FS)
        panelProgram = Program(Shaders.PANEL_VS, Shaders.panelFs(false))
        webProgram = Program(Shaders.PANEL_VS, Shaders.panelFs(true))
        cursorProgram = Program(Shaders.CURSOR_VS, Shaders.CURSOR_FS)
        lensProgram = Program(Shaders.LENS_VS, Shaders.LENS_FS)

        for (p in panels) { p.texture = 0; p.uploaded = 0; p.dirty = true }
        fbo.fill(0)
        pcTexWidth = 0
        pcTexHeight = 0
        npot = GLES20.glGetString(GLES20.GL_EXTENSIONS)?.contains("GL_OES_texture_npot") == true
        val limit = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, limit, 0)
        maxTexture = limit[0]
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
        @Suppress("DEPRECATION")
        activity.windowManager.defaultDisplay.getRealMetrics(metrics)
        buildTargets()
    }

    private fun buildTargets() {
        eyeSize = min(height * cfg.int("res") / 100, min(2560, maxTexture))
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
        updateProjection()
    }

    private fun updateProjection() {
        eyeTan = tan(Math.toRadians(cfg["fov"] / 2.0)).toFloat()
        val near = 0.1f
        Matrix.frustumM(projection, 0, -near * eyeTan, near * eyeTan, -near * eyeTan, near * eyeTan, near, 60f)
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
        if (rebuildTargets) { rebuildTargets = false; buildTargets() }
        tracker.predictionSeconds = cfg["predict"] / 1000f
        everySecond()
        updateHead()
        updatePc()
        updateGaze()
        for (p in panels) if (!p.isWeb && p.visible && p.dirty) upload(p)

        for (eye in 0..1) drawEye(eye)
        drawLenses()
    }

    /** Relógio e FPS: atualiza só o menu, uma vez por segundo. */
    private fun everySecond() {
        frameCount++
        val now = SystemClock.uptimeMillis()
        if (now - secondAt < 1000) return
        val fps = if (cfg.on("fps")) "${frameCount * 1000 / (now - secondAt)} FPS" else ""
        val time = timeFormat.format(Date())
        secondAt = now
        frameCount = 0
        if (time != clock || fps != fpsText) {
            clock = time
            fpsText = fps
            menu.dirty = true
        }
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

    /** Vídeo do PC: troca o quadro pendente e envia a pose da cabeça. */
    private fun updatePc() {
        val next = synchronized(this) {
            val b = pendingPcBitmap
            pendingPcBitmap = null
            b
        }
        if (next != null) {
            pcBitmap?.let { releasePc(it) }
            pcBitmap = next
            pcScreenPanel.dirty = true
        }
        if (pcConnected && screen == Screen.PC) {
            // Os botões só aparecem olhando para baixo (e nos primeiros segundos),
            // para o olhar não apertar nada no meio do jogo.
            val limit = if (pcBar.visible) -0.36f else -0.45f
            val show = !typing && (forward[1] < limit || SystemClock.uptimeMillis() < pcHintUntil)
            if (show != pcBar.visible) { pcBar.visible = show; pcBar.dirty = true }
        }
        // Tela plana: a cabeca nao gira a camera do jogo.
        if (!pcConnected || screen != Screen.PC || pcMode != "immersive") return
        tracker.quaternion(pcQuat)
        val yawDeg = Math.toDegrees(atan2(forward[0].toDouble(), -forward[2].toDouble())).toFloat()
        val pitchDeg = Math.toDegrees(asin(forward[1].coerceIn(-1f, 1f).toDouble())).toFloat()
        val rollDeg = Math.toDegrees(atan2(viewM[4].toDouble(), viewM[5].toDouble())).toFloat()
        pcClient.sendHeadPose(pcQuat[0], pcQuat[1], pcQuat[2], pcQuat[3], yawDeg, pitchDeg, rollDeg)
    }

    private fun headLocked() = pcMode == "immersive" && pcLock

    private fun connectPc(host: String?) {
        pcConnected = false
        pcStatus = if (host.isNullOrBlank()) "Procurando o PC na rede…" else "Conectando em $host…"
        rebuild()
        pcClient.connect(host)
    }

    private fun setPcMode(mode: String) {
        pcMode = mode
        store.edit().putString("pcMode", mode).apply()
        pcClient.sendMode(mode)
        pcStatus = if (mode == "flat")
            "Modo Tela plana: monitor gigante no VR (jogos sem 360, ex. Death Stranding)."
        else
            "Modo 360°: a cabeça gira a câmera do jogo (ex. Minecraft)."
        rebuild()
    }

    private fun disconnectPc() {
        pcClient.disconnect()
        pcConnected = false
        pcStatus = "Desconectado do PC."
    }

    /** Ao fechar o app: encerra a conexão com o PC. */
    fun shutdownPc() = pcClient.disconnect(notify = false)

    private fun accent() = ACCENTS[cfg.int("accent")]

    private fun upload(p: Panel) {
        if (p.texture == 0) p.texture = newTexture(GLES20.GL_TEXTURE_2D)
        if (p === pcScreenPanel) {
            // O vídeo do PC vai direto para a textura, sem passar pelo paint.
            val bitmap = pcBitmap ?: return
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, p.texture)
            // Sem suporte a NPOT, mipmap num vídeo 1600x900 deixaria a tela preta.
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER,
                if (npot) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER,
                GLES20.GL_LINEAR)
            if (pcTexWidth == bitmap.width && pcTexHeight == bitmap.height)
                GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
            else GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            // Mipmaps: menos serrilhado/chiado nas bordas do painel curvo.
            if (npot) GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
            pcTexWidth = bitmap.width
            pcTexHeight = bitmap.height
            p.dirty = false
            return
        }
        val active = mutableSetOf("tab:$tab")
        if (cfg.on("gaze")) active.add("gaze")
        if (p === appsPanel) {
            active.add("filter:$filter")
            if (editing) favorites.forEach { active.add("app:$it") }
        }
        if (typing) active.add("keyboard")
        if (shift) active.add("shift")
        if (editingAddress) active.add("address")
        p.paint(if (editingAddress) "$draft|" else url, active, accent())
        val bitmap = p.bitmap!!
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, p.texture)
        // Mesmo tamanho: reaproveita a memória da textura.
        if (p.uploaded == bitmap.width) GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        else GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        p.uploaded = bitmap.width
    }

    /** Recria os painéis que dependem das configurações e reaplica tamanhos. */
    private fun rebuild() {
        if (::menu.isInitialized) {
            val old = intArrayOf(menu.texture, settingsPanel.texture, appsPanel.texture, pcPanel.texture, pcBar.texture)
            GLES20.glDeleteTextures(old.size, old, 0)
        }
        val date = SimpleDateFormat("EEEE, d 'de' MMMM", Locale("pt", "BR")).format(Date())
        menu = Ui.menu({ clock }, { fpsText }, date, accent())
        settingsPanel = Ui.settings(cfg, tab, page)
        val listed = if (apps.isEmpty()) apps else Apps.cinema(apps) + apps
        appsPanel = Ui.apps(listed, favorites, filter, appPage, editing, notice)
        pcPanel = Ui.pc(pcStatus, pcConnected, if (editingPcIp) draft else pcIp, accent(), pcMode)
        pcBar = Ui.pcBar(pcMode, pcLock, pcMuted) { pcStats }
        panels = fixed + pcBar + menu + settingsPanel + appsPanel + pcPanel
        Panel.sharpness = 1f + cfg.int("sharp") * 0.5f
        val size = cfg["size"] / 100f
        theaterScreen.flat = cfg.int("shape") == 0
        // Tela plana: monitor confortavel na frente. 360: bem mais largo e
        // envolvente, para a cabeca girar a camera dentro do jogo.
        pcScreenPanel.flat = pcMode == "flat"
        // Fixa na cabeça precisa caber no campo de visão da lente.
        pcScreenPanel.widthDeg = if (pcMode == "flat") 72f else if (pcLock) 88f else 112f
        for (p in panels) p.layout(
            when {
                p === pcScreenPanel -> if (pcMode == "flat") cfg["cinemaSize"] / 90f
                    else if (pcLock) 1f else 1.15f
                p === theaterScreen -> cfg["cinemaSize"] / 90f
                else -> size
            },
            cfg["distance"], if (p === pcScreenPanel && headLocked()) 0f else cfg["height"] * 0.12f)
        hit = null
        refresh()
    }

    private fun show(next: Screen) {
        screen = next
        pendingExit = ""
        notice = ""
        typing = false
        editingAddress = false
        editingPcIp = false
        theater = false
        cinema = false
        suppressGaze = true
        rebuild()
    }

    /** Ao voltar do jogo: não deixa o olhar reabrir o que está na frente. */
    fun onReturn() {
        suppressGaze = true
        targetKey = null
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
            h.button != null -> "${screen}:${h.button.id}"
            h.panel.isWeb -> "web"
            else -> null
        }
        // Na página, o temporizador reinicia se o olhar se mover (> ~1,5°).
        val moved = key == "web" &&
            anchor[0] * forward[0] + anchor[1] * forward[1] + anchor[2] * forward[2] < 0.99966f
        if (key != targetKey || moved) {
            targetKey = key
            gazeStart = now
            fired = suppressGaze && key != null
            if (key != null) suppressGaze = false
            forward.copyInto(anchor)
        }
        val enabled = cfg.on("gaze") || h?.button?.id == "gaze"
        if (enabled && key != null && !fired && now - gazeStart >= dwell()) {
            fired = true
            click()
            // Botões − e + repetem enquanto o olhar continuar neles.
            if (h?.button?.repeat == true) { fired = false; gazeStart = SystemClock.uptimeMillis() }
        }
    }

    private fun dwell(): Long {
        val seconds = cfg[if (targetKey == "web") "dwellWeb" else "dwell"]
        // No meio do jogo, exige olhar um pouco mais.
        return (seconds * if (screen == Screen.PC && pcConnected) 1500 else 1000).toLong()
    }

    fun click() {
        val h = hit ?: return
        val b = h.button
        if (cfg.on("sound") && (b != null || h.panel.isWeb)) audio.playSoundEffect(AudioManager.FX_KEY_CLICK, 1f)
        if (b != null) action(b.id) else if (h.panel.isWeb) web.click(h.u, h.v)
    }

    fun back() {
        when {
            typing -> action("close")
            theater -> action("theater")
            screen == Screen.BROWSER && cinema -> show(Screen.APPS)
            screen == Screen.PC -> { disconnectPc(); show(Screen.MENU) }
            screen == Screen.SETTINGS || screen == Screen.APPS -> show(Screen.MENU)
            screen == Screen.BROWSER -> web.back()
        }
    }

    fun recenter() {
        yaw = Math.toDegrees(atan2(-head[2].toDouble(), head[10].toDouble())).toFloat()
        if (pcConnected) pcClient.sendRecenter()
    }

    fun action(id: String) {
        when {
            id.startsWith("key:") -> {
                val s = id.substring(4)
                if (editingAddress || editingPcIp) draft += s else web.type(s)
                if (shift) { shift = false; Ui.layoutKeys(keyboard, symbols, shift) }
                if (editingPcIp) { rebuild(); return }
            }
            id.startsWith("tab:") -> { tab = id.substring(4).toInt(); page = 0; rebuild(); return }
            id == "page" -> { page++; rebuild(); return }
            id == "apps" -> { show(Screen.APPS); loadApps(); return }
            id == "pc" -> { show(Screen.PC); return }
            id == "pcConnect" -> { connectPc(null); return }
            id == "steamvr" -> {
                disconnectPc()
                activity.runOnUiThread {
                    activity.startActivity(Intent(activity, SteamVrActivity::class.java))
                }
                return
            }
            id == "pcModeFlat" -> { setPcMode("flat"); return }
            id == "pcMode360" -> { setPcMode("immersive"); return }
            id == "pcLock" -> {
                pcLock = !pcLock
                store.edit().putBoolean("pcLock360", pcLock).apply()
                rebuild(); return
            }
            id == "pcSound" -> {
                pcMuted = !pcMuted
                pcClient.muted = pcMuted
                store.edit().putBoolean("pcMuted", pcMuted).apply()
                rebuild(); return
            }
            id == "pcDisconnect" -> { disconnectPc(); rebuild(); return }
            id == "pcIp" -> {
                typing = true; editingPcIp = true; editingAddress = false
                draft = pcIp; symbols = true; Ui.layoutKeys(keyboard, symbols, shift)
                rebuild(); return
            }
            id.startsWith("filter:") -> { filter = id.substring(7).toInt(); editing = false; appPage = 0; rebuild(); return }
            id == "edit" -> { editing = !editing; appPage = 0; suppressGaze = true; rebuild(); return }
            id == "prev" -> { appPage--; rebuild(); return }
            id == "next" -> { appPage++; rebuild(); return }
            id.startsWith("app:") -> { openApp(id.substring(4)); return }
            id.startsWith("inc:") -> { adjust(id.substring(4), 1); return }
            id.startsWith("dec:") -> { adjust(id.substring(4), -1); return }
            id == "menu" -> {
                if (screen == Screen.PC) disconnectPc()
                show(Screen.MENU); return
            }
            id == "browser" -> { show(Screen.BROWSER); return }
            id == "settings" -> { show(Screen.SETTINGS); return }
            id == "game" || id == "mundo" -> activity.runOnUiThread {
                activity.startActivity(Intent(activity, GameActivity::class.java)
                    .putExtra(GameActivity.EXTRA_GAME, id))
            }
            id == "exit" -> activity.runOnUiThread { activity.finish() }
            id == "reset" -> { cfg.reset(); applyAll(); return }
            id == "clear" -> web.clearData()
            id == "back" -> web.back()
            id == "forward" -> web.forward()
            id == "reload" -> web.reload()
            id == "home" -> web.goHome()
            id == "up" -> web.scroll(-300)
            id == "down" -> web.scroll(300)
            id == "address" -> { typing = true; editingAddress = true; editingPcIp = false; draft = "" }
            id == "keyboard" -> { typing = !typing; editingAddress = false; editingPcIp = false }
            id == "close" -> { typing = false; editingAddress = false; editingPcIp = false }
            id == "shift" -> { shift = !shift; Ui.layoutKeys(keyboard, symbols, shift) }
            id == "symbols" -> { symbols = !symbols; Ui.layoutKeys(keyboard, symbols, shift) }
            id == "backspace" -> {
                if (editingAddress || editingPcIp) draft = draft.dropLast(1) else web.backspace()
                if (editingPcIp) { rebuild(); return }
            }
            id == "enter" -> {
                when {
                    editingPcIp -> {
                        pcIp = draft.trim()
                        store.edit().putString("pcIp", pcIp).apply()
                        typing = false
                        editingPcIp = false
                        if (pcIp.isNotEmpty()) connectPc(pcIp) else rebuild()
                        return
                    }
                    editingAddress -> web.load(draft)
                    else -> web.enter()
                }
                typing = false
                editingAddress = false
            }
            id == "theater" && screen == Screen.BROWSER -> {
                if (cinema) { show(Screen.APPS); return }
                theater = !theater; typing = false; editingAddress = false
            }
            id == "recenter" -> recenter()
            id == "gaze" -> cfg.change("gaze", 1)
        }
        refresh()
    }

    private fun loadApps() {
        thread {
            val list = Apps.load(activity)
            view.queueEvent { apps = list; rebuild() }
        }
    }

    private fun openApp(id: String) {
        if (editing && !id.startsWith("web:")) {
            favorites = if (id in favorites) favorites - id else favorites + id
            store.edit().putStringSet("fav", favorites).apply()
            appsPanel.dirty = true
            return
        }
        suppressGaze = true
        val site = Apps.webFor(id)
        if (site == null) {
            // Sem versão web: só sai do VR se a pessoa escolher o mesmo app de novo.
            if (pendingExit != id) {
                pendingExit = id
                val name = apps.firstOrNull { it.id == id }?.name ?: "Este app"
                notice = "$name só abre fora do VR. Escolha de novo para sair."
                rebuild()
                return
            }
            pendingExit = ""
            notice = ""
            rebuild()
            activity.runOnUiThread { Apps.launch(activity, id) }
            return
        }
        // Abre na tela de cinema, dentro do VR.
        screen = Screen.BROWSER
        theater = true
        cinema = true
        web.load(site)
        rebuild()
    }

    private fun adjust(key: String, direction: Int) {
        cfg.change(key, direction)
        if (key == "res") rebuildTargets = true
        if (key == "screen" || key == "refresh" || key == "sustain") applyScreen()
        if (key == "fov") updateProjection()
        if (key in listOf("search", "zoom", "desktop", "js")) web.applySettings()
        rebuild()
    }

    private fun applyScreen() = activity.runOnUiThread { (activity as MainActivity).applyScreen() }

    private fun applyAll() {
        rebuildTargets = true
        applyScreen()
        updateProjection()
        web.applySettings()
        rebuild()
    }

    private fun refresh() {
        val browsing = screen == Screen.BROWSER
        menu.visible = screen == Screen.MENU
        settingsPanel.visible = screen == Screen.SETTINGS
        appsPanel.visible = screen == Screen.APPS
        pcPanel.visible = screen == Screen.PC && !pcConnected
        pcScreenPanel.visible = screen == Screen.PC && pcConnected
        if (screen != Screen.PC || !pcConnected || typing) pcBar.visible = false
        val capture = screen == Screen.PC && pcConnected && !typing
        if (pcCapturesGamepad && !capture) {
            activity.runOnUiThread { pcGamepad.reset() }
        }
        pcCapturesGamepad = capture
        toolbar.visible = browsing && !theater
        browser.visible = browsing && !theater
        theaterScreen.visible = browsing && theater
        theaterBar.visible = browsing && theater && !typing
        dock.visible = browsing && !theater && !typing
        keyboard.visible = (browsing || screen == Screen.PC) && typing
        for (p in panels) p.dirty = true
        if (browsing != webActive) {
            webActive = browsing
            web.setActive(browsing)
        }
    }

    // ---------- Desenho ----------

    private fun drawEye(eye: Int) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo[eye])
        GLES20.glViewport(0, 0, eyeSize, eyeSize)
        GLES20.glDisable(GLES20.GL_BLEND)
        val shiftX = if (cfg.on("mono")) 0f else cfg["ipd"] / 2000f * (if (eye == 0) 1 else -1)

        // Céu: usa apenas a rotação (inversa = transposta).
        for (c in 0..2) for (r in 0..2) invRot[c * 3 + r] = viewM[r * 4 + c]
        skyProgram.use()
        GLES20.glUniformMatrix3fv(skyProgram.uniform("uInvRot"), 1, false, invRot, 0)
        GLES20.glUniform1f(skyProgram.uniform("uTan"), eyeTan)
        setScene(skyProgram)
        skyProgram.attribute("aPos", quad, 2, 2, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        viewM.copyInto(eyeView)
        eyeView[12] += shiftX
        Matrix.multiplyMM(mvp, 0, projection, 0, eyeView, 0)
        val locked = headLocked() && pcScreenPanel.visible
        if (locked) {
            Matrix.setIdentityM(headView, 0)
            headView[12] = shiftX
            Matrix.multiplyMM(headMvp, 0, projection, 0, headView, 0)
            drawPanel(pcScreenPanel, headMvp)
        }
        for (p in panels) if (p.visible && !(locked && p === pcScreenPanel)) drawPanel(p, mvp)

        // Sem cursor por cima do jogo quando não há botões à vista.
        if (screen == Screen.PC && pcScreenPanel.visible && !pcBar.visible) return

        // Cursor preso à cabeça, na profundidade do que está sendo olhado.
        val d = (hit?.distance ?: 3f) * 0.96f
        Matrix.translateM(mvp, 0, projection, 0, shiftX, 0f, -d)
        Matrix.scaleM(mvp, 0, d * 0.018f * cfg["cursor"] / 100f, d * 0.018f * cfg["cursor"] / 100f, 1f)
        val counting = targetKey != null && !fired && cfg.on("gaze")
        val progress = if (counting)
            ((SystemClock.uptimeMillis() - gazeStart) / dwell().toFloat()).coerceIn(0f, 1f) else 0f
        cursorProgram.use()
        GLES20.glUniformMatrix4fv(cursorProgram.uniform("uMvp"), 1, false, mvp, 0)
        GLES20.glUniform1f(cursorProgram.uniform("uProgress"), progress)
        cursorProgram.attribute("aPos", quad, 2, 2, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun setScene(program: Program) {
        val t = THEMES[if (theater && cfg.on("cinemaDark")) 4 else cfg.int("scene")]
        GLES20.glUniform3f(program.uniform("uTop"), t[0], t[1], t[2])
        GLES20.glUniform3f(program.uniform("uBase"), t[3], t[4], t[5])
        GLES20.glUniform3f(program.uniform("uGlow"), t[6], t[7], t[8])
        fun flag(key: String) = if (cfg.on(key)) 1f else 0f
        GLES20.glUniform4f(program.uniform("uScene"), flag("stars"), flag("mountains"), flag("grid"), cfg["bright"] / 100f)
    }

    private fun drawPanel(p: Panel, matrix: FloatArray) {
        val program = if (p.isWeb) webProgram else panelProgram
        program.use()
        setScene(program)
        GLES20.glUniform1f(program.uniform("uGlass"), cfg["glass"] / 100f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        if (p.isWeb) {
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, webTexture)
            GLES20.glUniformMatrix4fv(program.uniform("uTexMatrix"), 1, false, texMatrix, 0)
        } else {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, p.texture)
        }
        GLES20.glUniform1i(program.uniform("uTex"), 0)
        GLES20.glUniformMatrix4fv(program.uniform("uMvp"), 1, false, matrix, 0)
        GLES20.glUniform2f(program.uniform("uSize"), p.pw.toFloat(), p.ph.toFloat())
        val b = hit?.takeIf { it.panel === p }?.button
        if (!p.isWeb) {
            if (b == null) GLES20.glUniform4f(program.uniform("uHover"), 0f, 0f, 0f, 0f)
            else GLES20.glUniform4f(program.uniform("uHover"), b.rect.left / p.pw, b.rect.top / p.ph,
                b.rect.right / p.pw, b.rect.bottom / p.ph)
        }
        GLES20.glUniform1f(program.uniform("uRadius"), when {
            p === pcScreenPanel -> 12f // cantos quase retos: não corta o HUD do jogo
            p.isWeb -> 36f
            else -> min(p.ph * 0.45f, 56f)
        })
        program.attribute("aPos", p.mesh, 3, 5, 0)
        program.attribute("aUv", p.mesh, 2, 5, 3)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, p.vertexCount)
    }

    @Suppress("DEPRECATION")
    private fun drawLenses() {
        val dm = metrics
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
        GLES20.glUniform1f(lensProgram.uniform("uTan"), eyeTan)
        GLES20.glUniform2f(lensProgram.uniform("uK"), 0.34f * cfg["dist"], 0.55f * cfg["dist"])
        val image = cfg["imageSize"] / 100f
        if (cfg.on("mono")) {
            // Sem óculos: um olho só, tela inteira e sem distorção.
            GLES20.glViewport(0, 0, width, height)
            GLES20.glUniform2f(lensProgram.uniform("uViewMm"), halfW * 2, h)
            GLES20.glUniform2f(lensProgram.uniform("uCenterMm"), halfW, h / 2)
            GLES20.glUniform1f(lensProgram.uniform("uScreenToLens"), halfW / eyeTan)
            GLES20.glUniform2f(lensProgram.uniform("uK"), 0f, 0f)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTexture[0])
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            return
        }
        GLES20.glUniform1f(lensProgram.uniform("uScreenToLens"), screenToLensMm * image)
        for (eye in 0..1) {
            val cx = if (eye == 0) halfW - cfg["lens"] / 2 else cfg["lens"] / 2
            GLES20.glViewport(eye * width / 2, 0, width / 2, height)
            GLES20.glUniform2f(lensProgram.uniform("uCenterMm"), cx, h / 2 + cfg["offsetY"])
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTexture[eye])
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }
        if (cfg.on("divider")) {
            GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
            GLES20.glScissor(width / 2 - 2, 0, 4, height)
            GLES20.glClearColor(0.5f, 0.5f, 0.5f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
        }
    }

    private companion object {
        val ACCENTS = intArrayOf(
            0xDC0064E0.toInt(), 0xDC7C4DDB.toInt(), 0xDC1F9D63.toInt(), 0xDCE0701C.toInt(), 0xDCD63D82.toInt())
        /** topo, base, brilho do horizonte */
        val THEMES = arrayOf(
            floatArrayOf(0.015f, 0.025f, 0.075f, 0.20f, 0.17f, 0.33f, 0.45f, 0.22f, 0.28f),
            floatArrayOf(0.004f, 0.004f, 0.015f, 0.02f, 0.02f, 0.06f, 0.10f, 0.10f, 0.30f),
            floatArrayOf(0.01f, 0.04f, 0.07f, 0.03f, 0.16f, 0.17f, 0.10f, 0.55f, 0.35f),
            floatArrayOf(0.10f, 0.18f, 0.38f, 0.55f, 0.42f, 0.45f, 0.65f, 0.35f, 0.12f),
            floatArrayOf(0.008f, 0.008f, 0.010f, 0.03f, 0.028f, 0.03f, 0.05f, 0.04f, 0.04f)
        )
    }
}
