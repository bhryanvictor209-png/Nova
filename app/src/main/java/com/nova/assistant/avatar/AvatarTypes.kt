package com.nova.assistant.avatar

/** Expressões faciais da NOVA. */
enum class Expression(val label: String) {
    NEUTRAL("Neutra"),
    HAPPY("Feliz"),
    EXCITED("Animada"),
    SURPRISED("Surpresa"),
    FOCUSED("Concentrada"),
    SAD("Triste"),
    DOUBT("Dúvida"),
    SATISFIED("Satisfeita"),
    RESTING("Olhos fechados")
}

/** Os três estados principais dos olhos (AUTO = segue a expressão). */
enum class EyeMode(val label: String) {
    AUTO("Automático"),
    OPEN("Abertos"),
    CLOSED("Fechados"),
    PROCESSING("Processando")
}

/** Os quatro estados principais da boca. */
enum class MouthShape(val label: String) {
    CLOSED("Fechada"),
    HALF("Meio aberta"),
    OPEN("Aberta"),
    ROUND("Bolinha")
}

/** Animações de corpo. Algumas são contínuas (repouso, fala...), outras acontecem uma vez. */
enum class Motion(val label: String) {
    ENTRY("Entrada"),
    EXIT("Saída"),
    IDLE("Repouso"),
    ATTENTION("Atenção"),
    PROCESSING("Processamento"),
    SPEAKING("Fala"),
    CELEBRATE("Comemoração"),
    ERROR("Erro"),
    WAITING("Espera"),
    APPROACH("Aproximação"),
    RETREAT("Afastamento"),
    FLY("Voo"),
    SPIN("Rotação"),
    ACCELERATE("Aceleração"),
    DECELERATE("Desaceleração"),
    TAP("Toque")
}

/** Desenho de cada olho. */
enum class EyeShape { OVAL, CLOSED, HAPPY, CHEVRON }

/** Postura do corpo calculada a cada quadro. Distâncias em "raios da esfera". */
class Pose {
    var dx = 0f
    var dy = 0f
    var scale = 1f
    var alpha = 1f
    var roll = 0f      // inclinação lateral, em graus
    var yaw = 0f       // giro para os lados, em radianos (+ = olha para a direita)
    var pitch = 0f     // giro para cima/baixo, em radianos (+ = olha para cima)
    var glowBoost = 0f
    var ripple = -1f   // 0..1 durante a onda do toque; -1 = sem onda
    var rippleDirX = 0f
    var rippleDirY = 1f

    fun reset() {
        dx = 0f; dy = 0f; scale = 1f; alpha = 1f
        roll = 0f; yaw = 0f; pitch = 0f; glowBoost = 0f
        ripple = -1f; rippleDirX = 0f; rippleDirY = 1f
    }
}

/** Estado de um olho no quadro atual. */
class EyeFrame {
    var shape = EyeShape.OVAL
    var prevShape = EyeShape.OVAL
    var blend = 1f        // 0..1 transição entre formatos
    var w = 1f
    var h = 1f
    var lidCut = 0f       // fração do topo do olho coberta pela "pálpebra"
    var lidAngle = 0f     // graus; + = canto externo mais baixo (triste)
    var dy = 0f
}

/** Tudo o que o rosto precisa para ser desenhado em um quadro. */
class FaceFrame {
    val left = EyeFrame()
    val right = EyeFrame()
    var openness = 1f                 // piscar: 1 aberto, ~0 fechado
    var dotsAlpha = 0f                // visibilidade das três bolinhas
    val dotLevels = FloatArray(3)     // brilho de cada bolinha (0..1)
    var mouthW = 0.24f
    var mouthTop = 0f
    var mouthBottom = 0f
    var mouthSmile = 0.025f
    var mouthDx = 0f
    var mouthTilt = 0f
}
