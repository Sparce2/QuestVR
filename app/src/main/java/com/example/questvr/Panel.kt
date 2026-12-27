package com.example.questvr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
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

class Button(val id: String, val rect: RectF, val label: String = "", val icon: String = "")

class Hit(val panel: Panel, val u: Float, val v: Float, val distance: Float, val button: Button?)

/** Painel curvo: um pedaço de cilindro centrado no usuário. */
class Panel(
    val pw: Int, val ph: Int,
    private val widthDeg: Float, private val centerY: Float,
    private val radius: Float = 3f, val isWeb: Boolean = false
) {
    var visible = true
    var dirty = true
    var texture = 0
    val buttons = mutableListOf<Button>()
    private val halfAngle = Math.toRadians(widthDeg / 2.0).toFloat()
    private val height = radius * halfAngle * 2 * ph / pw
    val bitmap: Bitmap? = if (isWeb) null else Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
    private val canvas = bitmap?.let { Canvas(it) }

    val vertexCount = (SEGMENTS + 1) * 2
    /** x, y, z, u, v */
    val mesh: FloatBuffer = ByteBuffer.allocateDirect(vertexCount * 5 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            for (i in 0..SEGMENTS) {
                val u = i / SEGMENTS.toFloat()
                val a = -halfAngle + u * halfAngle * 2
                val x = radius * sin(a)
                val z = -radius * cos(a)
                put(x); put(centerY + height / 2); put(z); put(u); put(0f)
                put(x); put(centerY - height / 2); put(z); put(u); put(1f)
            }
            position(0)
        }

    /** Raio partindo da origem (cabeça) na direção (dx, dy, dz). */
    fun hit(dx: Float, dy: Float, dz: Float): Hit? {
        if (!visible) return null
        val flat = sqrt(dx * dx + dz * dz)
        if (flat < 1e-4f) return null
        val t = radius / flat
        val u = (atan2(dx, -dz) + halfAngle) / (halfAngle * 2)
        val v = (centerY + height / 2 - dy * t) / height
        if (u < 0f || u > 1f || v < 0f || v > 1f) return null
        val button = buttons.firstOrNull { it.rect.contains(u * pw, v * ph) }
        return Hit(this, u, v, t, button)
    }

    fun paint(hover: String?, address: String, active: Set<String>) {
        val c = canvas ?: return
        c.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (b in buttons) {
            val isAddress = b.id == "address"
            p.style = Paint.Style.FILL
            p.color = when {
                b.id == hover -> Color.argb(110, 255, 255, 255)
                b.id in active -> Color.argb(190, 0, 100, 224)
                isAddress -> Color.argb(120, 0, 0, 0)
                else -> Color.argb(38, 255, 255, 255)
            }
            val r = b.rect.height() / if (b.icon.isEmpty() && !isAddress) 5f else 2f
            c.drawRoundRect(b.rect, r, r, p)
            p.color = Color.WHITE
            if (b.icon.isNotEmpty()) {
                drawIcon(c, p, b.icon, b.rect.centerX(), b.rect.centerY(), b.rect.height() * 0.22f)
                continue
            }
            p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            p.textSize = b.rect.height() * 0.4f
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
            "gaze" -> {
                c.drawOval(x - 1.3f * s, y - .8f * s, x + 1.3f * s, y + .8f * s, p)
                c.drawCircle(x, y, s * .3f, p)
            }
        }
        p.style = Paint.Style.FILL
    }

    companion object { private const val SEGMENTS = 48 }
}
