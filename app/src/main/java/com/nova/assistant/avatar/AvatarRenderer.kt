package com.nova.assistant.avatar

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Desenha a NOVA em 3D.
 *
 * A esfera tem um sistema de eixos próprio (direita, baixo, frente) que gira com
 * yaw/pitch/roll. Tela facial, faixas de luz, olhos, boca e módulos laterais são
 * pontos sobre a esfera, projetados na tela. Por isso o rosto "vira" de verdade
 * quando a NOVA olha para um lado, e os módulos laterais vão para trás.
 * A luz e os reflexos ficam fixos (luz vindo de cima à esquerda).
 *
 * Unidades: R = raio da esfera em pixels. Tamanhos abaixo são frações de R.
 */
class AvatarRenderer {

    companion object {
        const val EYE_X = 0.40f
        const val EYE_Y = -0.06f
        const val EYE_W = 0.26f
        const val EYE_H = 0.42f
        const val MOUTH_Y = 0.36f
        const val GLASS_THETA = 0.93f      // tamanho da tela facial (ângulo a partir do centro)
        const val STRIP_THETA = 1.10f      // posição das faixas ciano
        const val MODULE_CANT = 0.42f      // módulos laterais levemente virados para frente
        const val DOT_SPACING = 0.22f
        const val DOT_R = 0.062f

        private val CYAN = Color.rgb(0x3E, 0xE8, 0xFF)
        private val CYAN_CORE = Color.rgb(0xA6, 0xF8, 0xFF)
        private val CYAN_HOT = Color.rgb(0xE2, 0xFE, 0xFF)
        private val OUTLINE = Color.rgb(0x05, 0x04, 0x18)
        private val BEZEL = Color.rgb(0x0A, 0x0A, 0x2E)
        private val GLASS_EDGE = Color.rgb(0x02, 0x03, 0x0C)
        private val GLASS_RIM = Color.rgb(0x35, 0x50, 0xFF)
        private val MODULE_IN = Color.rgb(0x14, 0x0F, 0x4A)
        private val MODULE_OUT = Color.rgb(0x3A, 0x49, 0xD8)
        private val MODULE_FACE = Color.rgb(0x23, 0x24, 0x6E)
        private val MODULE_CORE = Color.rgb(0x08, 0x0A, 0x26)
        private val PURPLE_RIM = Color.rgb(0x7B, 0x5C, 0xFF)

        private const val RING_STEPS = 36
        private const val CAP_STEPS = 64
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val glowFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val glowShape = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL_AND_STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    private val glassPath = Path()
    private val work = Path()
    private val rect = RectF()
    private val featureMatrix = Matrix()
    private val matrixValues = FloatArray(9)
    private val glassMatrix = Matrix()

    // eixos da esfera (já girados): direita, baixo, frente
    private val eu = FloatArray(3)
    private val ev = FloatArray(3)
    private val nn = FloatArray(3)
    // eixos de um módulo lateral
    private val ax = FloatArray(3)
    private val p1 = FloatArray(3)
    private val p2 = FloatArray(3)

    private val ringCos = FloatArray(RING_STEPS + 1) { cos(2.0 * PI * it / RING_STEPS).toFloat() }
    private val ringSin = FloatArray(RING_STEPS + 1) { sin(2.0 * PI * it / RING_STEPS).toFloat() }

    private var cachedR = -1f
    private var haloShader: RadialGradient? = null
    private var shellShader: RadialGradient? = null
    private var glassShader: RadialGradient? = null

    private fun ensureShaders(r: Float) {
        if (r == cachedR) return
        cachedR = r
        haloShader = RadialGradient(
            0f, 0f, r * 1.6f,
            intArrayOf(Color.argb(0x55, 0x3E, 0xE8, 0xFF), Color.argb(0x22, 0x2F, 0x5B, 0xFF), Color.TRANSPARENT),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        shellShader = RadialGradient(
            -0.38f * r, -0.48f * r, r * 1.75f,
            intArrayOf(
                Color.rgb(0x9D, 0xB8, 0xFF), Color.rgb(0x3F, 0x63, 0xFF), Color.rgb(0x5A, 0x2F, 0xD0),
                Color.rgb(0x23, 0x12, 0x66), Color.rgb(0x0B, 0x08, 0x30)
            ),
            floatArrayOf(0f, 0.22f, 0.5f, 0.78f, 1f), Shader.TileMode.CLAMP
        )
        glassShader = RadialGradient(
            0f, 0f, r * 0.8f,
            intArrayOf(Color.rgb(0x10, 0x1A, 0x48), Color.rgb(0x08, 0x0D, 0x2A), Color.rgb(0x03, 0x05, 0x0F)),
            floatArrayOf(0f, 0.65f, 1f), Shader.TileMode.CLAMP
        )
        val blur = max(1f, r * 0.085f)
        glowFill.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        glowStroke.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        glowShape.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
    }

    fun draw(
        c: Canvas, cx: Float, cy: Float, r: Float,
        pose: Pose, face: FaceFrame, bodyOpacity: Float, glowLevel: Float
    ) {
        if (pose.alpha <= 0.003f || r <= 1f) return
        ensureShaders(r)
        val glow = (glowLevel + pose.glowBoost).coerceIn(0.2f, 1.3f)
        val body = bodyOpacity.coerceIn(0f, 1f)

        val saveCount = c.save()
        c.translate(cx + pose.dx * r, cy + pose.dy * r)
        c.scale(pose.scale, pose.scale)
        if (pose.alpha < 0.995f) {
            c.saveLayerAlpha(-r * 2.3f, -r * 2.3f, r * 2.3f, r * 2.3f, (pose.alpha * 255f).toInt().coerceIn(0, 255))
        }
        computeBasis(pose.yaw, pose.pitch, pose.roll)

        // halo suave
        fillPaint.shader = haloShader
        fillPaint.alpha = alpha255(min(1f, glow) * body)
        c.drawCircle(0f, 0f, r * 1.6f, fillPaint)
        fillPaint.shader = null

        // módulos que estão atrás da esfera
        val ck = cos(MODULE_CANT); val sk = sin(MODULE_CANT)
        val leftZ = -eu[2] * ck + nn[2] * sk
        val rightZ = eu[2] * ck + nn[2] * sk
        if (leftZ < 0f) drawModule(c, -1f, r, body, glow)
        if (rightZ < 0f) drawModule(c, 1f, r, body, glow)

        // casco metálico
        fillPaint.shader = shellShader
        fillPaint.alpha = alpha255(body)
        c.drawCircle(0f, 0f, r, fillPaint)
        fillPaint.shader = null
        strokePaint.color = OUTLINE
        strokePaint.alpha = alpha255(0.8f * body)
        strokePaint.strokeWidth = r * 0.025f
        c.drawCircle(0f, 0f, r * 0.99f, strokePaint)
        strokePaint.color = CYAN
        strokePaint.alpha = alpha255(0.18f * body * min(1f, glow))
        strokePaint.strokeWidth = r * 0.012f
        c.drawCircle(0f, 0f, r * 0.965f, strokePaint)

        // faixas de luz ciano (em cima e embaixo)
        drawStrip(c, (-PI / 2).toFloat(), 0.36f, r, glow * body)
        drawStrip(c, (PI / 2).toFloat(), 0.30f, r, glow * body)

        // moldura rebaixada em volta da tela
        capPath(work, GLASS_THETA + 0.05f, r)
        strokePaint.color = BEZEL
        strokePaint.alpha = alpha255(0.86f * body)
        strokePaint.strokeWidth = r * 0.07f
        c.drawPath(work, strokePaint)

        // tela facial de vidro escuro (sempre opaca, para o rosto ficar nítido)
        capPath(glassPath, GLASS_THETA, r)
        val ct = cos(GLASS_THETA)
        glassMatrix.setTranslate(ct * nn[0] * r, ct * nn[1] * r)
        glassShader?.setLocalMatrix(glassMatrix)
        fillPaint.shader = glassShader
        fillPaint.alpha = 255
        c.drawPath(glassPath, fillPaint)
        fillPaint.shader = null
        strokePaint.color = GLASS_EDGE
        strokePaint.alpha = 255
        strokePaint.strokeWidth = r * 0.03f
        c.drawPath(glassPath, strokePaint)
        capPath(work, GLASS_THETA - 0.03f, r)
        strokePaint.color = GLASS_RIM
        strokePaint.alpha = 70
        strokePaint.strokeWidth = r * 0.012f
        c.drawPath(work, strokePaint)

        // rosto
        val eyeAlpha = 1f - face.dotsAlpha
        drawEye(c, face.left, false, r, face.openness, eyeAlpha, glow)
        drawEye(c, face.right, true, r, face.openness, eyeAlpha, glow)
        if (face.dotsAlpha > 0.01f) drawDots(c, face, r, glow)
        drawMouth(c, face, r, glow)

        // reflexos fixos (vidro e metal brilhante)
        drawReflections(c, r, body)

        // módulos que estão na frente
        if (leftZ >= 0f) drawModule(c, -1f, r, body, glow)
        if (rightZ >= 0f) drawModule(c, 1f, r, body, glow)

        // onda do toque
        val rp = pose.ripple
        if (rp in 0f..1f) {
            strokePaint.color = CYAN
            strokePaint.alpha = alpha255((1f - rp) * 0.8f * min(1f, glow))
            strokePaint.strokeWidth = r * 0.04f
            c.drawCircle(pose.rippleDirX * r * 1.05f, pose.rippleDirY * r * 1.05f, r * (0.12f + 0.55f * rp), strokePaint)
        }

        c.restoreToCount(saveCount)
    }

    // ------------------------------------------------------------------ eixos 3D

    private fun computeBasis(yaw: Float, pitch: Float, rollDeg: Float) {
        val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
        eu[0] = cy; eu[1] = sy * sp; eu[2] = -sy * cp
        ev[0] = 0f; ev[1] = cp; ev[2] = sp
        nn[0] = sy; nn[1] = -cy * sp; nn[2] = cy * cp
        val rr = (rollDeg * PI / 180.0).toFloat()
        val cr = cos(rr); val sr = sin(rr)
        rot2(eu, cr, sr); rot2(ev, cr, sr); rot2(nn, cr, sr)
    }

    private fun rot2(v: FloatArray, c: Float, s: Float) {
        val x = v[0] * c - v[1] * s
        val y = v[0] * s + v[1] * c
        v[0] = x; v[1] = y
    }

    /** Círculo sobre a esfera, a um ângulo [theta] do centro do rosto. Fechado. */
    private fun capPath(out: Path, theta: Float, r: Float) {
        out.reset()
        val ct = cos(theta); val st = sin(theta)
        for (i in 0..CAP_STEPS) {
            val t = (2.0 * PI * i / CAP_STEPS).toFloat()
            val c = cos(t); val s = sin(t)
            var x = ct * nn[0] + st * (c * eu[0] + s * ev[0])
            var y = ct * nn[1] + st * (c * eu[1] + s * ev[1])
            val z = ct * nn[2] + st * (c * eu[2] + s * ev[2])
            if (z < 0f) { // parte que foi para trás: fica no contorno da esfera
                val len = sqrt(x * x + y * y)
                if (len > 0.0001f) { x /= len; y /= len }
            }
            if (i == 0) out.moveTo(x * r, y * r) else out.lineTo(x * r, y * r)
        }
        out.close()
    }

    /** Arco aberto sobre a esfera (só a parte visível). */
    private fun capArc(out: Path, theta: Float, t0: Float, t1: Float, r: Float, steps: Int): Boolean {
        out.reset()
        val ct = cos(theta); val st = sin(theta)
        var started = false
        var any = false
        for (i in 0..steps) {
            val t = t0 + (t1 - t0) * i / steps
            val c = cos(t); val s = sin(t)
            val x = ct * nn[0] + st * (c * eu[0] + s * ev[0])
            val y = ct * nn[1] + st * (c * eu[1] + s * ev[1])
            val z = ct * nn[2] + st * (c * eu[2] + s * ev[2])
            if (z < 0.02f) { started = false; continue }
            if (!started) { out.moveTo(x * r, y * r); started = true } else out.lineTo(x * r, y * r)
            any = true
        }
        return any
    }

    /**
     * Prepara a matriz que leva um desenho plano (em pixels) para a superfície da
     * esfera no ponto (u, v) do rosto: o elemento acompanha o giro e a curvatura.
     */
    private fun setFeatureMatrix(u: Float, v: Float, r: Float) {
        val zz = sqrt(max(0.05f, 1f - u * u - v * v))
        val px = (u * eu[0] + v * ev[0] + zz * nn[0]) * r
        val py = (u * eu[1] + v * ev[1] + zz * nn[1]) * r
        val ax0 = eu[0] - (u / zz) * nn[0]
        val ay0 = eu[1] - (u / zz) * nn[1]
        val bx0 = ev[0] - (v / zz) * nn[0]
        val by0 = ev[1] - (v / zz) * nn[1]
        matrixValues[0] = ax0; matrixValues[1] = bx0; matrixValues[2] = px
        matrixValues[3] = ay0; matrixValues[4] = by0; matrixValues[5] = py
        matrixValues[6] = 0f; matrixValues[7] = 0f; matrixValues[8] = 1f
        featureMatrix.setValues(matrixValues)
    }

    // ------------------------------------------------------------------ partes

    private fun drawStrip(c: Canvas, center: Float, half: Float, r: Float, a: Float) {
        if (!capArc(work, STRIP_THETA, center - half, center + half, r, 14)) return
        glowStroke.color = CYAN
        glowStroke.alpha = alpha255(0.55f * a)
        glowStroke.strokeWidth = r * 0.085f
        c.drawPath(work, glowStroke)
        strokePaint.color = CYAN_CORE
        strokePaint.alpha = alpha255(min(1f, 0.92f * a))
        strokePaint.strokeWidth = r * 0.045f
        c.drawPath(work, strokePaint)
    }

    private fun ringPath(out: Path, d: Float, rad: Float, r: Float) {
        out.reset()
        for (i in 0..RING_STEPS) {
            val cc = ringCos[i]; val ss = ringSin[i]
            val x = d * ax[0] + rad * (cc * p1[0] + ss * p2[0])
            val y = d * ax[1] + rad * (cc * p1[1] + ss * p2[1])
            if (i == 0) out.moveTo(x * r, y * r) else out.lineTo(x * r, y * r)
        }
        out.close()
    }

    private fun drawModule(c: Canvas, side: Float, r: Float, body: Float, glow: Float) {
        val ck = cos(MODULE_CANT); val sk = sin(MODULE_CANT)
        for (i in 0..2) {
            ax[i] = side * ck * eu[i] + sk * nn[i]
            p1[i] = ev[i]
            p2[i] = -side * sk * eu[i] + ck * nn[i]
        }
        val facing = ax[2]
        val layers = 5
        for (k in 0..layers) {
            val f = if (facing >= 0f) k / layers.toFloat() else 1f - k / layers.toFloat()
            val d = 0.84f + 0.26f * f
            val rad = 0.40f - 0.05f * f
            ringPath(work, d, rad, r)
            fillPaint.color = lerpColor(MODULE_IN, MODULE_OUT, f)
            fillPaint.alpha = alpha255(body)
            c.drawPath(work, fillPaint)
        }
        if (facing > -0.05f) {
            val vis = (facing * 3f + 0.3f).coerceIn(0f, 1f)
            ringPath(work, 1.10f, 0.35f, r)
            fillPaint.color = MODULE_FACE
            fillPaint.alpha = alpha255(body)
            c.drawPath(work, fillPaint)
            strokePaint.color = OUTLINE
            strokePaint.alpha = alpha255(0.6f * body)
            strokePaint.strokeWidth = r * 0.015f
            c.drawPath(work, strokePaint)

            ringPath(work, 1.105f, 0.26f, r)
            glowStroke.color = CYAN
            glowStroke.alpha = alpha255(0.6f * glow * vis)
            glowStroke.strokeWidth = r * 0.07f
            c.drawPath(work, glowStroke)
            strokePaint.color = CYAN_CORE
            strokePaint.alpha = alpha255(0.92f * vis)
            strokePaint.strokeWidth = r * 0.045f
            c.drawPath(work, strokePaint)

            ringPath(work, 1.11f, 0.16f, r)
            fillPaint.color = MODULE_CORE
            fillPaint.alpha = alpha255(body)
            c.drawPath(work, fillPaint)
        }
    }

    private fun drawEye(c: Canvas, e: EyeFrame, isRight: Boolean, r: Float, openness: Float, alpha: Float, glow: Float) {
        if (alpha <= 0.01f) return
        val u = if (isRight) EYE_X else -EYE_X
        setFeatureMatrix(u, EYE_Y + e.dy, r)
        c.save()
        c.concat(featureMatrix)
        val w = EYE_W * r * e.w
        val h = EYE_H * r * e.h
        if (e.blend < 1f) drawEyeShape(c, e.prevShape, w, h, e, isRight, r, openness, alpha * (1f - e.blend), glow)
        drawEyeShape(c, e.shape, w, h, e, isRight, r, openness, alpha * e.blend, glow)
        c.restore()
    }

    private fun drawEyeShape(
        c: Canvas, shape: EyeShape, w: Float, h: Float, e: EyeFrame,
        isRight: Boolean, r: Float, openness: Float, a: Float, glow: Float
    ) {
        if (a <= 0.01f) return
        when (shape) {
            EyeShape.OVAL -> {
                val hh = max(0.045f * r, h * openness)
                c.save()
                if (e.lidCut > 0.005f) {
                    val rot = if (isRight) e.lidAngle else -e.lidAngle
                    c.rotate(rot)
                    c.clipRect(-w * 2f, -hh / 2f + e.lidCut * hh, w * 2f, h * 2f)
                    c.rotate(-rot)
                }
                rect.set(-w / 2f, -hh / 2f, w / 2f, hh / 2f)
                glowFill.color = CYAN
                glowFill.alpha = alpha255(0.6f * glow * a)
                c.drawOval(rect, glowFill)
                fillPaint.color = CYAN_CORE
                fillPaint.alpha = alpha255(a)
                c.drawOval(rect, fillPaint)
                rect.set(-w * 0.28f, -hh * 0.36f, w * 0.22f, hh * 0.18f)
                fillPaint.color = CYAN_HOT
                fillPaint.alpha = alpha255(0.45f * a)
                c.drawOval(rect, fillPaint)
                c.restore()
            }
            EyeShape.CLOSED -> {
                work.reset()
                work.moveTo(-w * 0.55f, -0.01f * r)
                work.quadTo(0f, 0.09f * r, w * 0.55f, -0.01f * r)
                strokeLine(c, work, 0.06f * r, a, glow)
            }
            EyeShape.HAPPY -> {
                val k = e.h
                work.reset()
                work.moveTo(-w * 0.6f, 0.06f * r * k)
                work.quadTo(0f, -0.16f * r * k, w * 0.6f, 0.06f * r * k)
                strokeLine(c, work, 0.06f * r, a, glow)
            }
            EyeShape.CHEVRON -> {
                // olho esquerdo ">" e olho direito "<"
                val dir = if (isRight) -1f else 1f
                work.reset()
                work.moveTo(-dir * w * 0.38f, -0.13f * r)
                work.lineTo(dir * w * 0.38f, 0f)
                work.lineTo(-dir * w * 0.38f, 0.13f * r)
                strokeLine(c, work, 0.065f * r, a, glow)
            }
        }
    }

    private fun strokeLine(c: Canvas, path: Path, width: Float, a: Float, glow: Float) {
        glowStroke.color = CYAN
        glowStroke.alpha = alpha255(0.62f * glow * a)
        glowStroke.strokeWidth = width * 1.6f
        c.drawPath(path, glowStroke)
        strokePaint.color = CYAN_CORE
        strokePaint.alpha = alpha255(a)
        strokePaint.strokeWidth = width
        c.drawPath(path, strokePaint)
    }

    private fun drawDots(c: Canvas, f: FaceFrame, r: Float, glow: Float) {
        for (i in 0..2) {
            val lvl = f.dotLevels[i]
            setFeatureMatrix((i - 1) * DOT_SPACING, EYE_Y + 0.02f, r)
            c.save()
            c.concat(featureMatrix)
            val rr = DOT_R * r * (0.85f + 0.22f * lvl)
            glowFill.color = CYAN
            glowFill.alpha = alpha255(0.7f * glow * lvl * f.dotsAlpha)
            c.drawCircle(0f, 0f, rr * 1.15f, glowFill)
            fillPaint.color = CYAN_CORE
            fillPaint.alpha = alpha255((0.3f + 0.7f * lvl) * f.dotsAlpha)
            c.drawCircle(0f, 0f, rr, fillPaint)
            c.restore()
        }
    }

    private fun drawMouth(c: Canvas, f: FaceFrame, r: Float, glow: Float) {
        setFeatureMatrix(f.mouthDx, MOUTH_Y, r)
        c.save()
        c.concat(featureMatrix)
        if (f.mouthTilt != 0f) c.rotate(f.mouthTilt)
        val w = f.mouthW * r
        val top = f.mouthTop * r
        val bot = f.mouthBottom * r
        val cc = f.mouthSmile * r
        val open = top + bot
        val k = 0.5f + 0.45f * min(1f, open / (0.10f * r))
        val yTop = (-top + cc / 4f) / 0.75f
        val yBot = (bot + cc / 4f) / 0.75f
        work.reset()
        work.moveTo(-w / 2f, -cc)
        work.cubicTo(-w / 2f * k, yTop, w / 2f * k, yTop, w / 2f, -cc)
        work.cubicTo(w / 2f * k, yBot, -w / 2f * k, yBot, -w / 2f, -cc)
        work.close()
        glowShape.color = CYAN
        glowShape.alpha = alpha255(0.6f * glow)
        glowShape.strokeWidth = r * 0.08f
        c.drawPath(work, glowShape)
        shapePaint.color = CYAN_CORE
        shapePaint.alpha = 255
        shapePaint.strokeWidth = r * 0.05f
        c.drawPath(work, shapePaint)
        c.restore()
    }

    private fun drawReflections(c: Canvas, r: Float, body: Float) {
        // faixa de brilho no vidro (em cima, à esquerda)
        c.save()
        c.rotate(-32f, -0.30f * r, -0.50f * r)
        rect.set(-0.60f * r, -0.575f * r, 0.0f, -0.425f * r)
        fillPaint.color = Color.WHITE
        fillPaint.alpha = 46
        c.drawOval(rect, fillPaint)
        c.restore()
        // pequeno brilho à direita
        c.save()
        c.rotate(35f, 0.40f * r, -0.52f * r)
        rect.set(0.32f * r, -0.55f * r, 0.48f * r, -0.49f * r)
        fillPaint.alpha = 80
        c.drawOval(rect, fillPaint)
        c.restore()
        // brilho na borda metálica
        rect.set(-0.92f * r, -0.92f * r, 0.92f * r, 0.92f * r)
        strokePaint.color = Color.WHITE
        strokePaint.alpha = alpha255(0.27f * body)
        strokePaint.strokeWidth = r * 0.045f
        c.drawArc(rect, 200f, 50f, false, strokePaint)
        // luz roxa refletida embaixo
        strokePaint.color = PURPLE_RIM
        strokePaint.alpha = alpha255(0.27f * body)
        strokePaint.strokeWidth = r * 0.03f
        c.drawArc(rect, 40f, 100f, false, strokePaint)
    }

    // ------------------------------------------------------------------ utilidades

    private fun alpha255(a: Float): Int = (a * 255f).toInt().coerceIn(0, 255)

    private fun lerpColor(a: Int, b: Int, t: Float): Int {
        val tt = t.coerceIn(0f, 1f)
        val rr = (Color.red(a) + (Color.red(b) - Color.red(a)) * tt).toInt()
        val gg = (Color.green(a) + (Color.green(b) - Color.green(a)) * tt).toInt()
        val bb = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * tt).toInt()
        return Color.rgb(rr, gg, bb)
    }
}
