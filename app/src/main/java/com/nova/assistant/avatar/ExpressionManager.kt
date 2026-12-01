package com.nova.assistant.avatar

import com.nova.assistant.core.NovaCore
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * Gerenciador de expressões.
 * Decide, a cada quadro, como ficam os olhos e a boca: expressão atual,
 * piscadas naturais, três bolinhas de processamento e a boca da fala.
 * As mudanças são suaves (interpoladas), nunca saltos bruscos.
 */
class ExpressionManager {

    private class EyeT(
        val shape: EyeShape,
        val w: Float = 1f,
        val h: Float = 1f,
        val lidCut: Float = 0f,
        val lidAngle: Float = 0f,
        val dy: Float = 0f
    )

    private class ExprT(
        val left: EyeT,
        val right: EyeT,
        val mouth: MouthShape,
        val smile: Float,
        val mouthDx: Float = 0f,
        val mouthTilt: Float = 0f
    )

    private val table: Map<Expression, ExprT> = mapOf(
        Expression.NEUTRAL to ExprT(EyeT(EyeShape.OVAL), EyeT(EyeShape.OVAL), MouthShape.CLOSED, 0.025f),
        Expression.HAPPY to ExprT(EyeT(EyeShape.HAPPY), EyeT(EyeShape.HAPPY), MouthShape.HALF, 0.03f),
        Expression.EXCITED to ExprT(EyeT(EyeShape.CHEVRON), EyeT(EyeShape.CHEVRON), MouthShape.HALF, 0.03f),
        Expression.SURPRISED to ExprT(
            EyeT(EyeShape.OVAL, 1.15f, 1.15f, dy = -0.03f),
            EyeT(EyeShape.OVAL, 1.15f, 1.15f, dy = -0.03f),
            MouthShape.ROUND, 0f
        ),
        Expression.FOCUSED to ExprT(
            EyeT(EyeShape.OVAL, 0.95f, 0.72f, 0.30f, -12f),
            EyeT(EyeShape.OVAL, 0.95f, 0.72f, 0.30f, -12f),
            MouthShape.CLOSED, 0f
        ),
        Expression.SAD to ExprT(
            EyeT(EyeShape.OVAL, 1f, 0.9f, 0.34f, 16f, 0.04f),
            EyeT(EyeShape.OVAL, 1f, 0.9f, 0.34f, 16f, 0.04f),
            MouthShape.CLOSED, -0.045f
        ),
        Expression.DOUBT to ExprT(
            EyeT(EyeShape.OVAL),
            EyeT(EyeShape.OVAL, 0.95f, 0.62f, 0.26f, -8f, -0.05f),
            MouthShape.CLOSED, -0.01f, 0.06f, -7f
        ),
        Expression.SATISFIED to ExprT(
            EyeT(EyeShape.HAPPY, 0.95f, 0.72f),
            EyeT(EyeShape.HAPPY, 0.95f, 0.72f),
            MouthShape.CLOSED, 0.06f
        ),
        Expression.RESTING to ExprT(EyeT(EyeShape.CLOSED), EyeT(EyeShape.CLOSED), MouthShape.CLOSED, 0.02f)
    )

    private val neutralEye = EyeT(EyeShape.OVAL)
    private val closedEye = EyeT(EyeShape.CLOSED)

    // largura, altura de cima, altura de baixo (em raios da esfera)
    private val mouthParams: Map<MouthShape, FloatArray> = mapOf(
        MouthShape.CLOSED to floatArrayOf(0.24f, 0f, 0f),
        MouthShape.HALF to floatArrayOf(0.21f, 0.005f, 0.10f),
        MouthShape.OPEN to floatArrayOf(0.25f, 0.02f, 0.17f),
        MouthShape.ROUND to floatArrayOf(0.14f, 0.07f, 0.07f)
    )

    private val rnd = Random(System.nanoTime())
    private var nextBlinkAt = 0L
    private var blinkStart = -1L

    /** Pisca agora (usado nos testes). */
    fun blinkNow(now: Long) {
        blinkStart = now
    }

