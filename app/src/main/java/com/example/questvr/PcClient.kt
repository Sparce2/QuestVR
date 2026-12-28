package com.example.questvr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.wifi.WifiManager
import org.json.JSONObject
import java.io.DataInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Cliente do Quest VR PC (protocolo v1, ver Sparce2/Quest-vr-pc/docs/PROTOCOLO.md).
 *
 * Rede e decodificação rodam em threads próprias: nada aqui bloqueia a
 * thread de renderização. A pose da cabeça mais recente substitui a
 * anterior se a rede atrasar, e quadros de vídeo atrasados são
 * descartados por quem recebe (só o mais novo interessa).
 */
class PcClient(
    context: Context,
    private val onFrame: (Bitmap) -> Unit,
    private val onStatus: (String, Boolean) -> Unit,
    private val onMode: (String) -> Unit = {},
    private val onStats: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext

    companion object {
        const val PROTOCOL_VERSION = 1
        const val DEFAULT_TCP_PORT = 7777
        const val DISCOVERY_PORT = 7778
        const val DISCOVERY_REQUEST = "QUESTVRPC_DISCOVER_V1"

        private const val TYPE_HELLO: Byte = 1
        private const val TYPE_WELCOME: Byte = 2
        private const val TYPE_VIDEO: Byte = 3
        private const val TYPE_HEAD_POSE: Byte = 4
        private const val TYPE_PING: Byte = 5
        private const val TYPE_PONG: Byte = 6
        private const val TYPE_CONTROL: Byte = 7
        private const val TYPE_BYE: Byte = 8
    }

    private data class ServerInfo(val name: String, val host: String, val tcpPort: Int)

    @Volatile private var running = false
    @Volatile private var generation = 0
    @Volatile var connected = false
        private set
    private var socket: Socket? = null
    private var seq = 0L

    /** Mensagens de controle/hello/pong, em ordem. */
    private val outbox = ArrayBlockingQueue<ByteArray>(64)
    /** Só a pose mais nova importa; as antigas são substituídas. */
    private val pendingPose = AtomicReference<ByteArray?>(null)
    /** Só o quadro comprimido mais novo importa; o atrasado é descartado. */
    private val pendingJpeg = AtomicReference<ByteArray?>(null)
    @Volatile var mode: String = "immersive"
        private set
    @Volatile private var pingMs = -1L
    @Volatile private var decodedFrames = 0L
    @Volatile private var droppedFrames = 0L

    /** Procura o PC na rede local (broadcast UDP). Bloqueia: fora da UI/GL. */
    private fun discover(timeoutMs: Int = 2500): ServerInfo? {
        val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val lock = wifi?.createMulticastLock("questvr-pc")?.apply {
            setReferenceCounted(false)
            acquire()
        }
        try {
            DatagramSocket().use { udp ->
                udp.broadcast = true
                udp.soTimeout = timeoutMs
                val data = DISCOVERY_REQUEST.toByteArray(Charsets.UTF_8)
                udp.send(
                    DatagramPacket(
                        data, data.size,
                        InetAddress.getByName("255.255.255.255"), DISCOVERY_PORT
                    )
                )
                val buffer = ByteArray(2048)
                val reply = DatagramPacket(buffer, buffer.size)
                return try {
                    udp.receive(reply)
                    val json = JSONObject(String(reply.data, 0, reply.length, Charsets.UTF_8))
                    ServerInfo(
                        name = json.optString("name", "PC"),
                        host = reply.address.hostAddress ?: json.optString("host"),
                        tcpPort = json.optInt("tcpPort", DEFAULT_TCP_PORT)
                    )
                } catch (e: Exception) {
                    null
                }
            }
        } finally {
            try { lock?.release() } catch (_: Exception) { }
        }
    }

    /** Conecta (descoberta automática se host for null) em thread própria. */
    fun connect(host: String? = null, port: Int = DEFAULT_TCP_PORT) {
        disconnect(notify = false)
        val gen = ++generation
        running = true
        outbox.clear()
        pendingPose.set(null)
        Thread({
            try {
                val server = if (host.isNullOrBlank()) discover() else ServerInfo("PC", host.trim(), port)
                if (!running || gen != generation) return@Thread
                if (server == null) {
                    onStatus("PC não encontrado. Abra o QuestVrPc.exe no PC, clique em Ligar servidor e confira se estão na mesma rede.", false)
                    running = false
                    return@Thread
                }
                onStatus("Conectando em ${server.name} (${server.host}:${server.tcpPort})…", false)
                val s = Socket()
                s.tcpNoDelay = true
                // Buffers pequenos: nada de quadro velho esperando na fila.
                s.receiveBufferSize = 64 * 1024
                s.sendBufferSize = 32 * 1024
                s.connect(InetSocketAddress(server.host, server.tcpPort), 5000)
                if (!running || gen != generation) { s.close(); return@Thread }
                socket = s
                val input = DataInputStream(s.getInputStream().buffered(32 * 1024))
                startWriter(s, gen)
                startDecoder(gen)
                startPing(gen)

                val hello = JSONObject()
                    .put("device", "QuestVR")
                    .put("protocol", PROTOCOL_VERSION)
                    .put("screenWidth", 2400)
                    .put("screenHeight", 1080)
                    .put("mode", mode)
                enqueue(TYPE_HELLO, hello.toString().toByteArray(Charsets.UTF_8))

                while (running && gen == generation) {
                    val type = input.readByte()
                    val length = readIntLe(input)
                    if (length < 0 || length > 8 * 1024 * 1024) break
                    val payload = ByteArray(length)
                    input.readFully(payload)
                    when (type) {
                        TYPE_WELCOME -> {
                            connected = true
                            val json = runCatching { JSONObject(String(payload, Charsets.UTF_8)) }.getOrNull()
                            val name = json?.optString("server", server.name) ?: server.name
                            json?.optString("mode")?.takeIf { it == "flat" || it == "immersive" }
                                ?.let { mode = it; onMode(it) }
                            onStatus("Conectado ao PC ($name). Bom jogo!", true)
                        }
                        TYPE_VIDEO -> {
                            // Não decodifica aqui: a leitura da rede nunca espera.
                            if (pendingJpeg.getAndSet(payload) != null) droppedFrames++
                        }
                        TYPE_PING -> enqueue(TYPE_PONG, payload)
                        TYPE_PONG -> if (payload.size == 8) {
                            pingMs = System.currentTimeMillis() -
                                ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).long
                        }
                        TYPE_CONTROL -> {
                            val json = runCatching { JSONObject(String(payload, Charsets.UTF_8)) }.getOrNull()
                            if (json?.optString("action") == "mode") {
                                json.optString("value").takeIf { it == "flat" || it == "immersive" }
                                    ?.let { mode = it; onMode(it) }
                            }
                        }
                        TYPE_BYE -> break
                    }
                }
                if (running && gen == generation) {
                    onStatus("O PC encerrou a conexão. Toque em Conectar para tentar de novo.", false)
                }
            } catch (e: Exception) {
                if (running && gen == generation) {
                    onStatus("Conexão encerrada: ${e.message ?: "erro de rede"}. Toque em Conectar para tentar de novo.", false)
                }
            } finally {
                if (gen == generation) {
                    connected = false
                    running = false
                    try { socket?.close() } catch (_: Exception) { }
                    socket = null
                }
            }
        }, "questvr-pc-client").apply { isDaemon = true }.start()
    }

    /** Thread que escreve no socket; a thread GL só enfileira. */
    private fun startWriter(s: Socket, gen: Int) {
        Thread({
            try {
                val out = s.getOutputStream().buffered(16 * 1024)
                while (running && gen == generation && !s.isClosed) {
                    val msg = outbox.poll(5, TimeUnit.MILLISECONDS)
                    if (msg != null) { out.write(msg); out.flush() }
                    val pose = pendingPose.getAndSet(null)
                    if (pose != null) { out.write(pose); out.flush() }
                }
            } catch (_: Exception) {
                // A thread de leitura percebe a queda e avisa o usuário.
                try { s.close() } catch (_: Exception) { }
            }
        }, "questvr-pc-writer").apply { isDaemon = true }.start()
    }

    /** Decodifica só o quadro mais novo, fora da thread de rede e da GL. */
    private fun startDecoder(gen: Int) {
        Thread({
            var lastReport = System.currentTimeMillis()
            var lastCount = 0L
            while (running && gen == generation) {
                val payload = pendingJpeg.getAndSet(null)
                if (payload == null) {
                    try { Thread.sleep(2) } catch (_: InterruptedException) { break }
                    continue
                }
                decodeFrame(payload)?.let { decodedFrames++; onFrame(it) }
                val now = System.currentTimeMillis()
                if (now - lastReport >= 1000) {
                    val fps = (decodedFrames - lastCount) * 1000 / (now - lastReport)
                    lastReport = now
                    lastCount = decodedFrames
                    onStats("Vídeo $fps FPS" +
                        (if (pingMs >= 0) " · ping $pingMs ms" else "") +
                        " · descartados $droppedFrames")
                }
            }
        }, "questvr-pc-decoder").apply { isDaemon = true }.start()
    }

    private fun startPing(gen: Int) {
        Thread({
            while (running && gen == generation) {
                try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
                if (!connected) continue
                val payload = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    .putLong(System.currentTimeMillis()).array()
                enqueue(TYPE_PING, payload)
            }
        }, "questvr-pc-ping").apply { isDaemon = true }.start()
    }

    /** Troca Tela plana / 360 e avisa o PC, sem desconectar. */
    fun sendMode(newMode: String) {
        if (newMode != "flat" && newMode != "immersive") return
        mode = newMode
        if (connected) enqueue(
            TYPE_CONTROL,
            JSONObject().put("action", "mode").put("value", newMode)
                .toString().toByteArray(Charsets.UTF_8)
        )
    }

    /** Chame a cada quadro; não bloqueia. Quaternion + yaw/pitch/roll em graus. */
    fun sendHeadPose(
        qx: Float, qy: Float, qz: Float, qw: Float,
        yawDeg: Float, pitchDeg: Float, rollDeg: Float
    ) {
        if (!connected) return
        val json = JSONObject()
            .put("seq", ++seq)
            .put("timestampMs", System.currentTimeMillis())
            .put("qx", qx.toDouble()).put("qy", qy.toDouble())
            .put("qz", qz.toDouble()).put("qw", qw.toDouble())
            .put("yawDeg", yawDeg.toDouble())
            .put("pitchDeg", pitchDeg.toDouble())
            .put("rollDeg", rollDeg.toDouble())
        pendingPose.set(frame(TYPE_HEAD_POSE, json.toString().toByteArray(Charsets.UTF_8)))
    }

    fun sendRecenter() {
        if (!connected) return
        enqueue(TYPE_CONTROL, JSONObject().put("action", "recenter").toString().toByteArray(Charsets.UTF_8))
    }

    fun disconnect(notify: Boolean = true) {
        val wasActive = running || connected
        running = false
        connected = false
        generation++
        if (wasActive) {
            try { socket?.getOutputStream()?.write(frame(TYPE_BYE, ByteArray(0))) } catch (_: Exception) { }
        }
        try { socket?.close() } catch (_: Exception) { }
        socket = null
        outbox.clear()
        pendingPose.set(null)
        if (notify && wasActive) onStatus("Desconectado do PC.", false)
    }

    private fun enqueue(type: Byte, payload: ByteArray) {
        outbox.offer(frame(type, payload))
    }

    private fun frame(type: Byte, payload: ByteArray): ByteArray {
        val buffer = ByteBuffer.allocate(5 + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(type).putInt(payload.size).put(payload)
        return buffer.array()
    }

    private fun decodeFrame(payload: ByteArray): Bitmap? {
        if (payload.size <= 12) return null
        // Cabeçalho: [8B timestamp][2B largura][2B altura][JPEG]
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = 1
            inDither = false
        }
        return BitmapFactory.decodeByteArray(payload, 12, payload.size - 12, options)
    }

    private fun readIntLe(input: DataInputStream): Int {
        val b = ByteArray(4)
        input.readFully(b)
        return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
    }
}
