package com.nova.assistant.avatar

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.PointF
import android.graphics.RectF
import android.os.SystemClock
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Faz a NOVA voar de um ponto a outro em curva suave, virando o rosto para o
 * destino antes de partir, inclinando o corpo durante o voo e desacelerando na chegada.
 *
 * Não sabe ONDE a NOVA está desenhada: quem usa fornece um [Mover]
 * (janela flutuante ou a prévia dentro do app). Assim o mesmo voo serve para os dois.
 */
class FlightController(private val mover: Mover, private val avatar: NovaAvatarView) {

    interface Mover {
        /** Centro atual da NOVA, em pixels, no sistema de coordenadas da área. */
        fun getCenter(out: PointF)
        fun moveCenterTo(x: Float, y: Float)
        /** Raio visível aproximado (esfera + módulos), em pixels. */
        fun avatarRadius(): Float
        /** Área onde a NOVA pode voar. */
        fun getArea(out: RectF)
    }

    enum class Style { SMOOTH, ACCELERATE, DECELERATE }

    private var animator: ValueAnimator? = null

    val isFlying: Boolean get() = animator?.isRunning == true

    fun flyTo(targetX: Float, targetY: Float, style: Style = Style.SMOOTH, onArrive: (() -> Unit)? = null) {
        cancel()
        val start = PointF()
        mover.getCenter(start)
        val area = RectF()
        mover.getArea(area)
        val r = mover.avatarRadius()
        val tx = clampSafe(targetX, area.left + r * 0.5f, area.right - r * 0.5f)
        val ty = clampSafe(targetY, area.top + r * 0.5f, area.bottom - r * 0.5f)
        val dx = tx - start.x
        val dy = ty - start.y
        val dist = hypot(dx, dy)
        if (dist < 3f) {
            onArrive?.invoke()
            return
        }
        val sphereR = max(1f, r / 1.25f)

        // Ponto de controle da curva: o trajeto faz um arco para cima, como um voo.
        var nx = -dy / dist
        var ny = dx / dist
        if (ny > 0f) { nx = -nx; ny = -ny }
        val bend = min(dist * 0.18f, sphereR * 3f)
        val cx = (start.x + tx) / 2f + nx * bend
        val cy = (start.y + ty) / 2f + ny * bend

        val diag = max(1f, hypot(area.width(), area.height()))
        val duration = (480f + 1100f * dist / diag).toLong().coerceIn(450L, 1600L)

        // Primeiro vira o rosto para o destino...
        avatar.lookToward(dx, dy, 400L + duration)

        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = duration
        anim.startDelay = 200L
        anim.interpolator = when (style) {
            Style.SMOOTH -> AccelerateDecelerateInterpolator()
            Style.ACCELERATE -> AccelerateInterpolator(1.7f)
            Style.DECELERATE -> DecelerateInterpolator(1.9f)
        }
        var lastX = start.x
        var lastY = start.y
        var lastT = 0L
        anim.addUpdateListener { a ->
            val t = a.animatedValue as Float
            val it1 = 1f - t
            val x = it1 * it1 * start.x + 2f * it1 * t * cx + t * t * tx
            val y = it1 * it1 * start.y + 2f * it1 * t * cy + t * t * ty
            mover.moveCenterTo(x, y)
            val now = SystemClock.uptimeMillis()
            if (lastT != 0L) {
                val dtMs = max(1L, now - lastT).toFloat()
                avatar.setFlightVelocity(
                    (x - lastX) / dtMs * 1000f / sphereR,
                    (y - lastY) / dtMs * 1000f / sphereR
                )
            }
            lastX = x
            lastY = y
            lastT = now
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false

            override fun onAnimationCancel(animation: Animator) {
                cancelled = true
            }

            override fun onAnimationEnd(animation: Animator) {
                avatar.setFlightVelocity(0f, 0f)
                if (animator === animation) animator = null
                if (!cancelled) onArrive?.invoke()
            }
        })
        animator = anim
        anim.start()
    }

    /**
     * Voa até perto de um elemento (ícone, botão...), sem cobri-lo:
     * para acima dele; se não houver espaço, abaixo; senão, ao lado.
     * Ao chegar, olha para o elemento e chama [onArrive] com a direção do toque.
     */
    fun approachElement(
        element: RectF,
        style: Style = Style.SMOOTH,
        onArrive: (dirX: Float, dirY: Float) -> Unit
    ) {
        val area = RectF()
        mover.getArea(area)
        val r = mover.avatarRadius()
        val gap = r * 0.15f
        var x = element.centerX()
        var y = element.top - r - gap
        if (y - r < area.top) y = element.bottom + r + gap
        if (y + r > area.bottom) {
            y = element.centerY()
            x = if (element.centerX() > area.centerX()) element.left - r - gap else element.right + r + gap
        }
        x = clampSafe(x, area.left + r, area.right - r)
        y = clampSafe(y, area.top + r, area.bottom - r)
        flyTo(x, y, style) {
            val c = PointF()
            mover.getCenter(c)
            val dirX = element.centerX() - c.x
            val dirY = element.centerY() - c.y
            avatar.lookToward(dirX, dirY, 1800L)
            onArrive(dirX, dirY)
        }
    }

    fun cancel() {
        val a = animator
        animator = null
        a?.cancel()
        avatar.setFlightVelocity(0f, 0f)
    }

    private fun clampSafe(v: Float, lo: Float, hi: Float): Float =
        if (lo > hi) (lo + hi) / 2f else v.coerceIn(lo, hi)
}
