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

    operator fun get(key: String): Float = prefs.getFloat(key, byKey.getValue(key).def)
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
        prefs.edit().putFloat(key, value).apply()
    }

    fun reset() = prefs.edit().clear().apply()

    fun text(o: Option): String =
        if (o.choices.isNotEmpty()) o.choices[int(o.key).coerceIn(0, o.choices.size - 1)]
        else "%.${o.decimals}f%s".format(get(o.key), o.unit)

    companion object {
        private val OFF_ON = listOf("Desligado", "Ligado")
        private fun toggle(key: String, label: String, def: Boolean) =
            Option(key, label, if (def) 1f else 0f, choices = OFF_ON)
        private fun list(key: String, label: String, def: Int, vararg items: String) =
            Option(key, label, def.toFloat(), choices = items.toList())

        val CATEGORIES = listOf(
            Category("Lentes", listOf(
                Option("lens", "Separação das lentes", 63f, 54f, 74f, 1f, " mm"),
                Option("dist", "Distorção", 1f, 0f, 1.6f, 0.1f, "", 1),
                Option("offsetY", "Centro vertical", 0f, -10f, 10f, 1f, " mm"),
                Option("fov", "Campo de visão", 100f, 80f, 110f, 5f, "°"),
                Option("ipd", "Distância entre os olhos", 64f, 54f, 74f, 1f, " mm"),
                Option("res", "Resolução", 100f, 60f, 130f, 10f, "%")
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
            Category("Navegador", listOf(
                list("search", "Buscador", 0, "Google", "DuckDuckGo", "Bing", "Brave"),
                Option("zoom", "Tamanho do texto", 100f, 70f, 200f, 10f, "%"),
                toggle("desktop", "Versão para computador", false),
                toggle("js", "JavaScript", true),
                toggle("autoKeyboard", "Teclado VR automático", true)
            )),
            Category("Jogo", listOf(
                list("look", "Câmera", 0, "Giroscópio + controle", "Só giroscópio", "Só controle"),
                Option("sens", "Sensibilidade do controle", 1f, 0.4f, 2.5f, 0.1f, "×", 1),
                toggle("invertY", "Inverter eixo Y", false),
                list("quality", "Qualidade gráfica", 1, "Leve", "Média", "Alta"),
                toggle("shadows", "Sombras", true),
                Option("hud", "Tamanho do painel", 100f, 70f, 130f, 10f, "%")
            ))
        )
        private val byKey = CATEGORIES.flatMap { it.options }.associateBy { it.key }
    }
}
