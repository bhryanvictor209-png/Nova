package com.nova.assistant.avatar

import android.os.SystemClock
import kotlin.math.max

/**
 * Linha do tempo da boca para uma frase em português.
 *
 * Regras:
 *  - vogais "a" fortes e "é" -> boca aberta
 *  - "o", "u" -> boca em bolinha (sons arredondados)
 *  - "e", "i" e sílabas fracas -> boca meio aberta
 *  - m, b, p no início da sílaba -> boca fecha rapidinho
 *  - vírgula e ponto -> pausa com a boca fechada
 * Cada formato dura pelo menos 70 ms, para não ficar rápido demais.
 */
class LipTimeline private constructor(
    private val times: LongArray,
    private val shapes: Array<MouthShape>,
    private val wordStartByChar: Map<Int, Long>,
    val durationMs: Long
) {
    fun shapeAt(t: Long): MouthShape {
        if (times.isEmpty() || t < 0L || t >= durationMs) return MouthShape.CLOSED
        var lo = 0
        var hi = times.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (times[mid] <= t) lo = mid else hi = mid - 1
        }
        return shapes[lo]
    }

    /** Momento (na linha do tempo) em que começa a palavra que contém [charIndex]. */
    fun timeForChar(charIndex: Int): Long? {
        wordStartByChar[charIndex]?.let { return it }
        var best = -1
        for (k in wordStartByChar.keys) if (k <= charIndex && k > best) best = k
        return if (best >= 0) wordStartByChar[best] else null
    }

    private class Nucleus(
        val first: Char,
        val last: Char,
        val length: Int,
        val bilabialOnset: Boolean,
        val hasAccent: Boolean
    )

    companion object {
        private const val VOWELS = "aáàâãeéêiíoóôõuúüy"
        private const val ACCENTED = "áàâãéêíóôõú"
        private const val MIN_STEP = 70f
        private val TOKEN = Regex("[\\p{L}\\p{N}]+|[.,;:!?…]+")

        fun build(text: String, rate: Float): LipTimeline {
            val r = rate.coerceIn(0.5f, 2.5f)
            val times = ArrayList<Long>()
            val shapes = ArrayList<MouthShape>()
            val starts = HashMap<Int, Long>()
            var t = 0L

            fun key(shape: MouthShape) {
                if (times.isNotEmpty() && times[times.size - 1] == t) {
                    shapes[shapes.size - 1] = shape
                } else {
                    times.add(t)
                    shapes.add(shape)
                }
            }

            fun advance(ms: Float) {
                t += max(MIN_STEP, ms / r).toLong()
            }

            for (m in TOKEN.findAll(text)) {
                val tok = m.value
                if (!tok[0].isLetterOrDigit()) {
                    key(MouthShape.CLOSED)
                    val longPause = tok.any { it == '.' || it == '!' || it == '?' || it == '…' }
                    advance(if (longPause) 380f else 220f)
                    continue
                }
                starts[m.range.first] = t
                val word = tok.lowercase()

                if (word.all { it.isDigit() }) {
                    // Números: duas sílabas por dígito, alternando.
                    for (i in 0 until word.length * 2) {
                        key(if (i % 2 == 0) MouthShape.HALF else MouthShape.OPEN)
                        advance(150f)
                    }
                    continue
                }

                val nuclei = findNuclei(word)
                if (nuclei.isEmpty()) {
                    key(MouthShape.HALF)
                    advance(160f)
                    continue
                }
                val stress = stressIndex(word, nuclei)
                nuclei.forEachIndexed { i, nu ->
                    val stressed = i == stress
                    val isLast = i == nuclei.size - 1
                    if (nu.bilabialOnset) {
                        key(MouthShape.CLOSED)
                        advance(60f)
                    }
                    val dur = if (stressed) 215f else 165f
                    val s1 = vowelShape(nu.first, stressed, isLast)
                    val s2 = vowelShape(nu.last, false, isLast)
                    if (nu.length > 1 && s2 != s1) {
                        key(s1); advance(dur * 0.55f)
                        key(s2); advance(dur * 0.45f)
                    } else {
                        key(s1); advance(dur)
                    }
                }
            }
            key(MouthShape.CLOSED)
            return LipTimeline(times.toLongArray(), shapes.toTypedArray(), starts, t + 250L)
        }

        private fun findNuclei(w: String): List<Nucleus> {
            val out = ArrayList<Nucleus>()
            var i = 0
            while (i < w.length) {
                if (w[i] in VOWELS) {
                    var j = i
                    while (j < w.length && w[j] in VOWELS) j++
                    var start = i
                    // "que", "gui": o "u" não é pronunciado
                    if (j - i > 1 && w[i] == 'u' && i > 0 && (w[i - 1] == 'q' || w[i - 1] == 'g')) start = i + 1
                    val seg = w.substring(start, j)
                    val prev = if (i > 0) w[i - 1] else ' '
                    out.add(
                        Nucleus(
                            first = seg.first(),
                            last = seg.last(),
                            length = seg.length,
                            bilabialOnset = prev == 'm' || prev == 'b' || prev == 'p',
                            hasAccent = seg.any { it in ACCENTED }
                        )
                    )
                    i = j
                } else {
                    i++
                }
            }
            return out
        }

        private fun stressIndex(w: String, n: List<Nucleus>): Int {
            val accent = n.indexOfFirst { it.hasAccent }
            if (accent >= 0) return accent
            if (n.size == 1) return if (w.length <= 2) -1 else 0
            val oxytone = listOf("r", "l", "z", "x", "i", "u", "im", "um", "is", "us").any { w.endsWith(it) }
            return if (oxytone) n.size - 1 else n.size - 2
        }

        private fun vowelShape(c: Char, stressed: Boolean, isLast: Boolean): MouthShape = when (c) {
            'a', 'á', 'à', 'â', 'ã' -> if (stressed || !isLast) MouthShape.OPEN else MouthShape.HALF
            'é' -> MouthShape.OPEN
            'e', 'ê', 'i', 'í', 'y' -> MouthShape.HALF
            'o', 'ó', 'ô', 'õ', 'u', 'ú', 'ü' -> MouthShape.ROUND
            else -> MouthShape.HALF
        }
    }
}

