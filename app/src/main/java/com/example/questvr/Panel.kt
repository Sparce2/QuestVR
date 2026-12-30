package com.example.questvr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class Button(
    val id: String, val rect: RectF, val label: String = "", val icon: String = "",
    val sub: String = "", val color: Int = 0, val repeat: Boolean = false,
    val image: Bitmap? = null
)

class Hit(val panel: Panel, val u: Float, val v: Float, val distance: Float, val button: Button?)

/** Painel curvo: um pedaço de cilindro centrado no usuário. */
class Panel(
    val pw: Int, val ph: Int,
    var widthDeg: Float, private val baseY: Float,
    private val baseRadius: Float = 3f, val isWeb: Boolean = false
) {
    var visible = true
    var dirty = true
    var texture = 0
    /** Largura da imagem já alocada na textura. */
    var uploaded = 0
    var flat = false
    private var flatWidth = 1f
    val buttons = mutableListOf<Button>()
    /** Títulos e textos desenhados atrás dos botões. */
    var decor: ((Canvas, Paint) -> Unit)? = null
    private var halfAngle = 0f
    private var height = 0f
    private var centerY = 0f
    private var radius = baseRadius
    var bitmap: Bitmap? = null
        private set
    private var canvas: Canvas? = null

    val vertexCount = (SEGMENTS + 1) * 2
    /** x, y, z, u, v */
    val mesh: FloatBuffer = ByteBuffer.allocateDirect(vertexCount * 5 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()

    init { layout(1f, 3f, 0f) }

    /** Recalcula a malha. size muda o tamanho aparente; distance, a profundidade. */
    fun layout(size: Float, distance: Float, lift: Float) {
        radius = baseRadius * distance / 3f
        halfAngle = Math.toRadians(widthDeg * size / 2.0).toFloat()
        height = radius * halfAngle * 2 * ph / pw
        centerY = (baseY * size + lift) * distance / 3f
        flatWidth = 2 * radius * kotlin.math.tan(halfAngle)
        if (flat) height = flatWidth * ph / pw
        mesh.position(0)
        for (i in 0..SEGMENTS) {
            val u = i / SEGMENTS.toFloat()
            val a = -halfAngle + u * halfAngle * 2
            val x = if (flat) (u - 0.5f) * flatWidth else radius * sin(a)
            val z = if (flat) -radius else -radius * cos(a)
            mesh.put(x); mesh.put(centerY + height / 2); mesh.put(z); mesh.put(u); mesh.put(0f)
            mesh.put(x); mesh.put(centerY - height / 2); mesh.put(z); mesh.put(u); mesh.put(1f)
        }
        mesh.position(0)
    }

    /** Raio partindo da origem (cabeça) na direção (dx, dy, dz). */
    fun hit(dx: Float, dy: Float, dz: Float): Hit? {
        if (!visible) return null
        val flat = sqrt(dx * dx + dz * dz)
        if (flat < 1e-4f) return null
        if (this.flat && dz >= 0f) return null
        val t = if (this.flat) radius / -dz else radius / flat
        val u = if (this.flat) dx * t / flatWidth + 0.5f
            else (atan2(dx, -dz) + halfAngle) / (halfAngle * 2)
        val v = (centerY + height / 2 - dy * t) / height
        if (u < 0f || u > 1f || v < 0f || v > 1f) return null
        val button = buttons.firstOrNull { it.rect.contains(u * pw, v * ph) }
        return Hit(this, u, v, t, button)
    }

    fun paint(address: String, active: Set<String>, accent: Int) {
        if (isWeb) return
        val w = (pw * sharpness).toInt()
        if (bitmap?.width != w) {
            bitmap = Bitmap.createBitmap(w, (ph * sharpness).toInt(), Bitmap.Config.ARGB_8888)
            canvas = Canvas(bitmap!!)
        }
        val c = canvas ?: return
        c.setMatrix(null)
        c.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR)
        c.scale(sharpness, sharpness)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        decor?.invoke(c, p)
        for (b in buttons) {
            p.reset(); p.isAntiAlias = true
            if (b.sub.isNotEmpty()) { drawCard(c, p, b, false); continue }
            if (b.image != null) { drawApp(c, p, b, false, b.id in active, accent); continue }
            val isAddress = b.id == "address"
            p.color = when {
                b.id in active -> accent
                isAddress -> Color.argb(120, 0, 0, 0)
                else -> Color.argb(38, 255, 255, 255)
            }
            val r = b.rect.height() / if (b.icon.isEmpty() && !isAddress) 4f else 2f
            c.drawRoundRect(b.rect, r, r, p)
            p.color = Color.WHITE
            if (b.icon.isNotEmpty()) {
                drawIcon(c, p, b.icon, b.rect.centerX(), b.rect.centerY(), b.rect.height() * 0.22f)
                continue
            }
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            p.textSize = minOf(b.rect.height() * 0.4f, 40f)
            var text = if (isAddress) address else b.label
            val baseline = b.rect.centerY() - (p.ascent() + p.descent()) / 2
            if (isAddress) {
                p.textAlign = Paint.Align.LEFT
                val max = b.rect.width() - 50f
                while (text.length > 1 && p.measureText(text) > max) text = text.drop(1)
                c.drawText(text, b.rect.left + 25f, baseline, p)
            } else {
                p.textAlign = Paint.Align.CENTER
                c.drawText(text, b.rect.centerX(), baseline, p)
            }
        }
        dirty = false
    }

    private fun drawApp(c: Canvas, p: Paint, b: Button, hovered: Boolean, marked: Boolean, accent: Int) {
        p.color = if (hovered) Color.argb(110, 255, 255, 255) else if (marked) accent else Color.argb(35, 255, 255, 255)
        c.drawRoundRect(b.rect, 30f, 30f, p)
        val x = b.rect.centerX()
        p.isFilterBitmap = true
        p.color = Color.WHITE
        c.drawBitmap(b.image!!, null, RectF(x - 58f, b.rect.top + 16f, x + 58f, b.rect.top + 132f), p)
        p.textAlign = Paint.Align.CENTER
        p.textSize = 24f
        var text = b.label
        while (text.length > 1 && p.measureText(text) > b.rect.width() - 16f) text = text.dropLast(1)
        c.drawText(text, x, b.rect.bottom - 18f, p)
    }

    /** Cartão grande do menu: degradê, ícone, título e descrição. */
    private fun drawCard(c: Canvas, p: Paint, b: Button, hovered: Boolean) {
        val r = RectF(b.rect)
        if (!hovered) r.inset(8f, 8f)
        val dark = Color.rgb(Color.red(b.color) / 3, Color.green(b.color) / 3, Color.blue(b.color) / 3)
        p.shader = LinearGradient(r.left, r.top, r.right, r.bottom, b.color, dark, Shader.TileMode.CLAMP)
        c.drawRoundRect(r, 44f, 44f, p)
        p.shader = null
        if (hovered) {
            p.style = Paint.Style.STROKE; p.strokeWidth = 6f; p.color = Color.WHITE
            c.drawRoundRect(r, 44f, 44f, p)
        }
        p.style = Paint.Style.FILL; p.color = Color.argb(45, 255, 255, 255)
        c.drawCircle(r.centerX(), r.top + 130f, 82f, p)
        p.color = Color.WHITE
        drawIcon(c, p, b.icon, r.centerX(), r.top + 130f, 40f)
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        p.textSize = 42f
        p.textSize = 38f
        c.drawText(b.label, r.centerX(), r.top + 285f, p)
        p.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        p.textSize = 23f
        p.color = Color.argb(200, 255, 255, 255)
        b.sub.split("\n").forEachIndexed { i, line -> c.drawText(line, r.centerX(), r.top + 335f + i * 34f, p) }
    }

    private fun drawIcon(c: Canvas, p: Paint, icon: String, x: Float, y: Float, s: Float) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = s * 0.22f
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        fun line(vararg v: Float) {
            val path = Path()
            path.moveTo(x + v[0] * s, y + v[1] * s)
            for (i in 2 until v.size step 2) path.lineTo(x + v[i] * s, y + v[i + 1] * s)
            c.drawPath(path, p)
        }
        when (icon) {
            "back" -> { line(.4f, -1f, -.5f, 0f, .4f, 1f) }
            "forward" -> { line(-.4f, -1f, .5f, 0f, -.4f, 1f) }
            "up" -> { line(-1f, .4f, 0f, -.5f, 1f, .4f) }
            "down" -> { line(-1f, -.4f, 0f, .5f, 1f, -.4f) }
            "reload" -> {
                c.drawArc(x - s, y - s, x + s, y + s, -30f, 300f, false, p)
                line(.35f, -1.15f, .9f, -.55f, .2f, -.35f)
            }
            "home" -> { line(-1f, 0f, 0f, -1f, 1f, 0f); line(-.7f, -.2f, -.7f, 1f, .7f, 1f, .7f, -.2f) }
            "theater" -> { c.drawRoundRect(x - 1.3f * s, y - .8f * s, x + 1.3f * s, y + .8f * s, s * .3f, s * .3f, p) }
            "keyboard" -> {
                c.drawRoundRect(x - 1.3f * s, y - .8f * s, x + 1.3f * s, y + .8f * s, s * .3f, s * .3f, p)
                line(-.6f, .35f, .6f, .35f)
                for (i in -1..1) c.drawPoint(x + i * s * .6f, y - s * .25f, p)
            }
            "recenter" -> {
                c.drawCircle(x, y, s * .7f, p)
                line(0f, -1.3f, 0f, -.7f); line(0f, .7f, 0f, 1.3f)
                line(-1.3f, 0f, -.7f, 0f); line(.7f, 0f, 1.3f, 0f)
            }
            "menu" -> for (i in 0..1) for (j in 0..1) {
                val left = x - s + i * 1.15f * s
                val top = y - s + j * 1.15f * s
                c.drawRoundRect(left, top, left + .85f * s, top + .85f * s, s * .2f, s * .2f, p)
            }
            "settings" -> {
                c.drawCircle(x, y, s * .45f, p)
                c.drawCircle(x, y, s * .95f, p)
                for (i in 0 until 8) {
                    val a = i * Math.PI.toFloat() / 4
                    line(.95f * cos(a), .95f * sin(a), 1.3f * cos(a), 1.3f * sin(a))
                }
            }
            "game" -> {
                c.drawRoundRect(x - 1.4f * s, y - .75f * s, x + 1.4f * s, y + .75f * s, s * .7f, s * .7f, p)
                line(-.9f, 0f, -.35f, 0f); line(-.625f, -.27f, -.625f, .27f)
                c.drawCircle(x + .55f * s, y - .15f * s, s * .1f, p)
                c.drawCircle(x + .9f * s, y + .2f * s, s * .1f, p)
            }
            "cube" -> {
                line(0f, -1.2f, 1.05f, -.6f, 0f, 0f, -1.05f, -.6f, 0f, -1.2f)
                line(-1.05f, -.6f, -1.05f, .65f, 0f, 1.25f, 1.05f, .65f, 1.05f, -.6f)
                line(0f, 0f, 0f, 1.25f)
            }
            "pc" -> {
                c.drawRoundRect(x - 1.3f * s, y - .9f * s, x + 1.3f * s, y + .55f * s, s * .18f, s * .18f, p)
                line(0f, .55f, 0f, 1.05f)
                line(-.8f, 1.15f, .8f, 1.15f)
                line(-.55f, -.15f, .1f, -.15f)
            }
            "globe" -> {
                c.drawCircle(x, y, s * 1.1f, p)
                c.drawOval(x - .5f * s, y - 1.1f * s, x + .5f * s, y + 1.1f * s, p)
                line(-1.1f, 0f, 1.1f, 0f)
            }
            "gaze" -> {
                c.drawOval(x - 1.3f * s, y - .8f * s, x + 1.3f * s, y + .8f * s, p)
                c.drawCircle(x, y, s * .3f, p)
            }
        }
        p.style = Paint.Style.FILL
    }

    companion object {
        private const val SEGMENTS = 48
        /** Pixels de textura por unidade de layout. */
        @Volatile var sharpness = 1.5f
    }
}
