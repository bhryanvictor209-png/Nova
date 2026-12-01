package com.nova.assistant.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.nova.assistant.control.AppResolver
import com.nova.assistant.core.NovaCore
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.SpeakerModel
import kotlin.math.max

/**
 * Ouvido da NOVA: escuta o microfone o tempo todo (enquanto a NOVA está ativa),
 * reconhece a fala em português SEM internet (biblioteca Vosk) e procura a palavra "NOVA".
 *
 *  - "NOVA, entre no TikTok"  -> chama onCommand("entre no tiktok")
 *  - "NOVA" (e uma pausa)     -> a NOVA aparece e a próxima frase vira o comando
 *
 * Também calcula a "assinatura" da voz de cada frase (para reconhecer o proprietário).
 * Enquanto a NOVA fala, o ouvido ignora o som para não escutar a si mesma.
 */
class WakeListener(
    private val context: Context,
    private val listener: Listener
) {
    interface Listener {
        /** [expectingCommand] = disse só "NOVA" e a próxima frase será o comando. */
        fun onWake(expectingCommand: Boolean)
        fun onCommand(text: String, voice: FloatArray?)
        fun onHeard(text: String, voice: FloatArray?)
        fun onStatus(status: String)
    }

    companion object {
        const val SAMPLE_RATE = 16000
        private val WAKE_WORDS = setOf("nova")
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var thread: Thread? = null

    val isRunning: Boolean get() = running

    fun start() {
        if (running) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            post { listener.onStatus("Sem permissão de microfone") }
            return
        }
        running = true
        thread = Thread({ loop() }, "nova-ouvido").also { it.start() }
    }

    fun stop() {
        running = false
        thread = null
    }

    private fun post(block: () -> Unit) = main.post(block)

    private fun loop() {
        post { listener.onStatus("Preparando o reconhecimento de voz…") }
        val modelDir = ModelStore.ensure(context, "model-pt")
        if (modelDir == null) {
            running = false
            post { listener.onStatus("Modelo de voz não encontrado no app") }
            return
        }
        val spkDir = ModelStore.ensure(context, "model-spk")

        var model: Model? = null
        var spk: SpeakerModel? = null
        var rec: Recognizer? = null
        var audio: AudioRecord? = null
        try {
            model = Model(modelDir.absolutePath)
            spk = try { if (spkDir != null) SpeakerModel(spkDir.absolutePath) else null } catch (e: Exception) { null }
            rec = if (spk != null) Recognizer(model, SAMPLE_RATE.toFloat(), spk) else Recognizer(model, SAMPLE_RATE.toFloat())

            val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            audio = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, 16384)
            )
            if (audio.state != AudioRecord.STATE_INITIALIZED) {
                post { listener.onStatus("Não consegui abrir o microfone") }
                return
            }
            audio.startRecording()
            post { listener.onStatus("Ouvindo \"NOVA\"") }

            val buf = ByteArray(4096)
            var awaitingUntil = 0L
            var wakeShown = false
            var mutedUntil = 0L
            while (running) {
                val n = audio.read(buf, 0, buf.size)
                if (n <= 0) continue
                val now = SystemClock.uptimeMillis()
                if (NovaCore.isSpeaking) {
                    mutedUntil = now + 600L
                    continue
                }
                if (now < mutedUntil) {
                    if (now + 50L >= mutedUntil) rec.reset()
                    continue
                }
                if (rec.acceptWaveForm(buf, n)) {
                    val json = JSONObject(rec.result)
                    val text = json.optString("text", "")
                    val vec = json.optJSONArray("spk")?.let { arr -> FloatArray(arr.length()) { arr.optDouble(it).toFloat() } }
                    wakeShown = false
                    if (text.isBlank()) continue
                    val words = AppResolver.norm(text).split(" ").filter { it.isNotBlank() }
                    post { listener.onHeard(text, vec) }
                    val idx = words.indexOfFirst { it in WAKE_WORDS }
                    if (idx >= 0) {
                        val command = words.drop(idx + 1).joinToString(" ")
                        if (command.isBlank()) {
                            awaitingUntil = now + 8000L
                            post { listener.onWake(true) }
                        } else {
                            awaitingUntil = 0L
                            post { listener.onCommand(command, vec) }
                        }
                    } else if (now < awaitingUntil) {
                        awaitingUntil = 0L
                        val command = words.joinToString(" ")
                        post { listener.onCommand(command, vec) }
                    }
                } else if (!wakeShown) {
                    val partial = JSONObject(rec.partialResult).optString("partial", "")
                    if (partial.isNotBlank() && AppResolver.norm(partial).split(" ").any { it in WAKE_WORDS }) {
                        wakeShown = true
                        post { listener.onWake(false) }
                    }
                }
            }
        } catch (e: Throwable) {
            post { listener.onStatus("Erro no reconhecimento de voz: ${e.message ?: e.javaClass.simpleName}") }
        } finally {
            running = false
            try { audio?.stop() } catch (e: Exception) {}
            try { audio?.release() } catch (e: Exception) {}
            try { rec?.close() } catch (e: Exception) {}
            try { spk?.close() } catch (e: Exception) {}
            try { model?.close() } catch (e: Exception) {}
            post { listener.onStatus("Escuta desligada") }
        }
    }
}