/**
 * Toca a linha do tempo da boca em sincronia com o mecanismo de voz.
 * Os eventos da voz chegam em outra thread; por isso os campos são @Volatile
 * e o avatar só "consulta" o formato da boca a cada quadro.
 */
class LipSyncPlayer {
    @Volatile private var timeline: LipTimeline? = null
    @Volatile private var utteranceId: String? = null
    @Volatile private var anchor = 0L

    @Volatile var isActive = false
        private set

    fun prepare(id: String, text: String, rate: Float) {
        timeline = LipTimeline.build(text, rate)
        utteranceId = id
        isActive = false
    }

    fun onStart(id: String?) {
        if (id == null || id != utteranceId) return
        anchor = SystemClock.uptimeMillis()
        isActive = true
    }

    /** Chamado quando a voz informa qual palavra está falando agora: ressincroniza. */
    fun onRange(id: String?, start: Int) {
        if (id == null || id != utteranceId) return
        val tl = timeline ?: return
        val t = tl.timeForChar(start) ?: return
        anchor = SystemClock.uptimeMillis() - t
        isActive = true
    }

    fun onEnd(id: String?) {
        if (id != null && id != utteranceId) return
        isActive = false
    }

    fun stopAll() {
        isActive = false
        utteranceId = null
    }

    /** Formato da boca agora, ou null se a NOVA não estiver falando. */
    fun mouthAt(now: Long): MouthShape? {
        if (!isActive) return null
        val tl = timeline ?: return null
        return tl.shapeAt(now - anchor)
    }
}
