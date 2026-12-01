package com.nova.assistant.avatar

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Gerenciador de animações do corpo.
 *
 * Soma três camadas a cada quadro:
 *  1. animação contínua (repouso, espera, processamento, fala) — sempre suave;
 *  2. animação de uma vez (entrada, saída, atenção, comemoração, erro, toque...);
 *  3. voo/olhar: inclinação e giro do rosto na direção do movimento ou do alvo.
 */
class AnimationManager {
    private var oneShot: Motion? = null
    private var oneShotStart = 0L
    private var oneShotDur = 1L

    /** true depois de uma animação de saída (fica invisível até a próxima entrada). */
    var hidden = false
        private set
    var onExitFinished: (() -> Unit)? = null

    private var tapDirX = 0f
    private var tapDirY = 1f

    // velocidade do voo em "raios da esfera por segundo"
    @Volatile var flightVx = 0f
    @Volatile var flightVy = 0f

    private var lookYaw = 0f
    private var lookPitch = 0f
    private var lookUntil = 0L

    // valores suavizados
    private var bDx = 0f; private var bDy = 0f; private var bRoll = 0f
    private var bYaw = 0f; private var bPitch = 0f; private var bGlow = 0f
    private var fRoll = 0f; private var fYaw = 0f; private var fPitch = 0f
    private var lYaw = 0f; private var lPitch = 0f

    fun play(m: Motion, now: Long) {
        when (m) {
            Motion.ENTRY -> { hidden = false; start(m, now, 850) }
            Motion.EXIT -> start(m, now, 450)
            Motion.ATTENTION -> start(m, now, 650)
            Motion.CELEBRATE -> start(m, now, 1500)
            Motion.ERROR -> start(m, now, 750)
            Motion.APPROACH, Motion.RETREAT -> start(m, now, 1800)
            Motion.SPIN -> start(m, now, 1700)
            Motion.TAP -> start(m, now, 650)
            // Contínuas e de voo são controladas pelo NovaCore e pelo FlightController.
            else -> Unit
        }
    }

    private fun start(m: Motion, now: Long, dur: Long) {
        oneShot = m
        oneShotStart = now
        oneShotDur = dur
    }

    fun setTapDirection(dx: Float, dy: Float) {
        val len = hypot(dx, dy)
        if (len < 0.001f) { tapDirX = 0f; tapDirY = 1f } else { tapDirX = dx / len; tapDirY = dy / len }
    }

    /** Vira o rosto na direção (dx, dy) da tela até o instante [until]. */
    fun lookToward(dx: Float, dy: Float, until: Long) {
        val len = hypot(dx, dy)
        if (len < 1f) { lookYaw = 0f; lookPitch = 0f } else {
            lookYaw = dx / len * 0.5f
            lookPitch = -dy / len * 0.35f
        }
        lookUntil = until
    }

    fun update(now: Long, dtMs: Float, pose: Pose, base: Motion) {
        val t = now / 1000.0
        fun wave(period: Double, phase: Double = 0.0): Float = sin(2.0 * PI * (t / period + phase)).toFloat()

        // ---- 1. animação contínua ----
        var tDx: Float; var tDy: Float; var tRoll: Float; var tYaw: Float; var tPitch: Float; var tGlow: Float
        when (base) {
            Motion.PROCESSING -> {
                tDy = wave(2.2) * 0.035f; tDx = wave(3.9) * 0.015f
                tRoll = wave(2.6) * 6f; tYaw = wave(4.1) * 0.06f; tPitch = 0.05f
                tGlow = 0.08f + wave(1.4) * 0.06f
            }
            Motion.SPEAKING -> {
                tDy = wave(3.0) * 0.045f; tDx = wave(5.5) * 0.02f
                tRoll = wave(3.7) * 2f; tYaw = wave(6.3) * 0.05f; tPitch = wave(0.9) * 0.035f
                tGlow = 0.06f
            }
            Motion.WAITING -> {
                tDy = wave(4.8) * 0.05f; tDx = wave(7.0) * 0.02f
                tRoll = wave(5.2) * 2.5f
                val look = wave(6.0)
                tYaw = (if (look > 0.6f) 0.28f else if (look < -0.6f) -0.28f else 0f)
                tPitch = wave(8.0) * 0.06f
                tGlow = 0f
            }
            else -> { // IDLE / repouso
                tDy = wave(3.4) * 0.06f; tDx = wave(5.7) * 0.03f
                tRoll = wave(4.3) * 3f; tYaw = wave(7.1) * 0.08f; tPitch = wave(5.3) * 0.04f
                tGlow = 0f
            }
        }
        // Durante o voo, o balanço vertical diminui.
        val speed = hypot(flightVx, flightVy)
        val calm = 1f - 0.6f * min(1f, speed / 8f)
        tDy *= calm

        val kb = 1f - exp(-dtMs / 260f)
        bDx += (tDx - bDx) * kb; bDy += (tDy - bDy) * kb; bRoll += (tRoll - bRoll) * kb
        bYaw += (tYaw - bYaw) * kb; bPitch += (tPitch - bPitch) * kb; bGlow += (tGlow - bGlow) * kb

        // ---- 3a. voo: inclina e vira o rosto para onde está indo ----
        val tfRoll = (flightVx * 1.2f).coerceIn(-18f, 18f)
        val tfYaw = (flightVx * 0.035f).coerceIn(-0.5f, 0.5f)
        val tfPitch = (-flightVy * 0.03f).coerceIn(-0.35f, 0.35f)
        val kf = 1f - exp(-dtMs / 140f)
        fRoll += (tfRoll - fRoll) * kf; fYaw += (tfYaw - fYaw) * kf; fPitch += (tfPitch - fPitch) * kf

        // ---- 3b. olhar para um alvo ----
        val looking = now < lookUntil
        val kl = 1f - exp(-dtMs / 200f)
        lYaw += ((if (looking) lookYaw else 0f) - lYaw) * kl
        lPitch += ((if (looking) lookPitch else 0f) - lPitch) * kl

        pose.reset()
        pose.dx = bDx; pose.dy = bDy
        pose.roll = bRoll + fRoll
        pose.yaw = bYaw + fYaw + lYaw
        pose.pitch = bPitch + fPitch + lPitch
        pose.glowBoost = bGlow

        // ---- 2. animação de uma vez ----
        applyOneShot(now, pose)

        if (hidden && oneShot != Motion.ENTRY) pose.alpha = 0f
        pose.yaw = pose.yaw.coerceIn(-0.8f, 0.8f)
        pose.pitch = pose.pitch.coerceIn(-0.5f, 0.5f)
    }

