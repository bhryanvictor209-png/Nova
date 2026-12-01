package com.nova.assistant.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.nova.assistant.core.NovaCore
import com.nova.assistant.settings.NovaSettings
import java.util.Locale

/**
 * Gerenciador de voz.
 * Usa o mecanismo de voz do próprio Android (normalmente "Serviços de fala do Google"),
 * que é gratuito e funciona sem internet quando a voz em português está baixada.
 * Durante a fala, informa ao NovaCore qual palavra está sendo dita, para a boca acompanhar.
 */
object VoiceManager {
    private val PT_BR: Locale = Locale.forLanguageTag("pt-BR")

    private var tts: TextToSpeech? = null
    private val readyListeners = mutableListOf<() -> Unit>()
    private var counter = 0

    @Volatile var isReady = false
        private set

    @Volatile var status: String = "Iniciando o mecanismo de voz…"
        private set

    fun init(context: Context) {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { result -> onInit(result) }
    }

    /** Executa [listener] quando a voz estiver pronta (na thread principal). */
    fun addReadyListener(listener: () -> Unit) {
        NovaCore.runOnMain {
            if (isReady) listener() else readyListeners.add(listener)
        }
    }

    private fun onInit(result: Int) {
        val t = tts
        if (result != TextToSpeech.SUCCESS || t == null) {
            status = "Mecanismo de voz indisponível. Instale \"Serviços de fala do Google\" na Play Store."
            return
        }
        val lang = t.setLanguage(PT_BR)
        status = if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) {
            "A voz em Português (Brasil) não está instalada. Toque em \"Instalar vozes\"."
        } else {
            "Voz pronta."
        }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                NovaCore.lipSync.onStart(utteranceId)
            }

            override fun onDone(utteranceId: String?) {
                NovaCore.lipSync.onEnd(utteranceId)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                NovaCore.lipSync.onEnd(utteranceId)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                NovaCore.lipSync.onEnd(utteranceId)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                NovaCore.lipSync.onEnd(utteranceId)
            }

            // Android 8+: avisa qual trecho do texto está sendo falado agora.
            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                NovaCore.lipSync.onRange(utteranceId, start)
            }
        })
        applyVoice()
        applyRateAndPitch()
        isReady = true
        NovaCore.runOnMain {
            val list = readyListeners.toList()
            readyListeners.clear()
            list.forEach { it() }
        }
    }

    /** Fala o texto. Retorna false se a voz ainda não estiver pronta. */
    fun speak(text: String): Boolean {
        val t = tts
        if (t == null || !isReady || text.isBlank()) return false
        counter += 1
        val id = "nova-$counter"
        NovaCore.lipSync.prepare(id, text, NovaSettings.speechRate)
        return t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS
    }

    fun stop() {
        tts?.stop()
        NovaCore.lipSync.stopAll()
    }

    /** Vozes em português do Brasil instaladas (as offline primeiro). */
    fun portugueseVoices(): List<Voice> {
        val all: Set<Voice>? = try {
            tts?.voices
        } catch (e: Exception) {
            null
        }
        if (all == null) return emptyList()
        return all.filter { v ->
            val loc = v.locale
            val notInstalled = v.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true
            loc.language == "pt" && (loc.country.isEmpty() || loc.country == "BR") && !notInstalled
        }.sortedWith(
            compareBy<Voice> { it.isNetworkConnectionRequired }
                .thenByDescending { it.quality }
                .thenBy { it.name }
        )
    }

    fun selectVoice(name: String?) {
        NovaSettings.voiceName = name
        applyVoice()
    }

    private fun applyVoice() {
        val t = tts ?: return
        val list = portugueseVoices()
        val wanted = NovaSettings.voiceName
        val v = list.firstOrNull { it.name == wanted } ?: list.firstOrNull()
        if (v != null) t.setVoice(v) else t.setLanguage(PT_BR)
    }

    fun applyRateAndPitch() {
        tts?.setSpeechRate(NovaSettings.speechRate)
        tts?.setPitch(NovaSettings.speechPitch)
    }
}
