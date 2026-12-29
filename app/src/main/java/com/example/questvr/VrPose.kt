package com.example.questvr

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Cabeça como quaternion (x, y, z, w) no espaço do ALVR: Y para cima, -Z à frente. */
class VrPose(private val tracker: HeadTracker) {
    private val view = FloatArray(16)
    @Volatile private var yawOffset = 0f
    @Volatile private var recenterRequested = false
    private var samples = 0

    fun recenter() { recenterRequested = true }

    @Synchronized
    fun read(out: FloatArray) {
        tracker.viewMatrix(view)
        // view = mundo -> cabeça; a transposta é a orientação da cabeça.
        fun r(row: Int, col: Int) = view[row * 4 + col]
        val yaw = atan2(r(0, 2), r(2, 2))
        // Centraliza depois que o sensor estabiliza.
        if (recenterRequested || samples == 60) {
            yawOffset = yaw
            recenterRequested = false
        }
        if (samples <= 60) samples++

        val trace = r(0, 0) + r(1, 1) + r(2, 2)
        val x: Float
        val y: Float
        val z: Float
        val w: Float
        if (trace > 0f) {
            val s = sqrt(trace + 1f) * 2f
            w = s / 4f
            x = (r(2, 1) - r(1, 2)) / s
            y = (r(0, 2) - r(2, 0)) / s
            z = (r(1, 0) - r(0, 1)) / s
        } else if (r(0, 0) > r(1, 1) && r(0, 0) > r(2, 2)) {
            val s = sqrt(1f + r(0, 0) - r(1, 1) - r(2, 2)) * 2f
            w = (r(2, 1) - r(1, 2)) / s
            x = s / 4f
            y = (r(0, 1) + r(1, 0)) / s
            z = (r(0, 2) + r(2, 0)) / s
        } else if (r(1, 1) > r(2, 2)) {
            val s = sqrt(1f + r(1, 1) - r(0, 0) - r(2, 2)) * 2f
            w = (r(0, 2) - r(2, 0)) / s
            x = (r(0, 1) + r(1, 0)) / s
            y = s / 4f
            z = (r(1, 2) + r(2, 1)) / s
        } else {
            val s = sqrt(1f + r(2, 2) - r(0, 0) - r(1, 1)) * 2f
            w = (r(1, 0) - r(0, 1)) / s
            x = (r(0, 2) + r(2, 0)) / s
            y = (r(1, 2) + r(2, 1)) / s
            z = s / 4f
        }
        // Gira em torno de Y para descontar o centro escolhido.
        val c = cos(-yawOffset / 2)
        val s = sin(-yawOffset / 2)
        out[0] = c * x + s * z
        out[1] = c * y + s * w
        out[2] = c * z - s * x
        out[3] = c * w - s * y
    }

    companion object {
        /** Gira o vetor v pelo quaternion q. */
        fun rotate(q: FloatArray, vx: Float, vy: Float, vz: Float, out: FloatArray, offset: Int) {
            val (x, y, z, w) = q
            val tx = 2 * (y * vz - z * vy)
            val ty = 2 * (z * vx - x * vz)
            val tz = 2 * (x * vy - y * vx)
            out[offset] = vx + w * tx + y * tz - z * ty
            out[offset + 1] = vy + w * ty + z * tx - x * tz
            out[offset + 2] = vz + w * tz + x * ty - y * tx
        }

        private operator fun FloatArray.component4() = this[3]
    }
}
