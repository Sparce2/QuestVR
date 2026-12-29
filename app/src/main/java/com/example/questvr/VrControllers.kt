package com.example.questvr

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.math.abs

/**
 * O controle PS4 vira dois controles de VR (estilo Quest) para a SteamVR.
 * Share centraliza; Share + Options sai. Usado só na thread da interface.
 */
class VrControllers(private val onRecenter: () -> Unit, private val onExit: () -> Unit) {
    private val sent = HashMap<String, Float>()
    private val ids = HashMap<String, Long>()
    private var share = false
    private var options = false
    /** true só durante a transmissão. */
    @Volatile var active = false
        set(value) {
            field = value
            sent.clear()
        }

    fun key(event: KeyEvent): Boolean {
        if (event.source and InputDevice.SOURCE_GAMEPAD != InputDevice.SOURCE_GAMEPAD) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        if (event.repeatCount > 0) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A -> button(RIGHT, "a/click", down)
            KeyEvent.KEYCODE_BUTTON_B -> button(RIGHT, "b/click", down)
            KeyEvent.KEYCODE_BUTTON_X -> button(LEFT, "x/click", down)
            KeyEvent.KEYCODE_BUTTON_Y -> button(LEFT, "y/click", down)
            KeyEvent.KEYCODE_BUTTON_L1 -> scalar(LEFT, "squeeze/value", if (down) 1f else 0f)
            KeyEvent.KEYCODE_BUTTON_R1 -> scalar(RIGHT, "squeeze/value", if (down) 1f else 0f)
            KeyEvent.KEYCODE_BUTTON_L2 -> scalar(LEFT, "trigger/value", if (down) 1f else 0f)
            KeyEvent.KEYCODE_BUTTON_R2 -> scalar(RIGHT, "trigger/value", if (down) 1f else 0f)
            KeyEvent.KEYCODE_BUTTON_THUMBL -> button(LEFT, "thumbstick/click", down)
            KeyEvent.KEYCODE_BUTTON_THUMBR -> button(RIGHT, "thumbstick/click", down)
            KeyEvent.KEYCODE_BUTTON_SELECT -> {
                share = down
                if (down && options) onExit() else if (down) onRecenter()
            }
            KeyEvent.KEYCODE_BUTTON_START -> {
                options = down
                if (down && share) onExit() else button(LEFT, "menu/click", down)
            }
            else -> return false
        }
        return true
    }

    fun motion(event: MotionEvent): Boolean {
        if (event.source and InputDevice.SOURCE_JOYSTICK != InputDevice.SOURCE_JOYSTICK ||
            event.actionMasked != MotionEvent.ACTION_MOVE) return false
        fun axis(a: Int) = event.getAxisValue(a).let { if (abs(it) < 0.12f) 0f else it }
        scalar(LEFT, "thumbstick/x", axis(MotionEvent.AXIS_X))
        scalar(LEFT, "thumbstick/y", -axis(MotionEvent.AXIS_Y))
        scalar(RIGHT, "thumbstick/x", axis(MotionEvent.AXIS_Z))
        scalar(RIGHT, "thumbstick/y", -axis(MotionEvent.AXIS_RZ))
        scalar(LEFT, "trigger/value",
            maxOf(axis(MotionEvent.AXIS_LTRIGGER), axis(MotionEvent.AXIS_BRAKE)))
        scalar(RIGHT, "trigger/value",
            maxOf(axis(MotionEvent.AXIS_RTRIGGER), axis(MotionEvent.AXIS_GAS)))
        return true
    }

    /** Toque na tela = gatilho direito, para clicar em menus sem controle. */
    fun tap(down: Boolean) = scalar(RIGHT, "trigger/value", if (down) 1f else 0f)

    fun releaseAll() {
        for ((path, value) in sent.toList()) {
            if (value != 0f) send(path, path.endsWith("/click"), 0f)
        }
        share = false
        options = false
    }

    private fun button(hand: String, input: String, down: Boolean) =
        send("/user/hand/$hand/input/$input", true, if (down) 1f else 0f)

    private fun scalar(hand: String, input: String, value: Float) =
        send("/user/hand/$hand/input/$input", false, value)

    private fun send(path: String, binary: Boolean, value: Float) {
        if (!active || sent[path] == value) return
        sent[path] = value
        AlvrNative.sendButton(ids.getOrPut(path) { AlvrNative.pathId(path) }, binary, value)
    }

    private companion object {
        const val LEFT = "left"
        const val RIGHT = "right"
    }
}
