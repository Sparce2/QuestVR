package com.example.questvr

import android.content.Context
import kotlin.math.roundToInt

/** Uma opção da tela de configurações. choices vazio = controle numérico (− valor +). */
class Option(
    val key: String, val label: String, val def: Float,
    val min: Float = 0f, val max: Float = 1f, val step: Float = 1f,
    val unit: String = "", val decimals: Int = 0, val choices: List<String> = emptyList()
)

class Category(val title: String, val options: List<Option>)

class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("cfg", Context.MODE_PRIVATE)

    /** Lido várias vezes por quadro: guardar na memória evita trabalho repetido. */
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Float>()

    operator fun get(key: String): Float =
        cache[key] ?: prefs.getFloat(key, byKey.getValue(key).def).also { cache[key] = it }
    fun int(key: String) = get(key).roundToInt()
    fun on(key: String) = get(key) > 0.5f

    /** direction = +1 ou -1. Listas dão a volta; números param no limite. */
    fun change(key: String, direction: Int) {
        val o = byKey.getValue(key)
        val value = if (o.choices.isNotEmpty()) {
            ((int(key) + direction + o.choices.size) % o.choices.size).toFloat()
        } else {
            (((get(key) + direction * o.step) * 100).roundToInt() / 100f).coerceIn(o.min, o.max)
        }
        val edit = prefs.edit()
        // Um botão não pode ter duas ações: quem usava o novo recebe o antigo.
        if (o.choices === BUTTONS) {
            val old = get(key)
            CATEGORIES.last().options
                .firstOrNull { it.key != key && get(it.key) == value }
                ?.let { edit.putFloat(it.key, old) }
        }
        edit.putFloat(key, value).apply()
        cache.clear()
    }

    /** Valores que o jogo (assets/game/js/vr.js) usa. */
    fun gameConfig(): String = (listOf("lens", "dist", "offsetY", "fov", "ipd", "look", "sens", "invertY",
        "quality", "shadows", "hud", "aimToggle", "confirm", "swapSticks", "deadzone", "fps", "aimHelp", "dynRes") +
        CATEGORIES.last().options.map { it.key }).joinToString(",", "{", "}") { "$it:${get(it)}" }

    fun reset() {
        prefs.edit().clear().apply()
        cache.clear()
    }

    fun text(o: Option): String =
        if (o.choices.isNotEmpty()) o.choices[int(o.key).coerceIn(0, o.choices.size - 1)]
        else "%.${o.decimals}f%s".format(get(o.key), o.unit)

    companion object {
        private val OFF_ON = listOf("Desligado", "Ligado")
        private fun toggle(key: String, label: String, def: Boolean) =
            Option(key, label, if (def) 1f else 0f, choices = OFF_ON)
        private fun list(key: String, label: String, def: Int, vararg items: String) =
            Option(key, label, def.toFloat(), choices = items.toList())

        /** Botões remapeáveis no jogo (SHARE fica reservado para calibração). */
        private val BUTTONS = listOf("✕", "○", "□", "△", "L1", "R1", "L2", "R2",
            "OPTIONS", "L3", "R3", "↑", "↓", "←", "→")
        /** código do botão padrão -> ação */
        private val ACTIONS = listOf(0 to "Pular", 1 to "Agachar", 2 to "Recarregar", 3 to "Trocar arma",
            4 to "Poder 1", 5 to "Poder 2", 6 to "Mirar", 7 to "Atirar", 9 to "Pausar", 10 to "Impulso",
            11 to "Poder supremo", 12 to "Poder 3", 13 to "Poder 4", 14 to "Recentralizar", 15 to "Arma anterior")

        val CATEGORIES = listOf(
            Category("Lentes", listOf(
                Option("lens", "Separação das lentes", 63f, 54f, 74f, 1f, " mm"),
                Option("dist", "Distorção", 1f, 0f, 1.6f, 0.1f, "", 1),
                Option("offsetY", "Centro vertical", 0f, -10f, 10f, 1f, " mm"),
                Option("fov", "Campo de visão", 100f, 80f, 110f, 5f, "°"),
                Option("ipd", "Distância entre os olhos", 64f, 54f, 74f, 1f, " mm")
            )),
            Category("Tela", listOf(
                Option("res", "Resolução 3D", 130f, 80f, 200f, 10f, "%"),
                list("sharp", "Nitidez dos menus", 1, "Normal", "Alta", "Máxima"),
                Option("imageSize", "Tamanho da imagem", 100f, 80f, 115f, 5f, "%"),
                list("screen", "Brilho da tela", 0, "Automático", "25%", "50%", "75%", "100%"),
                list("refresh", "Taxa de atualização", 1, "Padrão", "Máxima"),
                toggle("divider", "Linha divisória", false),
                toggle("mono", "Modo sem óculos", false)
            )),
            Category("Painéis", listOf(
                Option("size", "Tamanho", 100f, 70f, 125f, 5f, "%"),
                Option("distance", "Distância", 3f, 2f, 5f, 0.5f, " m", 1),
                Option("height", "Altura", 0f, -8f, 8f, 1f),
                Option("glass", "Brilho do vidro", 20f, 0f, 60f, 5f, "%"),
                list("accent", "Cor de destaque", 0, "Azul", "Roxo", "Verde", "Laranja", "Rosa")
            )),
            Category("Ambiente", listOf(
                list("scene", "Cenário", 0, "Crepúsculo", "Espaço", "Aurora", "Amanhecer", "Cinema"),
                toggle("stars", "Estrelas", true),
                toggle("mountains", "Montanhas", true),
                toggle("grid", "Piso em grade", true),
                Option("bright", "Iluminação", 100f, 40f, 150f, 10f, "%")
            )),
            Category("Olhar", listOf(
                toggle("gaze", "Clique pelo olhar", true),
                Option("dwell", "Tempo nos botões", 1.3f, 0.6f, 3f, 0.1f, " s", 1),
                Option("dwellWeb", "Tempo na página", 2f, 1f, 4f, 0.25f, " s", 2),
                Option("cursor", "Tamanho do cursor", 100f, 50f, 200f, 10f, "%"),
                Option("predict", "Predição de movimento", 25f, 0f, 60f, 5f, " ms")
            )),
            Category("Cinema", listOf(
                Option("cinemaSize", "Tamanho da tela", 70f, 50f, 90f, 5f, "°"),
                list("shape", "Formato da tela", 0, "Plana", "Curva"),
                toggle("cinemaDark", "Apagar as luzes", true),
                toggle("sound", "Som ao clicar", true)
            )),
            Category("Desempenho", listOf(
                toggle("fps", "Mostrar FPS", false),
                list("webFps", "Fluidez do navegador", 0, "30 fps", "60 fps"),
                toggle("sustain", "Desempenho constante", false)
            )),
            Category("Navegador", listOf(
                list("search", "Buscador", 0, "Google", "DuckDuckGo", "Bing", "Brave"),
                Option("zoom", "Tamanho do texto", 100f, 70f, 200f, 10f, "%"),
                toggle("desktop", "Versão para computador", false),
                toggle("js", "JavaScript", true),
                toggle("autoKeyboard", "Teclado VR automático", true)
            )),
            Category("Jogo", listOf(
                list("look", "Câmera", 0, "Giroscópio + controle", "Só giroscópio", "Só controle"),
                list("quality", "Qualidade gráfica", 2, "Leve", "Média", "Alta", "Ultra", "Extrema"),
                toggle("shadows", "Sombras", true),
                Option("hud", "Tamanho do painel", 100f, 70f, 130f, 10f, "%"),
                toggle("aimToggle", "Mirar alternando", false),
                toggle("aimHelp", "Ajuda de mira", true),
                toggle("dynRes", "Resolução dinâmica", true)
            )),
            Category("Controle", listOf(
                list("confirm", "Clicar nos menus", 0, "✕", "○"),
                Option("sens", "Sensibilidade", 1f, 0.4f, 2.5f, 0.1f, "×", 1),
                toggle("invertY", "Inverter eixo Y", false),
                toggle("swapSticks", "Trocar os analógicos", false),
                Option("deadzone", "Zona morta", 15f, 5f, 40f, 5f, "%")
            )),
            Category("Botões", ACTIONS.mapIndexed { i, (code, name) ->
                Option("b$code", name, i.toFloat(), choices = BUTTONS)
            })
        )
        private val byKey = CATEGORIES.flatMap { it.options }.associateBy { it.key }
    }
}
