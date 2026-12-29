package com.example.questvr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.wifi.WifiManager
import org.json.JSONObject
import java.io.DataInputStream
import java.io.EOFException
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * Cliente do Quest VR PC (protocolo v1, ver Sparce2/Quest-vr-pc/docs/PROTOCOLO.md).
 *
 * Rede, decodificação e som rodam em threads próprias: nada aqui bloqueia a
 * renderização. Pose e quadros atrasados são substituídos pelos mais novos,
 * e a conexão volta sozinha se a rede piscar.
 */
class PcClient(
    context: Context,
    private val onFrame: (Bitmap) -> Unit,
    private val onStatus: (String, Boolean) -> Unit,
    private val onMode: (String) -> Unit = {},
    private val onStats: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val store = appContext.getSharedPreferences("pc", Context.MODE_PRIVATE)

    /** Identifica este celular para o PC não perguntar de novo. */
    private val deviceId: String = store.getString("deviceId", null)
        ?: UUID.randomUUID().toString().also { store.edit().putString("deviceId", it).apply() }

    private companion object {
        const val PROTOCOL_VERSION = 1
        const val DEFAULT_TCP_PORT = 7777
        const val DISCOVERY_PORT = 7778
        const val DISCOVERY_REQUEST = "QUESTVRPC_DISCOVER_V1"
        const val MAX_RETRIES = 8

        const val TYPE_HELLO: Byte = 1
        const val TYPE_WELCOME: Byte = 2
        const val TYPE_VIDEO: Byte = 3
        const val TYPE_HEAD_POSE: Byte = 4
        const val TYPE_PING: Byte = 5
        const val TYPE_PONG: Byte = 6
        const val TYPE_CONTROL: Byte = 7
        const val TYPE_BYE: Byte = 8
        const val TYPE_GAMEPAD: Byte = 9
        const val TYPE_AUDIO: Byte = 10
    }

    private data class Server(val name: String, val host: String, val port: Int)

    /** Uma conexão: tudo que morre junto quando o socket fecha. */
    private class Session(val socket: Socket, val out: OutputStream) {
        @Volatile var alive = true
        /** Mensagens em ordem (hello, controle, ping, botões). */
        val outbox = LinkedBlockingQueue<ByteArray>(128)
        /** Só a pose mais nova importa. */
        val pose = AtomicReference<ByteArray?>(null)
        /** Só o quadro comprimido mais novo importa. */
        val jpeg = AtomicReference<ByteArray?>(null)
        val frameReady = Semaphore(0)

        fun write(data: ByteArray) = synchronized(out) { out.write(data); out.flush() }
        fun close() {
            alive = false
            try { socket.close() } catch (_: Exception) { }
        }
    }

    @Volatile private var generation = 0
    @Volatile private var session: Session? = null
    @Volatile var connected = false
        private set
    @Volatile var mode: String = "immersive"
        private set
    /** Silencia o som do PC sem desconectar. */
    @Volatile var muted = false
    /** Último estado do controle enquanto algo está apertado; reenviado a cada 16 ms. */
    @Volatile private var heldPad: ByteArray? = null
    @Volatile private var pingMs = -1L
    private var seq = 0L
    private val pool = ConcurrentLinkedQueue<Bitmap>()

    /** Conecta em thread própria; sem host, procura o PC na rede. */
    fun connect(host: String? = null) {
        disconnect(notify = false)
        val gen = ++generation
        thread(name = "questvr-pc-client", isDaemon = true) { run(gen, host?.trim()) }
    }

    private fun run(gen: Int, host: String?) {
        var everConnected = false
        var retries = 0
        while (gen == generation) {
            var welcomed = false
            var refused = false
            var error = "erro de rede"
            try {
                val server = if (!host.isNullOrEmpty()) Server("PC", host, DEFAULT_TCP_PORT)
                    else discover() ?: store.getString("lastHost", null)?.let { Server("PC", it, DEFAULT_TCP_PORT) }
                if (gen != generation) return
                if (server == null) {
                    onStatus("PC não encontrado. Abra o QuestVrPc.exe, clique em Ligar servidor e confira a rede.", false)
                    return
                }
                runSession(gen, server, onWelcome = { welcomed = true }, onRefused = { refused = true })
                error = "o PC fechou a conexão"
            } catch (e: SocketTimeoutException) {
                error = "o PC não respondeu"
            } catch (e: EOFException) {
                error = "o PC fechou a conexão"
            } catch (e: Exception) {
                error = e.message ?: "erro de rede"
            }
            connected = false
            if (gen != generation) return
            if (refused) {
                onStatus("O PC recusou a conexão. Toque em Conectar e clique em Sim no PC.", false)
                return
            }
            if (welcomed) { everConnected = true; retries = 0 }
            if (!everConnected || ++retries > MAX_RETRIES) {
                onStatus("Sem conexão: $error. Toque em Conectar para tentar de novo.", false)
                return
            }
            onStatus("Conexão caiu ($error). Reconectando… $retries/$MAX_RETRIES", false)
            try { Thread.sleep(minOf(retries, 5) * 1000L) } catch (_: InterruptedException) { return }
        }
    }

    private fun runSession(gen: Int, server: Server, onWelcome: () -> Unit, onRefused: () -> Unit) {
        onStatus("Conectando em ${server.name} (${server.host})…", false)
        val socket = Socket()
        var current: Session? = null
        var track: AudioTrack? = null
        var trackRate = 0
        try {
            socket.tcpNoDelay = true
            // Buffer pequeno: nada de quadro velho esperando na fila.
            socket.receiveBufferSize = 128 * 1024
            socket.sendBufferSize = 32 * 1024
            socket.connect(InetSocketAddress(server.host, server.port), 4000)
            // Até as boas-vindas pode haver a pergunta "Permitir?" no PC.
            socket.soTimeout = 90_000
            val s = Session(socket, socket.getOutputStream())
            current = s
            session = s
            if (gen != generation) return

            val metrics = appContext.resources.displayMetrics
            val hello = JSONObject()
                .put("device", android.os.Build.MODEL ?: "QuestVR")
                .put("deviceId", deviceId)
                .put("protocol", PROTOCOL_VERSION)
                .put("screenWidth", metrics.widthPixels)
                .put("screenHeight", metrics.heightPixels)
                .put("mode", mode)
                .put("audio", true)
            s.write(frame(TYPE_HELLO, hello.toString().toByteArray()))

            val input = DataInputStream(socket.getInputStream().buffered(64 * 1024))
            var welcomed = false
            while (s.alive && gen == generation) {
                val type = input.readByte()
                val length = Integer.reverseBytes(input.readInt())
                if (length < 0 || length > 8 * 1024 * 1024) return
                val payload = ByteArray(length)
                input.readFully(payload)
                when (type) {
                    TYPE_WELCOME -> {
                        welcomed = true
                        onWelcome()
                        socket.soTimeout = 6000 // o PC manda Ping a cada 1 s
                        store.edit().putString("lastHost", server.host).apply()
                        val json = JSONObject(String(payload))
                        json.optString("mode").takeIf { it == "flat" || it == "immersive" }
                            ?.let { mode = it; onMode(it) }
                        startWriter(s)
                        startDecoder(s, gen)
                        connected = true
                        onStatus("Conectado ao PC (${json.optString("server", server.name)}).", true)
                    }
                    TYPE_VIDEO -> { s.jpeg.set(payload); s.frameReady.release() }
                    TYPE_AUDIO -> if (length > 4 && !muted) {
                        val rate = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).int
                        if (rate in 8000..192000) {
                            if (rate != trackRate) {
                                track?.release()
                                track = createTrack(rate)
                                trackRate = rate
                            }
                            // Sem esperar: se o buffer encher, o excesso é descartado.
                            track?.write(payload, 4, length - 4, AudioTrack.WRITE_NON_BLOCKING)
                        }
                    }
                    TYPE_PING -> s.outbox.offer(frame(TYPE_PONG, payload))
                    TYPE_PONG -> if (length == 8) pingMs = System.currentTimeMillis() -
                        ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).long
                    TYPE_CONTROL -> {
                        val json = runCatching { JSONObject(String(payload)) }.getOrNull()
                        when (json?.optString("action")) {
                            "mode" -> json.optString("value").takeIf { it == "flat" || it == "immersive" }
                                ?.let { mode = it; onMode(it) }
                            "approval" -> onStatus("Olhe para o PC e clique em Sim para permitir.", false)
                        }
                    }
                    TYPE_BYE -> { if (!welcomed) onRefused(); return }
                }
            }
        } finally {
            current?.close()
            try { socket.close() } catch (_: Exception) { }
            try { track?.release() } catch (_: Exception) { }
            if (session === current) session = null
        }
    }

    private fun createTrack(rate: Int): AudioTrack? = runCatching {
        val format = AudioFormat.Builder()
            .setSampleRate(rate)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        val minimum = AudioTrack.getMinBufferSize(
            rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build())
            .setAudioFormat(format)
            // ~120 ms: aguenta a oscilação da rede sem acumular atraso.
            .setBufferSizeInBytes(maxOf(minimum, rate * 4 * 120 / 1000))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .also { it.play() }
    }.getOrNull()

    /** Única thread que escreve depois do Hello; também manda o Ping. */
    private fun startWriter(s: Session) = thread(name = "questvr-pc-writer", isDaemon = true) {
        var pingAt = 0L
        var padAt = 0L
        try {
            while (s.alive) {
                s.outbox.poll(4, TimeUnit.MILLISECONDS)?.let { s.write(it) }
                s.pose.getAndSet(null)?.let { s.write(it) }
                val now = System.currentTimeMillis()
                val pad = heldPad
                if (pad != null && now - padAt >= 16) { padAt = now; s.write(pad) }
                if (now - pingAt >= 1000) {
                    pingAt = now
                    s.write(frame(TYPE_PING,
                        ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(now).array()))
                }
            }
        } catch (_: Exception) {
            s.close() // a leitura percebe e reconecta
        }
    }

    /** Decodifica só o quadro mais novo, fora da rede e da thread GL. */
    private fun startDecoder(s: Session, gen: Int) = thread(name = "questvr-pc-decoder", isDaemon = true) {
        var lastReport = System.currentTimeMillis()
        var frames = 0
        while (s.alive && gen == generation) {
            if (!s.frameReady.tryAcquire(100, TimeUnit.MILLISECONDS)) continue
            s.frameReady.drainPermits()
            val payload = s.jpeg.getAndSet(null) ?: continue
            val bitmap = decode(payload) ?: continue
            if (!s.alive || gen != generation) break
            onFrame(bitmap)
            frames++
            val now = System.currentTimeMillis()
            if (now - lastReport >= 1000) {
                onStats("Vídeo ${frames * 1000 / (now - lastReport)} FPS" +
                    if (pingMs >= 0) " · ping $pingMs ms" else "")
                lastReport = now
                frames = 0
            }
        }
    }

    /** [8B timestamp][2B largura][2B altura][JPEG], reaproveitando bitmaps. */
    private fun decode(payload: ByteArray): Bitmap? {
        if (payload.size <= 12) return null
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inMutable = true
            inBitmap = pool.poll()
        }
        return try {
            BitmapFactory.decodeByteArray(payload, 12, payload.size - 12, options)
        } catch (_: IllegalArgumentException) {
            // O tamanho do vídeo mudou: o bitmap antigo não serve.
            options.inBitmap?.recycle()
            options.inBitmap = null
            BitmapFactory.decodeByteArray(payload, 12, payload.size - 12, options)
        }
    }

    /** Devolve um bitmap que não está mais na tela. */
    fun release(bitmap: Bitmap) {
        if (pool.size < 3) pool.add(bitmap) else bitmap.recycle()
    }

    /** Procura o PC por broadcast UDP em todas as redes (Wi-Fi e cabo USB). */
    private fun discover(): Server? {
        val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("questvr-pc")?.apply { setReferenceCounted(false); acquire() }
        try {
            DatagramSocket().use { udp ->
                udp.broadcast = true
                udp.soTimeout = 900
                val targets = mutableSetOf(InetAddress.getByName("255.255.255.255"))
                runCatching {
                    for (nic in NetworkInterface.getNetworkInterfaces()) {
                        if (nic.isUp && !nic.isLoopback) nic.interfaceAddresses.mapNotNullTo(targets) { it.broadcast }
                    }
                }
                val data = DISCOVERY_REQUEST.toByteArray()
                repeat(3) {
                    for (address in targets) runCatching {
                        udp.send(DatagramPacket(data, data.size, address, DISCOVERY_PORT))
                    }
                    try {
                        val reply = DatagramPacket(ByteArray(2048), 2048)
                        udp.receive(reply)
                        val json = JSONObject(String(reply.data, 0, reply.length))
                        val host = reply.address.hostAddress
                        if (host != null) return Server(
                            json.optString("name", "PC"), host, json.optInt("tcpPort", DEFAULT_TCP_PORT))
                    } catch (_: Exception) { }
                }
                return null
            }
        } finally {
            try { lock?.release() } catch (_: Exception) { }
        }
    }

    /** Troca Tela plana / 360 e avisa o PC, sem desconectar. */
    fun sendMode(newMode: String) {
        if (newMode != "flat" && newMode != "immersive") return
        mode = newMode
        sendControl(JSONObject().put("action", "mode").put("value", newMode))
    }

    fun sendRecenter() = sendControl(JSONObject().put("action", "recenter"))

    private fun sendControl(json: JSONObject) {
        if (connected) session?.outbox?.offer(frame(TYPE_CONTROL, json.toString().toByteArray()))
    }

    /** Chame a cada quadro; não bloqueia. Quaternion + yaw/pitch/roll em graus. */
    fun sendHeadPose(
        qx: Float, qy: Float, qz: Float, qw: Float,
        yawDeg: Float, pitchDeg: Float, rollDeg: Float
    ) {
        val s = session?.takeIf { connected } ?: return
        val json = JSONObject()
            .put("seq", ++seq)
            .put("timestampMs", System.currentTimeMillis())
            .put("qx", qx.toDouble()).put("qy", qy.toDouble())
            .put("qz", qz.toDouble()).put("qw", qw.toDouble())
            .put("yawDeg", yawDeg.toDouble())
            .put("pitchDeg", pitchDeg.toDouble())
            .put("rollDeg", rollDeg.toDouble())
        s.pose.set(frame(TYPE_HEAD_POSE, json.toString().toByteArray()))
    }

    /** Estado do controle; [active] indica que há algo apertado ou movido. */
    fun sendGamepad(json: JSONObject, active: Boolean) {
        val message = frame(TYPE_GAMEPAD, json.toString().toByteArray())
        heldPad = if (active) message else null
        if (connected) session?.outbox?.offer(message)
    }

    fun disconnect(notify: Boolean = true) {
        val s = session
        val wasConnected = connected
        generation++
        connected = false
        heldPad = null
        session = null
        if (s != null) {
            s.alive = false
            // Pode ser chamado da thread da interface: rede sempre fora dela.
            thread(isDaemon = true) {
                if (wasConnected) runCatching { s.write(frame(TYPE_BYE, ByteArray(0))) }
                s.close()
            }
        }
        if (notify) onStatus("Desconectado do PC.", false)
    }

    private fun frame(type: Byte, payload: ByteArray): ByteArray =
        ByteBuffer.allocate(5 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(type).putInt(payload.size).put(payload).array()
}
