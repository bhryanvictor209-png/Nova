package com.nova.assistant.settings

import android.content.Context
import android.content.SharedPreferences

/**
 * Configurações da NOVA, salvas no próprio aparelho (SharedPreferences, área privada do app).
 * Os valores usados a cada quadro da animação ficam em memória; os demais são lidos na hora.
 */
object NovaSettings {
    private var prefs: SharedPreferences? = null
    private lateinit var store: SharedPreferences

    // ------------------------------------------------------------ aparência (em memória)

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

    // ------------------------------------------------------------ voz (fala)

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

    // ------------------------------------------------------------ escuta e voz do proprietário

    /** Ouvir a palavra "NOVA" enquanto a NOVA flutuante estiver ativa. */
    var listenEnabled: Boolean
        get() = store.getBoolean("listen_enabled", true)
        set(v) = store.edit().putBoolean("listen_enabled", v).apply()

    /** Só aceitar comandos pessoais da voz cadastrada. */
    var ownerOnly: Boolean
        get() = store.getBoolean("owner_only", false)
        set(v) = store.edit().putBoolean("owner_only", v).apply()

    /** Semelhança mínima (0..1) para considerar que é a voz do proprietário. */
    var ownerThreshold: Float
        get() = store.getFloat("owner_threshold", 0.45f)
        set(v) = store.edit().putFloat("owner_threshold", v.coerceIn(0.2f, 0.95f)).apply()

    /** Referência da voz do proprietário (números, não é gravação). Vazio = sem cadastro. */
    var ownerVector: String
        get() = store.getString("owner_vector", "") ?: ""
        set(v) = store.edit().putString("owner_vector", v).apply()

    // ------------------------------------------------------------ personalidade e autonomia

    var userName: String
        get() = store.getString("user_name", "") ?: ""
        set(v) = store.edit().putString("user_name", v.trim()).apply()

    /** "amigavel", "formal" ou "divertida". */
    var style: String
        get() = store.getString("style", "amigavel") ?: "amigavel"
        set(v) = store.edit().putString("style", v).apply()

    /** Instruções livres do proprietário para a personalidade da NOVA. */
    var customInstructions: String
        get() = store.getString("custom_instructions", "") ?: ""
        set(v) = store.edit().putString("custom_instructions", v).apply()

    var confirmBeforeOpen: Boolean
        get() = store.getBoolean("confirm_open", false)
        set(v) = store.edit().putBoolean("confirm_open", v).apply()

    var permOpenApps: Boolean
        get() = store.getBoolean("perm_open_apps", true)
        set(v) = store.edit().putBoolean("perm_open_apps", v).apply()

    var permImages: Boolean
        get() = store.getBoolean("perm_images", true)
        set(v) = store.edit().putBoolean("perm_images", v).apply()

    var permChat: Boolean
        get() = store.getBoolean("perm_chat", true)
        set(v) = store.edit().putBoolean("perm_chat", v).apply()

    // ------------------------------------------------------------ conversa com IA

    /** Chave do Gemini (opcional). Vazia = usa o serviço gratuito sem chave. */
    var geminiKey: String
        get() = store.getString("gemini_key", "") ?: ""
        set(v) = store.edit().putString("gemini_key", v.trim()).apply()

    var geminiModel: String
        get() = store.getString("gemini_model", "gemini-flash-latest") ?: "gemini-flash-latest"
        set(v) = store.edit().putString("gemini_model", v.trim().ifEmpty { "gemini-flash-latest" }).apply()

    // ------------------------------------------------------------ modo ocupado

    var busyEnabled: Boolean
        get() = store.getBoolean("busy_enabled", false)
        set(v) = store.edit().putBoolean("busy_enabled", v).apply()

    var busyMessage: String
        get() = store.getString("busy_message", "Oi! Aqui é a NOVA, assistente pessoal. No momento não é possível atender. Retornaremos assim que possível.")
            ?: ""
        set(v) = store.edit().putString("busy_message", v).apply()

    /** Ligações recusadas no modo ocupado, uma por linha: "hora|número". */
    var missedCalls: String
        get() = store.getString("missed_calls", "") ?: ""
        set(v) = store.edit().putString("missed_calls", v).apply()

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences("nova_settings", Context.MODE_PRIVATE)
        store = p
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
