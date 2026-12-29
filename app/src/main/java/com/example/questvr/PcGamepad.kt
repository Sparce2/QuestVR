package com.example.questvr

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import org.json.JSONObject
import kotlin.math.abs

/**
 * Junta o estado do controle (PS4 etc.) para mandar ao PC.
 * Share + Options ao mesmo tempo volta ao menu. Usado só na thread da interface.
 */
class PcGamepad(
    private val send: (JSONObject, Boolean) -> Unit,
    private val onExit: () -> Unit
) {
    private var buttons = 0
    private var hat = 0
    private var lx = 0f
    private var ly = 0f
    private var rx = 0f
    private var ry = 0f
    private var leftAxis = 0f
    private var rightAxis = 0f

    fun isGamepad(source: Int) =
        source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK

    /** true se a tecla era do controle e foi tratada. */
    fun key(event: KeyEvent): Boolean {
        val bit = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> 1
            KeyEvent.KEYCODE_BUTTON_B -> 2
            KeyEvent.KEYCODE_BUTTON_X -> 4
            KeyEvent.KEYCODE_BUTTON_Y -> 8
            KeyEvent.KEYCODE_BUTTON_L1 -> 16
            KeyEvent.KEYCODE_BUTTON_R1 -> 32
            KeyEvent.KEYCODE_BUTTON_SELECT -> 64
            KeyEvent.KEYCODE_BUTTON_START -> 128
            KeyEvent.KEYCODE_BUTTON_THUMBL -> 256
            KeyEvent.KEYCODE_BUTTON_THUMBR -> 512
            KeyEvent.KEYCODE_DPAD_UP -> 1024
            KeyEvent.KEYCODE_DPAD_DOWN -> 2048
            KeyEvent.KEYCODE_DPAD_LEFT -> 4096
            KeyEvent.KEYCODE_DPAD_RIGHT -> 8192
            KeyEvent.KEYCODE_BUTTON_L2 -> L2
            KeyEvent.KEYCODE_BUTTON_R2 -> R2
            else -> return false
        }
        if (event.repeatCount > 0) return true
        buttons = if (event.action == KeyEvent.ACTION_DOWN) buttons or bit else buttons and bit.inv()
        if (buttons and EXIT == EXIT) {
            reset()
            onExit()
        } else publish()
        return true
    }

    fun motion(ev: MotionEvent): Boolean {
        if (ev.actionMasked != MotionEvent.ACTION_MOVE) return false
        fun axis(a: Int) = ev.getAxisValue(a).let { if (abs(it) < 0.12f) 0f else it }
        lx = axis(MotionEvent.AXIS_X)
        ly = axis(MotionEvent.AXIS_Y)
        rx = axis(MotionEvent.AXIS_Z)
        ry = axis(MotionEvent.AXIS_RZ)
        leftAxis = maxOf(axis(MotionEvent.AXIS_LTRIGGER), axis(MotionEvent.AXIS_BRAKE))
        rightAxis = maxOf(axis(MotionEvent.AXIS_RTRIGGER), axis(MotionEvent.AXIS_GAS))
        val x = ev.getAxisValue(MotionEvent.AXIS_HAT_X)
        val y = ev.getAxisValue(MotionEvent.AXIS_HAT_Y)
        hat = (if (y < -0.5f) 1024 else 0) or (if (y > 0.5f) 2048 else 0) or
            (if (x < -0.5f) 4096 else 0) or (if (x > 0.5f) 8192 else 0)
        publish()
        return true
    }

    /** Solta tudo (saiu da tela do PC ou o app foi para segundo plano). */
    fun reset() {
        buttons = 0
        hat = 0
        lx = 0f; ly = 0f; rx = 0f; ry = 0f
        leftAxis = 0f; rightAxis = 0f
        publish()
    }

    private fun publish() {
        val lt = if (buttons and L2 != 0) 1f else leftAxis
        val rt = if (buttons and R2 != 0) 1f else rightAxis
        val pressed = (buttons or hat) and 0x3FFF
        val active = pressed != 0 || lt > 0f || rt > 0f || lx != 0f || ly != 0f || rx != 0f || ry != 0f
        send(JSONObject()
            .put("lx", lx.toDouble()).put("ly", ly.toDouble())
            .put("rx", rx.toDouble()).put("ry", ry.toDouble())
            .put("lt", lt.toDouble()).put("rt", rt.toDouble())
            .put("buttons", pressed), active)
    }

    private companion object {
        /** Bits internos: os gatilhos digitais viram lt/rt. */
        const val L2 = 1 shl 20
        const val R2 = 1 shl 21
        const val EXIT = 64 or 128
    }
}
