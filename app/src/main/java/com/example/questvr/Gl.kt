package com.example.questvr

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class Program(vertex: String, fragment: String) {
    private val id = GLES20.glCreateProgram()
    private val locations = HashMap<String, Int>()

    init {
        GLES20.glAttachShader(id, compile(GLES20.GL_VERTEX_SHADER, vertex))
        GLES20.glAttachShader(id, compile(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glLinkProgram(id)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetProgramInfoLog(id) }
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { GLES20.glGetShaderInfoLog(shader) }
        return shader
    }

    fun use() = GLES20.glUseProgram(id)
    fun uniform(name: String) = locations.getOrPut(name) { GLES20.glGetUniformLocation(id, name) }

    fun attribute(name: String, buffer: FloatBuffer, size: Int, stride: Int, offset: Int) {
        val loc = locations.getOrPut("a:$name") { GLES20.glGetAttribLocation(id, name) }
        buffer.position(offset)
        GLES20.glEnableVertexAttribArray(loc)
        GLES20.glVertexAttribPointer(loc, size, GLES20.GL_FLOAT, false, stride * 4, buffer)
        buffer.position(0)
    }
}

fun floats(vararg v: Float): FloatBuffer =
    ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(v); position(0) }
