package com.nova.assistant.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Ouve UMA frase com o reconhecimento de voz do próprio Android (normalmente o do Google),
 * que entende muito melhor nomes e frases longas. Usado logo depois de você chamar "NOVA".
 * Se não estiver disponível no aparelho, a NOVA continua usando o reconhecimento offline.
 */
class SpeechInput(private val context: Context) {

    private val main = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    val isAvailable: Boolean
        get() = try { SpeechRecognizer.isRecognitionAvailable(context) } catch (e: Exception) { false }

    val isListening: Boolean get() = recognizer != null

    /** Ouve uma frase. [onResult] recebe o texto (ou null se não entendeu) na thread principal. */
    fun listen(onResult: (String?) -> Unit) {
        cancel()
        val r = try { SpeechRecognizer.createSpeechRecognizer(context) } catch (e: Exception) { null }
        if (r == null) { onResult(null); return }
        recognizer = r
        var done = false
        val finish: (String?) -> Unit = { text ->
            if (!done) {
                done = true
                try { r.destroy() } catch (e: Exception) {}
                if (recognizer === r) recognizer = null
                onResult(text)
            }
        }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) = finish(null)
            override fun onResults(results: Bundle?) {
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                finish(list?.firstOrNull()?.takeIf { it.isNotBlank() })
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            finish(null)
            return
        }
        // Segurança: se nada acontecer em 12 segundos, encerra.
        main.postDelayed({
            if (!done) {
                try { r.cancel() } catch (e: Exception) {}
                finish(null)
            }
        }, 12_000L)
    }

    fun cancel() {
        val r = recognizer ?: return
        recognizer = null
        try { r.cancel() } catch (e: Exception) {}
        try { r.destroy() } catch (e: Exception) {}
    }
}
