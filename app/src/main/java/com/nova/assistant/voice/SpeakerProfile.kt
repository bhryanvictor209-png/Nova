package com.nova.assistant.voice

import com.nova.assistant.settings.NovaSettings
import kotlin.math.sqrt

/**
 * Referência da voz do proprietário.
 *
 * O modelo de locutor transforma cada frase em uma lista de 128 números (a "assinatura"
 * da voz). No cadastro, juntamos várias frases e guardamos só a média desses números,
 * na área privada do app. Não guardamos gravações e não dá para recriar a voz a partir disso.
 *
 * Importante: a voz NÃO é uma senha. Ações sensíveis continuam pedindo confirmação na tela.
 */
object SpeakerProfile {

    const val SAMPLES_NEEDED = 5

    private val samples = ArrayList<FloatArray>()

    val isEnrolled: Boolean get() = NovaSettings.ownerVector.isNotBlank()

    fun startEnrollment() = samples.clear()

    fun enrollmentCount(): Int = samples.size

    /** Adiciona uma amostra do cadastro. Retorna true quando já há amostras suficientes. */
    fun addSample(vec: FloatArray): Boolean {
        samples.add(normalize(vec))
        return samples.size >= SAMPLES_NEEDED
    }

    fun finishEnrollment(): Boolean {
        if (samples.isEmpty()) return false
        val n = samples[0].size
        val mean = FloatArray(n)
        for (s in samples) for (i in 0 until n) mean[i] += s[i]
        NovaSettings.ownerVector = normalize(mean).joinToString(",")
        samples.clear()
        return true
    }

    fun clear() {
        NovaSettings.ownerVector = ""
        samples.clear()
    }

    /** Semelhança (0 a 1, cosseno) entre a voz ouvida e a cadastrada. -1 se não houver cadastro. */
    fun similarity(vec: FloatArray): Float {
        val ref = load() ?: return -1f
        if (ref.size != vec.size) return -1f
        val v = normalize(vec)
        var dot = 0f
        for (i in ref.indices) dot += ref[i] * v[i]
        return dot.coerceIn(0f, 1f)
    }

    fun isOwner(vec: FloatArray?): Boolean? {
        if (vec == null || !isEnrolled) return null
        val s = similarity(vec)
        if (s < 0f) return null
        return s >= NovaSettings.ownerThreshold
    }

    private fun load(): FloatArray? {
        val raw = NovaSettings.ownerVector
        if (raw.isBlank()) return null
        return try {
            raw.split(",").map { it.toFloat() }.toFloatArray()
        } catch (e: Exception) {
            null
        }
    }

    private fun normalize(v: FloatArray): FloatArray {
        var s = 0f
        for (x in v) s += x * x
        val len = sqrt(s)
        if (len < 1e-6f) return v.copyOf()
        return FloatArray(v.size) { v[it] / len }
    }
}
