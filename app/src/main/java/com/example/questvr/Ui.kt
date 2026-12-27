package com.example.questvr

import android.graphics.RectF

/** Layout dos painéis (coordenadas em pixels de cada textura). */
object Ui {
    fun toolbar() = Panel(1200, 110, 70f, 1.42f).apply {
        fun icon(id: String, x: Float) = buttons.add(Button(id, RectF(x, 13f, x + 84, 97f), icon = id))
        icon("back", 20f); icon("forward", 114f); icon("reload", 208f)
        buttons.add(Button("address", RectF(306f, 16f, 896f, 94f)))
        icon("up", 908f); icon("down", 1002f); icon("theater", 1096f)
    }

    fun browser() = Panel(WebPanelHost.WIDTH, WebPanelHost.HEIGHT, 70f, 0.1f, isWeb = true)

    /** Navegador ampliado para o modo teatro. */
    fun theater() = Panel(WebPanelHost.WIDTH, WebPanelHost.HEIGHT, 90f, 0f, isWeb = true)

    fun theaterBar() = Panel(420, 110, 22f, -1.75f, radius = 2.9f).apply {
        buttons.add(Button("theater", RectF(16f, 14f, 200f, 96f), "Sair"))
        buttons.add(Button("recenter", RectF(220f, 14f, 404f, 96f), "Centrar"))
    }

    fun dock() = Panel(1290, 140, 70f, -1.4f, radius = 2.9f).apply {
        var x = 30f
        fun add(id: String, label: String = "", icon: String = "") {
            buttons.add(Button(id, RectF(x, 22f, x + 96, 118f), label, icon))
            x += 116f
        }
        add("home", icon = "home")
        add("keyboard", icon = "keyboard")
        add("recenter", icon = "recenter")
        add("gaze", icon = "gaze")
        add("theater", icon = "theater")
        x += 20f
        add("lensLess", "L−")
        add("lensMore", "L+")
        add("distLess", "D−")
        add("distMore", "D+")
        buttons.add(Button("game", RectF(x, 22f, x + 170, 118f), "▶ Jogo"))
    }

    fun keyboard() = Panel(1100, 450, 60f, -1.75f, radius = 2.8f)

    fun layoutKeys(panel: Panel, symbols: Boolean, shift: Boolean) {
        panel.buttons.clear()
        val rows = if (symbols) listOf("1234567890", "@#\$_&-+()/", "*\"':;!?=%,")
        else listOf("qwertyuiop", "asdfghjklç", "zxcvbnmáé.")
        rows.forEachIndexed { row, keys ->
            val w = 1070f / keys.length
            keys.forEachIndexed { i, ch ->
                val s = if (shift) ch.uppercase() else ch.toString()
                val x = 15f + i * w
                val y = 15f + row * 106f
                panel.buttons.add(Button("key:$s", RectF(x + 5, y, x + w - 5, y + 96), s))
            }
        }
        var x = 15f
        fun add(id: String, label: String, w: Float) {
            panel.buttons.add(Button(id, RectF(x + 5, 335f, x + w - 5, 431f), label))
            x += w
        }
        add("shift", "⇧", 110f)
        add("symbols", if (symbols) "abc" else "123", 120f)
        add("key: ", "espaço", 330f)
        add("key:.com", ".com", 130f)
        add("backspace", "⌫", 130f)
        add("enter", "Ir", 130f)
        add("close", "✕", 120f)
        panel.dirty = true
    }
}
