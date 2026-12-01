package com.nova.assistant.avatar

import android.content.Context
import android.graphics.Canvas
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.nova.assistant.core.NovaCore
import com.nova.assistant.settings.NovaSettings
import kotlin.math.min

/**
 * A NOVA na tela. Esta View só desenha e anima; não sabe nada sobre comandos
 * ou controle do Android. O fundo é sempre transparente.
 *
 * Tamanho: a esfera ocupa cerca de 1/1,7 da largura da View. A sobra é usada
 * pelo brilho, pelos módulos laterais e pelos movimentos de flutuação.
 */
class NovaAvatarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        /** Lado da View dividido por este valor = raio da esfera. */
        const val SIZE_FACTOR = 3.4f
    }

    val animations = AnimationManager()
    private val expressions = ExpressionManager()
    private val renderer = AvatarRenderer()
    private val pose = Pose()
    private val face = FaceFrame()
    private var lastFrame = 0L

    /** Opacidade do casco (o rosto não muda). */
    var bodyOpacity = 1f

    /** Quem usa a View decide o que fazer com toques (arrastar, abrir app...). */
    var touchHandler: ((MotionEvent) -> Boolean)? = null

    init {
        // Antes do Android 9, o brilho desfocado só funciona com desenho por software.
        if (Build.VERSION.SDK_INT < 28) setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    /** Raio da esfera em pixels. */
    val sphereRadius: Float
        get() = min(width, height) / SIZE_FACTOR

    fun play(m: Motion) {
        animations.play(m, SystemClock.uptimeMillis())
        postInvalidateOnAnimation()
    }

    fun lookToward(dx: Float, dy: Float, holdMs: Long = 1500L) {
        animations.lookToward(dx, dy, SystemClock.uptimeMillis() + holdMs)
    }

    /** Velocidade do voo em raios da esfera por segundo (inclina o corpo). */
    fun setFlightVelocity(vx: Float, vy: Float) {
        animations.flightVx = vx
        animations.flightVy = vy
    }

    fun setTapDirection(dx: Float, dy: Float) = animations.setTapDirection(dx, dy)

    fun blink() = expressions.blinkNow(SystemClock.uptimeMillis())

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        NovaCore.attach(this)
        lastFrame = 0L
        postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        NovaCore.detach(this)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            lastFrame = 0L
            postInvalidateOnAnimation()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 16f else (now - lastFrame).coerceIn(1L, 100L).toFloat()
        lastFrame = now

        animations.update(now, dt, pose, NovaCore.baseMode())
        expressions.update(now, dt, face)
        renderer.draw(
            canvas, width / 2f, height / 2f, sphereRadius,
            pose, face, bodyOpacity, NovaSettings.glowLevel
        )
        // Próximo quadro (sincronizado com a tela, até 60 por segundo).
        if (isAttachedToWindow && windowVisibility == VISIBLE) postInvalidateOnAnimation()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            lastFrame = 0L
            postInvalidateOnAnimation()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val onTouch = touchHandler ?: return super.onTouchEvent(event)
        return onTouch(event)
    }
}
