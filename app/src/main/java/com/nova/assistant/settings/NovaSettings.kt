package com.nova.assistant.settings

import android.content.Context
import android.content.SharedPreferences

/**
 * Configurações da NOVA, salvas no próprio aparelho (SharedPreferences).
 * Os valores ficam em memória para leitura rápida a cada quadro da animação.
 */
object NovaSettings {
    private var prefs: SharedPreferences? = null

    /** Diâmetro aproximado da esfera flutuante, em dp. */
    var avatarSizeDp: Int = 130
        set(value) {
            val v = value.coerceIn(80, 280)
            field = v
            save { putInt("avatar_size_dp", v) }
        }

    /** Opacidade do corpo (casco e módulos). O rosto continua sempre nítido. */
    var bodyOpacity: Float = 1f
        set(value) {
            val v = value.coerceIn(0.3f, 1f)
            field = v
            save { putFloat("body_opacity", v) }
        }

    /** Intensidade do brilho (olhos, boca e luzes). */
    var glowLevel: Float = 0.85f
        set(value) {
            val v = value.coerceIn(0.3f, 1f)
            field = v
            save { putFloat("glow_level", v) }
        }

    /** Última posição da janela flutuante (canto superior esquerdo). -1 = posição padrão. */
    var overlayX: Int = -1
        set(value) {
            field = value
            save { putInt("overlay_x", value) }
        }

    var overlayY: Int = -1
        set(value) {
            field = value
            save { putInt("overlay_y", value) }
        }

    /** Nome da voz escolhida no mecanismo de voz (null = automática). */
    var voiceName: String? = null
        set(value) {
            field = value
            save { putString("voice_name", value) }
        }

    var speechRate: Float = 0.92f
        set(value) {
            val v = value.coerceIn(0.5f, 2f)
            field = v
            save { putFloat("speech_rate", v) }
        }

    var speechPitch: Float = 1.0f
        set(value) {
            val v = value.coerceIn(0.5f, 2f)
            field = v
            save { putFloat("speech_pitch", v) }
        }

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences("nova_settings", Context.MODE_PRIVATE)
        // Com prefs nulo, os setters abaixo só carregam os valores, sem gravar de novo.
        prefs = null
        avatarSizeDp = p.getInt("avatar_size_dp", 130)
        bodyOpacity = p.getFloat("body_opacity", 1f)
        glowLevel = p.getFloat("glow_level", 0.85f)
        overlayX = p.getInt("overlay_x", -1)
        overlayY = p.getInt("overlay_y", -1)
        voiceName = p.getString("voice_name", null)
        speechRate = p.getFloat("speech_rate", 0.92f)
        speechPitch = p.getFloat("speech_pitch", 1.0f)
        prefs = p
        // Versão 0.1.1: voz mais suave (um pouco mais lenta e com tom natural).
        if (p.getInt("voice_defaults_version", 1) < 2) {
            speechRate = 0.92f
            speechPitch = 1.0f
            p.edit().putInt("voice_defaults_version", 2).apply()
        }
    }

    private fun save(block: SharedPreferences.Editor.() -> Unit) {
        val p = prefs ?: return
        val editor = p.edit()
        editor.block()
        editor.apply()
    }
}
