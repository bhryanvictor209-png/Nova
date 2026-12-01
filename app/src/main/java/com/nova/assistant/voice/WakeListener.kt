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
        /** [onlyIfClear] = o nome "NOVA" foi ouvido só pelo detector; execute apenas comandos claros. */
        fun onCommand(text: String, voice: FloatArray?, onlyIfClear: Boolean)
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

    /** Pausado = solta o microfone (para o reconhecimento do Google poder ouvir). */
    @Volatile var paused = false

    /** Assinatura da voz da última frase ouvida (para conferir o proprietário). */
    @Volatile var lastVoice: FloatArray? = null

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
        var wakeRec: Recognizer? = null
        var audio: AudioRecord? = null
        try {
            model = Model(modelDir.absolutePath)
            spk = try { if (spkDir != null) SpeakerModel(spkDir.absolutePath) else null } catch (e: Exception) { null }
            rec = if (spk != null) Recognizer(model, SAMPLE_RATE.toFloat(), spk) else Recognizer(model, SAMPLE_RATE.toFloat())
            // Segundo reconhecedor, só com a palavra "nova": bem mais sensível para perceber o chamado.
            wakeRec = try { Recognizer(model, SAMPLE_RATE.toFloat(), "[\"nova\", \"[unk]\"]") } catch (e: Exception) { null }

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
            var wakeHeardAt = 0L
            var needReset = false
            var mutedUntil = 0L
            while (running) {
                if (paused) {
                    if (audio.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        try { audio.stop() } catch (e: Exception) {}
                    }
                    Thread.sleep(80)
                    continue
                }
                if (audio.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    audio.startRecording()
                    rec.reset()
                    wakeRec?.reset()
                    awaitingUntil = 0L
                    wakeShown = false
                    wakeHeardAt = 0L
                    mutedUntil = SystemClock.uptimeMillis() + 300L
                }
                val n = audio.read(buf, 0, buf.size)
                if (n <= 0) continue
                val now = SystemClock.uptimeMillis()
                // Enquanto a NOVA fala (e um instante depois), não escuta, para não ouvir a si mesma.
                if (NovaCore.isSpeaking) {
                    mutedUntil = now + 600L
                    needReset = true
                    if (awaitingUntil > 0L) awaitingUntil = now + 9000L
                    continue
                }
                if (now < mutedUntil) continue
                if (needReset) {
                    needReset = false
                    rec.reset()
                    wakeRec?.reset()
                }

                // Detector da palavra "nova".
                val w = wakeRec
                if (w != null) {
                    val wFinal = w.acceptWaveForm(buf, n)
                    val wText = JSONObject(if (wFinal) w.result else w.partialResult).let { it.optString("text", it.optString("partial", "")) }
                    if (wText.split(" ").any { it == "nova" }) {
                        if (wakeHeardAt < now - 3000L) wakeHeardAt = now
                        if (!wakeShown) {
                            wakeShown = true
                            post { listener.onWake(false) }
                        }
                    }
                }

                if (rec.acceptWaveForm(buf, n)) {
                    val json = JSONObject(rec.result)
                    val text = json.optString("text", "")
                    val vec = json.optJSONArray("spk")?.let { arr -> FloatArray(arr.length()) { arr.optDouble(it).toFloat() } }
                    if (vec != null) lastVoice = vec
                    wakeShown = false
                    val heardWake = now - wakeHeardAt < 4000L
                    wakeHeardAt = 0L
                    if (text.isBlank()) {
                        if (heardWake) {
                            awaitingUntil = now + 9000L
                            post { listener.onWake(true) }
                        }
                        continue
                    }
                    val words = AppResolver.norm(text).split(" ").filter { it.isNotBlank() }
                    post { listener.onHeard(text, vec) }
                    val idx = words.indexOfFirst { it in WAKE_WORDS }
                    when {
                        idx >= 0 -> {
                            val command = words.drop(idx + 1).joinToString(" ")
                            if (command.isBlank()) {
                                awaitingUntil = now + 9000L
                                post { listener.onWake(true) }
                            } else {
                                awaitingUntil = 0L
                                post { listener.onCommand(command, vec, false) }
                            }
                        }
                        now < awaitingUntil -> {
                            awaitingUntil = 0L
                            val command = words.joinToString(" ")
                            post { listener.onCommand(command, vec, false) }
                        }
                        heardWake -> {
                            // O detector ouviu "NOVA", mas a frase saiu um pouco diferente: só comandos claros.
                            val full = words.joinToString(" ")
                            if (words.size <= 1) {
                                awaitingUntil = now + 9000L
                                post { listener.onWake(true) }
                            } else {
                                post { listener.onCommand(full, vec, true) }
                            }
                        }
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
            try { wakeRec?.close() } catch (e: Exception) {}
            try { spk?.close() } catch (e: Exception) {}
            try { model?.close() } catch (e: Exception) {}
            post { listener.onStatus("Escuta desligada") }
        }
    }
}
