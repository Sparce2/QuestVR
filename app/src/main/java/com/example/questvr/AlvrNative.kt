package com.example.questvr

import android.app.Activity
import android.view.Surface

/** Funções de app/src/main/cpp/alvr_jni.cpp (cliente ALVR). */
object AlvrNative {
    init {
        System.loadLibrary("alvr_client_core")
        System.loadLibrary("questvr_alvr")
    }

    external fun initialize(activity: Activity, width: Int, height: Int, refresh: Float)
    external fun destroy()
    external fun resume()
    external fun pause()

    // Thread de desenho (o contexto OpenGL é o do ALVR)
    external fun createGraphics(width: Int, height: Int)
    external fun attachWindow(surface: Surface): Boolean
    external fun detachWindow()
    external fun bindContext()
    external fun swap()
    external fun destroyGraphics()
    external fun lobbyTextureIds(): IntArray
    external fun pollEvent(): IntArray?
    external fun updateHud()
    external fun settingsJson(): String
    external fun startStream(width: Int, height: Int, foveation: FloatArray?): IntArray
    external fun stopStream()
    external fun createDecoder(
        codec: Int, maxBuffering: Float, historyWeight: Float, software: Boolean,
        keys: Array<String>, types: IntArray, values: Array<String>)
    external fun renderLobby(orientation: FloatArray, fov: FloatArray, ipd: Float)
    external fun renderStream(orientation: FloatArray, fov: FloatArray): Boolean

    // Qualquer thread
    external fun pathId(path: String): Long
    external fun sendViewParams(fov: FloatArray, ipd: Float)
    external fun sendTracking(timestampNs: Long, ids: LongArray, poses: FloatArray)
    external fun sendButton(path: Long, binary: Boolean, value: Float)
    external fun sendProfile(device: Long, profile: Long)
}