    fun update(now: Long, dtMs: Float, f: FaceFrame) {
        val expr = table[NovaCore.currentExpression(now)] ?: table.getValue(Expression.NEUTRAL)
        val mode = NovaCore.eyeMode

        var leftT = expr.left
        var rightT = expr.right
        when (mode) {
            EyeMode.OPEN -> {
                if (leftT.shape != EyeShape.OVAL) leftT = neutralEye
                if (rightT.shape != EyeShape.OVAL) rightT = neutralEye
            }
            EyeMode.CLOSED -> { leftT = closedEye; rightT = closedEye }
            else -> Unit
        }

        val kEye = 1f - exp(-dtMs / 110f)
        updateEye(f.left, leftT, dtMs, kEye)
        updateEye(f.right, rightT, dtMs, kEye)

        // ---- três bolinhas de processamento ----
        val dotsOn = mode == EyeMode.PROCESSING || (mode == EyeMode.AUTO && NovaCore.processing)
        val kDots = 1f - exp(-dtMs / 120f)
        f.dotsAlpha += ((if (dotsOn) 1f else 0f) - f.dotsAlpha) * kDots
        val ts = now / 1000.0
        for (i in 0..2) {
            val period = 1.05
            var x = (ts - i * 0.22) % period
            if (x < 0) x += period
            val pulse = if (x < 0.45) sin(PI * x / 0.45) else 0.0
            f.dotLevels[i] = pulse.toFloat()
        }

        // ---- piscar natural ----
        val speaking = NovaCore.isSpeaking
        if (nextBlinkAt == 0L) nextBlinkAt = now + rnd.nextLong(1500L, 4000L)
        val canBlink = f.left.shape == EyeShape.OVAL && f.right.shape == EyeShape.OVAL &&
            f.left.blend >= 1f && f.dotsAlpha < 0.5f
        if (blinkStart < 0L && now >= nextBlinkAt) {
            if (canBlink) blinkStart = now
            nextBlinkAt = if (rnd.nextFloat() < 0.12f) {
                now + 320L // piscada dupla de vez em quando
            } else if (speaking) {
                now + rnd.nextLong(4500L, 9000L) // falando: pisca menos
            } else {
                now + rnd.nextLong(2200L, 6000L)
            }
        }
        f.openness = if (blinkStart >= 0L) {
            val bt = now - blinkStart
            when {
                bt < 70L -> 1f - bt / 70f * 0.92f
                bt < 110L -> 0.08f
                bt < 200L -> 0.08f + (bt - 110L) / 90f * 0.92f
                else -> { blinkStart = -1L; 1f }
            }
        } else 1f

        // ---- boca ----
        val spoken = NovaCore.lipSync.mouthAt(now)
        val shape = spoken ?: NovaCore.mouthOverride ?: expr.mouth
        val mp = mouthParams.getValue(shape)
        val kMouth = 1f - exp(-dtMs / (if (spoken != null) 55f else 120f))
        f.mouthW += (mp[0] - f.mouthW) * kMouth
        f.mouthTop += (mp[1] - f.mouthTop) * kMouth
        f.mouthBottom += (mp[2] - f.mouthBottom) * kMouth
        val smileTarget = if (spoken != null) expr.smile * 0.5f else expr.smile
        val kFace = 1f - exp(-dtMs / 140f)
        f.mouthSmile += (smileTarget - f.mouthSmile) * kFace
        f.mouthDx += (expr.mouthDx - f.mouthDx) * kFace
        f.mouthTilt += (expr.mouthTilt - f.mouthTilt) * kFace
    }

    private fun updateEye(e: EyeFrame, t: EyeT, dtMs: Float, k: Float) {
        if (t.shape != e.shape) {
            e.prevShape = e.shape
            e.shape = t.shape
            e.blend = 0f
        }
        e.blend = min(1f, e.blend + dtMs / 160f)
        e.w += (t.w - e.w) * k
        e.h += (t.h - e.h) * k
        e.lidCut += (t.lidCut - e.lidCut) * k
        e.lidAngle += (t.lidAngle - e.lidAngle) * k
        e.dy += (t.dy - e.dy) * k
    }
}
