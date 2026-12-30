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

    fun theaterBar() = Panel(760, 110, 40f, -1.75f, baseRadius = 2.9f).apply {
        var x = 20f
        for (id in listOf("back", "up", "down", "keyboard", "recenter")) {
            buttons.add(Button(id, RectF(x, 13f, x + 84, 97f), icon = id))
            x += 104f
        }
        buttons.add(Button("theater", RectF(560f, 14f, 740f, 96f), "✕ Sair"))
    }

    fun dock() = Panel(1000, 140, 55f, -1.4f, baseRadius = 2.9f).apply {
        var x = 30f
        for (id in listOf("menu", "home", "keyboard", "recenter", "gaze", "theater", "settings", "game")) {
            buttons.add(Button(id, RectF(x, 22f, x + 96, 118f), icon = id))
            x += 121f
        }
    }

    fun menu(time: () -> String, fps: () -> String, date: String, accent: Int) = Panel(1200, 800, 72f, 0f).also { panel ->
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
            c.drawText(time(), 1140f, 95f, p)
            p.typeface = Typeface.DEFAULT
            p.textSize = 28f
            p.color = Color.argb(190, 255, 255, 255)
            c.drawText(date, 1140f, 138f, p)
            p.textAlign = Paint.Align.LEFT
            c.drawText(fps(), 230f, 144f, p)
        }
        fun card(id: String, x: Float, label: String, sub: String, icon: String, color: Int) =
            panel.buttons.add(Button(id, RectF(x, 180f, x + 185, 640f), label, icon, sub, color))
        card("browser", 25f, "Navegar", "Internet\nem 360°", "globe", Color.rgb(20, 120, 230))
        card("game", 218f, "Tiro", "Cidade em\nConflito", "game", Color.rgb(235, 110, 35))
        card("mundo", 411f, "Blocos", "Mundo de\nBlocos", "cube", Color.rgb(120, 150, 40))
        card("apps", 604f, "Apps", "Do seu\ncelular", "menu", Color.rgb(30, 160, 100))
        card("pc", 797f, "PC", "Jogos do\ncomputador", "pc", Color.rgb(0, 170, 200))
        card("settings", 990f, "Ajustes", "Tela e\ncontrole", "settings", Color.rgb(125, 75, 220))
        panel.buttons.add(Button("recenter", RectF(250f, 680f, 580f, 765f), "Recentralizar"))
        panel.buttons.add(Button("exit", RectF(620f, 680f, 950f, 765f), "Sair do app"))
    }

    fun settings(cfg: Settings, tab: Int, page: Int) = Panel(1200, 970, 74f, 0f).also { panel ->
        val category = Settings.CATEGORIES[tab]
        val pages = category.options.chunked(6)
        val options = pages[page % pages.size]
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
            options.forEachIndexed { i, o ->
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
            val y = 120f + i * 64f
            panel.buttons.add(Button("tab:$i", RectF(36f, y, 284f, y + 58f), cat.title))
        }
        options.forEachIndexed { i, o ->
            val y = 126f + i * 100f
            val list = o.choices.isNotEmpty()
            panel.buttons.add(Button("dec:${o.key}", RectF(718f, y, 800f, y + 76f), if (list) "‹" else "−", repeat = true))
            panel.buttons.add(Button("inc:${o.key}", RectF(1088f, y, 1170f, y + 76f), if (list) "›" else "+", repeat = true))
        }
        fun footer(id: String, x: Float, w: Float, label: String) =
            panel.buttons.add(Button(id, RectF(x, 745f, x + w, 825f), label))
        footer("menu", 320f, 250f, "← Menu")
        if (pages.size > 1) footer("page", 590f, 290f, "Página ${page % pages.size + 1}/${pages.size} ›")
        else if (category.title == "Navegador") footer("clear", 590f, 290f, "Limpar cookies")
        footer("reset", 900f, 280f, "Restaurar padrões")
    }

    /** Tela do PC: vídeo do computador. Tela plana = monitor; 360 = envolvente. */
    fun pcScreen() = Panel(1920, 1080, 90f, 0f)

    fun pcBar(mode: String, locked: Boolean, muted: Boolean, stats: () -> String) =
        Panel(1100, 200, 52f, -2.6f, baseRadius = 2.9f).apply {
        decor = { c, p ->
            p.color = Color.argb(200, 140, 230, 255)
            p.textSize = 26f
            p.textAlign = Paint.Align.CENTER
            c.drawText(stats(), 550f, 188f, p)
        }
        buttons.add(Button("menu", RectF(16f, 10f, 196f, 78f), "← Menu"))
        buttons.add(Button("pcModeFlat", RectF(212f, 10f, 452f, 78f),
            if (mode == "flat") "● Tela plana" else "Tela plana"))
        buttons.add(Button("pcMode360", RectF(468f, 10f, 708f, 78f),
            if (mode == "immersive") "● 360°" else "360°"))
        buttons.add(Button("recenter", RectF(724f, 10f, 904f, 78f), "Centralizar"))
        buttons.add(Button("pcDisconnect", RectF(920f, 10f, 1084f, 78f), "Sair"))
        if (mode == "immersive") buttons.add(Button("pcLock", RectF(212f, 90f, 540f, 154f),
            if (locked) "Tela: segue a cabeça" else "Tela: parada"))
        buttons.add(Button("pcSound", RectF(556f, 90f, 884f, 154f),
            if (muted) "Som: desligado" else "Som: ligado"))
    }

    /** Aba PC: status da conexão e como conectar no Quest VR PC. */
    fun pc(status: String, connected: Boolean, ip: String, accent: Int, mode: String = "immersive") =
        Panel(1200, 850, 74f, 0f).also { panel ->
            panel.decor = { c, p ->
                p.color = Color.WHITE
                p.typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                p.textSize = 64f
                c.drawText("Jogar no PC", 60f, 100f, p)
                p.color = accent
                c.drawRoundRect(64f, 122f, 200f, 132f, 5f, 5f, p)
                p.typeface = Typeface.DEFAULT
                p.textSize = 34f
                p.color = if (connected) Color.rgb(90, 230, 150) else Color.argb(230, 255, 255, 255)
                wrap(status, 52).take(3).forEachIndexed { i, line ->
                    c.drawText(line, 60f, 205f + i * 46f, p)
                }
                p.color = Color.argb(205, 255, 255, 255)
                p.textSize = 31f
                val steps = listOf(
                    "1. No PC, abra o QuestVrPc.exe e clique em Ligar servidor.",
                    "2. Deixe o PC e o celular na mesma rede (Wi-Fi 5 GHz ou cabo USB).",
                    "3. Toque em Conectar aqui embaixo e abra o jogo no PC.",
                    "Controle no celular joga no PC. Olhe para baixo para ver o menu."
                )
                steps.forEachIndexed { i, line -> c.drawText(line, 60f, 400f + i * 50f, p) }
                if (ip.isNotEmpty()) {
                    p.color = Color.argb(190, 255, 255, 255)
                    p.textSize = 30f
                    c.drawText("IP do PC: $ip", 60f, 562f, p)
                }
            }
            panel.buttons.add(Button("pcModeFlat", RectF(60f, 575f, 580f, 660f),
                if (mode == "flat") "● 🖥 Tela plana" else "🖥 Tela plana"))
            panel.buttons.add(Button("pcMode360", RectF(610f, 575f, 1140f, 660f),
                if (mode == "immersive") "● 🥽 360° Imersivo" else "🥽 360° Imersivo"))
            panel.buttons.add(Button("pcConnect", RectF(60f, 680f, 500f, 785f),
                if (connected) "Reconectar" else "▶ Conectar ao PC"))
            panel.buttons.add(Button("pcIp", RectF(530f, 680f, 860f, 785f), "Digitar IP"))
            panel.buttons.add(Button("menu", RectF(890f, 680f, 1140f, 785f), "← Menu"))
            panel.buttons.add(Button("steamvr", RectF(60f, 820f, 1140f, 925f),
                "🎮 SteamVR: visão total (precisa do ALVR no PC)"))
        }

    private fun wrap(text: String, maxChars: Int): List<String> {
        val lines = mutableListOf<String>()
        var line = ""
        for (word in text.split(" ")) {
            if (line.isNotEmpty() && line.length + word.length + 1 > maxChars) {
                lines.add(line); line = word
            } else line = if (line.isEmpty()) word else "$line $word"
        }
        if (line.isNotEmpty()) lines.add(line)
        return lines
    }

    fun keyboard() = Panel(1100, 450, 60f, -1.75f, baseRadius = 2.8f)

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

    fun apps(apps: List<AppEntry>, favorites: Set<String>, filter: Int, page: Int, editing: Boolean, notice: String) =
        Panel(1200, 850, 74f, 0f).also { panel ->
            val shown = apps.filter {
                if (filter == 0) it.id.startsWith("web:")
                else !it.id.startsWith("web:") &&
                    (editing || when (filter) { 1 -> it.id in favorites; 2 -> it.game; else -> true })
            }
            val pages = maxOf(1, (shown.size + 14) / 15)
            val current = Math.floorMod(page, pages)
            panel.decor = { c, p ->
                p.color = Color.WHITE
                p.textSize = 28f
                p.textAlign = Paint.Align.CENTER
                val message = when {
                    apps.isEmpty() -> "Carregando…"
                    filter == 0 -> ""
                    shown.isEmpty() -> "Nada aqui ainda. Toque em ★ Escolher favoritos."
                    else -> ""
                }
                c.drawText(message, 600f, 420f, p)
                if (notice.isNotEmpty()) {
                    p.color = Color.rgb(255, 190, 60)
                    c.drawText(notice, 600f, 738f, p)
                    p.color = Color.WHITE
                }
                c.drawText("${current + 1}/$pages", 600f, 795f, p)
            }
            listOf("🎬 Cinema", "★ Favoritos", "Jogos", "Todos").forEachIndexed { i, name ->
                val x = 30f + i * 195f
                panel.buttons.add(Button("filter:$i", RectF(x, 25f, x + 185, 105f), name))
            }
            panel.buttons.add(Button("edit", RectF(820f, 25f, 1170f, 105f),
                if (editing) "✓ Concluir" else "★ Escolher favoritos"))
            shown.drop(current * 15).take(15).forEachIndexed { i, app ->
                val x = 40f + (i % 5) * 226f
                val y = 125f + (i / 5) * 206f
                panel.buttons.add(Button("app:${app.id}", RectF(x, y, x + 214, y + 194), app.name, image = app.icon))
            }
            panel.buttons.add(Button("menu", RectF(40f, 750f, 290f, 830f), "← Menu"))
            panel.buttons.add(Button("prev", RectF(380f, 750f, 500f, 830f), "‹"))
            panel.buttons.add(Button("next", RectF(700f, 750f, 820f, 830f), "›"))
        }
}
