package com.example.questvr

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.Matrix
import android.os.SystemClock
import android.view.Surface
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Head tracking por vetor de rotação + predição curta pelo giroscópio. */
class HeadTracker(private val activity: Activity) : SensorEventListener {
    private val manager = activity.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor: Sensor? =
        manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gyro: Sensor? = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    @Volatile var predictionSeconds = 0.025f
    private val quat = FloatArray(4)
    private val omega = FloatArray(3)
    private var hasData = false
    private var sampleTime = 0L

    private val base = FloatArray(9)
    private val predicted = FloatArray(9)
    private val remapped = FloatArray(9)
    private val vector = FloatArray(4)
    private val matrix = FloatArray(16)
    private val delta = FloatArray(9)

    fun start() {
        // 5000 us = 200 Hz, o máximo sem permissão extra.
        rotationSensor?.let { manager.registerListener(this, it, 5000) }
        gyro?.let { manager.registerListener(this, it, 5000) }
    }

    fun stop() = manager.unregisterListener(this)

    /** Quaternion atual da cabeça como (x, y, z, w), para enviar ao PC. */
    @Synchronized
    fun quaternion(out: FloatArray) {
        out[0] = quat[1]; out[1] = quat[2]; out[2] = quat[3]
        out[3] = if (hasData) quat[0] else 1f
    }

    @Synchronized
    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_GYROSCOPE) {
            e.values.copyInto(omega, 0, 0, 3)
        } else {
            SensorManager.getQuaternionFromVector(quat, e.values)
            sampleTime = SystemClock.elapsedRealtimeNanos()
            hasData = true
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** Matriz mundo (Y para cima) -> cabeça, em formato OpenGL (4x4, coluna). */
    @Suppress("DEPRECATION")
    @Synchronized
    fun viewMatrix(out: FloatArray) {
        Matrix.setIdentityM(out, 0)
        if (!hasData) return
        // quat = (w, x, y, z) -> vetor (x, y, z, w)
        vector[0] = quat[1]; vector[1] = quat[2]; vector[2] = quat[3]; vector[3] = quat[0]
        SensorManager.getRotationMatrixFromVector(base, vector)

        // Predição: ~25 ms à frente, mais a idade da última amostra.
        val age = (SystemClock.elapsedRealtimeNanos() - sampleTime) / 1e9f
        predict(if (predictionSeconds > 0f) age.coerceIn(0f, 0.02f) + predictionSeconds else 0f)

        val rotation = activity.windowManager.defaultDisplay.rotation
        val (ax, ay) = if (rotation == Surface.ROTATION_270)
            SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
        else SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
        SensorManager.remapCoordinateSystem(predicted, ax, ay, remapped)

        // A matriz device->mundo (por linhas) lida por colunas já é a inversa.
        val m = matrix
        m.fill(0f)
        for (r in 0..2) for (c in 0..2) m[r * 4 + c] = remapped[r * 3 + c]
        m[15] = 1f
        // Converte o mundo do OpenGL (Y para cima) para o do sensor (Z para cima).
        Matrix.rotateM(out, 0, m, 0, 90f, 1f, 0f, 0f)
    }

    /** predicted = base * rotação(omega * dt), nos eixos do aparelho. */
    private fun predict(dt: Float) {
        val speed = sqrt(omega[0] * omega[0] + omega[1] * omega[1] + omega[2] * omega[2])
        if (speed < 0.05f) { base.copyInto(predicted); return }
        val x = omega[0] / speed
        val y = omega[1] / speed
        val z = omega[2] / speed
        val c = cos(speed * dt)
        val s = sin(speed * dt)
        val t = 1 - c
        val d = delta
        d[0] = t * x * x + c; d[1] = t * x * y - s * z; d[2] = t * x * z + s * y
        d[3] = t * x * y + s * z; d[4] = t * y * y + c; d[5] = t * y * z - s * x
        d[6] = t * x * z - s * y; d[7] = t * y * z + s * x; d[8] = t * z * z + c
        for (r in 0..2) for (k in 0..2) {
            predicted[r * 3 + k] =
                base[r * 3] * d[k] + base[r * 3 + 1] * d[3 + k] + base[r * 3 + 2] * d[6 + k]
        }
    }
}
