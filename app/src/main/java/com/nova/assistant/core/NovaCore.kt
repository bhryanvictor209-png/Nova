package com.nova.assistant.core

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.nova.assistant.avatar.Expression
import com.nova.assistant.avatar.EyeMode
import com.nova.assistant.avatar.LipSyncPlayer
import com.nova.assistant.avatar.MouthShape
import com.nova.assistant.avatar.Motion
import com.nova.assistant.avatar.NovaAvatarView

/**
 * Controlador central do avatar.
 *
 * Guarda o estado "da NOVA" (expressão, olhos, boca, processamento, fala) e o
 * repassa para todos os avatares visíveis (o da tela do app e o flutuante).
 * Os módulos de voz, comandos e controle do Android falam SOMENTE com esta classe;
 * nunca desenham nada diretamente. Assim o sistema visual fica separado do resto.
 */
object NovaCore {
    private val main = Handler(Looper.getMainLooper())
    private val views = mutableListOf<NovaAvatarView>()

    @Volatile var expression: Expression = Expression.NEUTRAL
        private set
    @Volatile var eyeMode: EyeMode = EyeMode.AUTO
    @Volatile var mouthOverride: MouthShape? = null
    @Volatile var processing: Boolean = false
        private set
    @Volatile var waiting: Boolean = false
    /** Força uma animação contínua (usado pelos testes). null = automático. */
    @Volatile var baseOverride: Motion? = null

    @Volatile private var flash: Expression? = null
    @Volatile private var flashUntil = 0L

    /** Sincronização da boca com a voz. */
    val lipSync = LipSyncPlayer()

    val isSpeaking: Boolean get() = lipSync.isActive

    // ---------- avatares visíveis ----------

    fun attach(view: NovaAvatarView) {
        if (!views.contains(view)) views.add(view)
    }

    fun detach(view: NovaAvatarView) {
        views.remove(view)
    }

    // ---------- estado do rosto ----------

    fun setExpression(e: Expression) {
        expression = e
    }

    /** Mostra uma expressão por alguns instantes e depois volta à expressão atual. */
    fun flashExpression(e: Expression, durationMs: Long) {
        flash = e
        flashUntil = SystemClock.uptimeMillis() + durationMs
    }

    fun currentExpression(now: Long): Expression {
        val f = flash
        return if (f != null && now < flashUntil) f else expression
    }

    fun setProcessing(on: Boolean) {
        processing = on
    }

    /** Animação contínua que o corpo deve fazer agora. */
    fun baseMode(): Motion = baseOverride ?: when {
        processing -> Motion.PROCESSING
        lipSync.isActive -> Motion.SPEAKING
        waiting -> Motion.WAITING
        else -> Motion.IDLE
    }

    // ---------- animações ----------

    /**
     * Toca uma animação. Se [only] for informado, só aquele avatar se mexe;
     * caso contrário, todos os avatares visíveis reagem.
     */
    fun play(motion: Motion, only: NovaAvatarView? = null) {
        runOnMain {
            if (only != null) only.play(motion) else views.toList().forEach { it.play(motion) }
            when (motion) {
                Motion.ATTENTION -> flashExpression(Expression.SURPRISED, 800)
                Motion.CELEBRATE -> flashExpression(Expression.EXCITED, 1500)
                Motion.ERROR -> flashExpression(Expression.SAD, 1500)
                Motion.APPROACH -> flashExpression(Expression.HAPPY, 1500)
                Motion.TAP -> flashExpression(Expression.FOCUSED, 600)
                else -> Unit
            }
        }
    }

    fun blinkAll() {
        runOnMain { views.toList().forEach { it.blink() } }
    }

    fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }
}
