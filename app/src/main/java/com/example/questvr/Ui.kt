package com.example.questvr

import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface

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

    fun dock() = Panel(1000, 140, 55f, -1.4f, radius = 2.9f).apply {
        var x = 30f
        for (id in listOf("menu", "home", "keyboard", "recenter", "gaze", "theater", "settings", "game")) {
            buttons.add(Button(id, RectF(x, 22f, x + 96, 118f), icon = id))
            x += 121f
        }
    }

    fun menu(time: String, date: String, accent: Int) = Panel(1200, 800, 72f, 0f).also { panel ->
        panel.decor = { c, p ->
            p.color = Color.WHITE
            p.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            p.textSize = 76f
            c.drawText("QuestVR", 60f, 108f, p)
            p.color = accent
            c.drawRoundRect(64f, 130f, 200f, 140f, 5f, 5f, p)
            p.textAlign = Paint.Align.RIGHT
            p.color = Color.WHITE
            p.textSize = 66f
            c.drawText(time, 1140f, 95f, p)
            p.typeface = Typeface.DEFAULT
            p.textSize = 28f
            p.color = Color.argb(190, 255, 255, 255)
            c.drawText(date, 1140f, 138f, p)
        }
        fun card(id: String, x: Float, label: String, sub: String, icon: String, color: Int) =
            panel.buttons.add(Button(id, RectF(x, 180f, x + 350, 640f), label, icon, sub, color))
        card("browser", 55f, "Navegador", "Pesquise e navegue\nem 360°", "globe", Color.rgb(20, 120, 230))
        card("game", 425f, "Jogo", "Cidade em Conflito\nVR com controle PS4", "game", Color.rgb(235, 110, 35))
        card("settings", 795f, "Ajustes", "Lentes, cenário,\nolhar e muito mais", "settings", Color.rgb(125, 75, 220))
        panel.buttons.add(Button("recenter", RectF(250f, 680f, 580f, 765f), "Recentralizar"))
        panel.buttons.add(Button("exit", RectF(620f, 680f, 950f, 765f), "Sair do app"))
    }

    fun settings(cfg: Settings, tab: Int) = Panel(1200, 850, 74f, 0f).also { panel ->
        val category = Settings.CATEGORIES[tab]
        panel.decor = { c, p ->
            p.color = Color.argb(70, 0, 0, 0)
            c.drawRoundRect(20f, 20f, 300f, 830f, 36f, 36f, p)
            p.color = Color.WHITE
            p.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            p.textSize = 44f
            c.drawText("Ajustes", 50f, 85f, p)
            c.drawText(category.title, 340f, 85f, p)
            p.typeface = Typeface.DEFAULT
            p.textSize = 30f
            category.options.forEachIndexed { i, o ->
                val y = 120f + i * 100f
                p.color = Color.argb(45, 255, 255, 255)
                c.drawRoundRect(320f, y, 1180f, y + 88f, 24f, 24f, p)
                p.color = Color.WHITE
                p.textAlign = Paint.Align.LEFT
                c.drawText(o.label, 345f, y + 55f, p)
                p.textAlign = Paint.Align.CENTER
                c.drawText(cfg.text(o), 950f, y + 55f, p)
            }
        }
        Settings.CATEGORIES.forEachIndexed { i, cat ->
            val y = 120f + i * 92f
            panel.buttons.add(Button("tab:$i", RectF(36f, y, 284f, y + 80f), cat.title))
        }
        category.options.forEachIndexed { i, o ->
            val y = 126f + i * 100f
            val list = o.choices.isNotEmpty()
            panel.buttons.add(Button("dec:${o.key}", RectF(718f, y, 800f, y + 76f), if (list) "‹" else "−", repeat = true))
            panel.buttons.add(Button("inc:${o.key}", RectF(1088f, y, 1170f, y + 76f), if (list) "›" else "+", repeat = true))
        }
        fun footer(id: String, x: Float, w: Float, label: String) =
            panel.buttons.add(Button(id, RectF(x, 745f, x + w, 825f), label))
        footer("menu", 320f, 250f, "← Menu")
        footer("clear", 590f, 290f, "Limpar cookies")
        footer("reset", 900f, 280f, "Restaurar padrões")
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