    private fun applyOneShot(now: Long, pose: Pose) {
        val m = oneShot ?: return
        val p = ((now - oneShotStart).toFloat() / oneShotDur).coerceAtLeast(0f)
        if (p >= 1f) {
            oneShot = null
            if (m == Motion.EXIT) {
                hidden = true
                pose.alpha = 0f
                onExitFinished?.invoke()
            }
            return
        }
        when (m) {
            Motion.ENTRY -> {
                val e = easeOutCubic(p)
                pose.scale *= max(0.01f, easeOutBack(p))
                pose.alpha *= min(1f, p * 3f)
                pose.dy += (1f - e) * 0.7f
                pose.roll += (1f - e) * -30f
                pose.glowBoost += (1f - p) * 0.4f
            }
            Motion.EXIT -> {
                val e = p * p * p
                pose.scale *= 1f - 0.85f * e
                pose.alpha *= 1f - p
                pose.dy -= e * 0.6f
                pose.roll += e * 25f
            }
            Motion.ATTENTION -> {
                val b = bump(p)
                pose.dy -= b * 0.2f
                pose.scale *= 1f + b * 0.08f
                pose.pitch += b * 0.12f
                pose.glowBoost += b * 0.25f
            }
            Motion.CELEBRATE -> {
                val hop = abs(sin(2.0 * PI * p).toFloat())
                pose.dy -= hop * 0.28f * (1f - 0.3f * p)
                pose.scale *= 1f + 0.06f * hop
                pose.roll += easeInOut(p) * 360f
                pose.glowBoost += 0.3f * bump(p)
            }
            Motion.ERROR -> {
                val s = sin(p * PI * 6.0).toFloat() * (1f - p)
                pose.dx += s * 0.13f
                pose.roll += s * 7f
                pose.pitch -= 0.1f * bump(p)
            }
            Motion.APPROACH -> {
                val env = envelope(p)
                pose.scale *= 1f + 0.24f * env
                pose.dy += 0.06f * env
                pose.glowBoost += 0.1f * env
            }
            Motion.RETREAT -> {
                val env = envelope(p)
                pose.scale *= 1f - 0.28f * env
                pose.alpha *= 1f - 0.15f * env
                pose.dy -= 0.08f * env
            }
            Motion.SPIN -> {
                pose.yaw += sin(2.0 * PI * p).toFloat() * 0.65f
                pose.roll += sin(2.0 * PI * p).toFloat() * 6f
            }
            Motion.TAP -> {
                val b = bump(p)
                pose.dx += tapDirX * 0.2f * b
                pose.dy += tapDirY * 0.2f * b
                pose.scale *= 1f - 0.07f * b
                pose.yaw += tapDirX * 0.3f * b
                pose.pitch -= tapDirY * 0.3f * b
                if (p > 0.3f) {
                    pose.ripple = (p - 0.3f) / 0.7f
                    pose.rippleDirX = tapDirX
                    pose.rippleDirY = tapDirY
                }
            }
            else -> Unit
        }
    }

    private fun bump(x: Float) = sin(PI * x).toFloat()
    private fun easeOutCubic(x: Float) = 1f - (1f - x).pow(3)
    private fun easeInOut(x: Float) = if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
    private fun easeOutBack(x: Float): Float {
        val c1 = 1.70158f
        val c3 = c1 + 1f
        return 1f + c3 * (x - 1f).pow(3) + c1 * (x - 1f).pow(2)
    }
    private fun smoothstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
    private fun envelope(p: Float) = smoothstep(0f, 0.25f, p) * (1f - smoothstep(0.75f, 1f, p))
}
