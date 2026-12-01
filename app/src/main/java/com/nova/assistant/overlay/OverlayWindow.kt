package com.nova.assistant.overlay

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import com.nova.assistant.avatar.FlightController
import com.nova.assistant.avatar.Motion
import com.nova.assistant.avatar.NovaAvatarView
import com.nova.assistant.core.NovaCore
import com.nova.assistant.settings.NovaSettings
import com.nova.assistant.ui.MainActivity
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Janela flutuante transparente onde a NOVA aparece sobre os outros apps.
 * Só o corpo da NOVA é visível; a janela tem o tamanho dela (não cobre a tela).
 *
 * Toques: arrastar = mover · tocar = abrir o app · segurar = ocultar.
 */
class OverlayWindow(private val service: Service) {

    companion object {
        /** Lado da janela = tamanho da esfera × este valor (sobra para brilho e movimento). */
        const val WINDOW_FACTOR = 1.7f
    }

    // No Android 11+ o recomendado é usar um "contexto de janela" para sobreposições.
    private val ctx: Context = if (Build.VERSION.SDK_INT >= 30) {
        val display = service.getSystemService(DisplayManager::class.java)!!.getDisplay(Display.DEFAULT_DISPLAY)!!
        service.createDisplayContext(display)
            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    } else {
        service
    }

    private val wm: WindowManager = ctx.getSystemService(WindowManager::class.java)!!
    private val density = ctx.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop

    val avatar = NovaAvatarView(ctx)

    private val params = WindowManager.LayoutParams(
        0, 0,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    )

    private var attached = false
    private var hiding = false

    val flight: FlightController

    init {
        params.gravity = Gravity.TOP or Gravity.START
        params.title = "NOVA"
        if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        applySizeToParams()
        val b = screenBounds()
        if (NovaSettings.overlayX >= 0 && NovaSettings.overlayY >= 0) {
            params.x = NovaSettings.overlayX
            params.y = NovaSettings.overlayY
        } else {
            params.x = b.right - params.width - (8 * density).toInt()
            params.y = (b.height() * 0.35f).toInt()
        }
        clampIntoScreen()

        avatar.bodyOpacity = NovaSettings.bodyOpacity
        avatar.touchHandler = { e -> onTouch(e) }
        avatar.animations.onExitFinished = {
            // Se alguém tocar a animação de saída na NOVA flutuante, ela sai de verdade.
            if (attached && !hiding) OverlayService.hideAvatar(service)
        }

        flight = FlightController(object : FlightController.Mover {
            override fun getCenter(out: PointF) {
                out.set(params.x + params.width / 2f, params.y + params.height / 2f)
            }

            override fun moveCenterTo(x: Float, y: Float) {
                params.x = (x - params.width / 2f).roundToInt()
                params.y = (y - params.height / 2f).roundToInt()
                update()
            }

            override fun avatarRadius(): Float = params.width / NovaAvatarView.SIZE_FACTOR * 1.25f

            override fun getArea(out: RectF) {
                out.set(screenBounds())
            }
        }, avatar)
    }

    /** Adiciona a janela na tela. Retorna false se o Android não permitir. */
    fun show(): Boolean {
        if (!attached) {
            try {
                wm.addView(avatar, params)
                attached = true
            } catch (e: Exception) {
                return false
            }
        }
        avatar.play(Motion.ENTRY)
        return true
    }

    fun replayEntry() {
        hiding = false
        avatar.play(Motion.ENTRY)
    }

    /** Garante que a NOVA está visível (se estava escondida, ela entra de novo). */
    fun ensureVisible() {
        hiding = false
        if (!attached) {
            show()
        } else if (avatar.animations.hidden) {
            avatar.play(Motion.ENTRY)
        }
    }

    val isVisible: Boolean get() = attached && !avatar.animations.hidden

    /** Deixa os toques passarem pela janela da NOVA (usado no toque real em um ícone). */
    fun setTouchThrough(on: Boolean) {
        params.flags = if (on) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        update()
    }

    /** Dá uma volta pela tela e retorna ao repouso. */
    fun tour() {
        val b = screenBounds()
        val pts = listOf(
            PointF(b.width() * 0.25f, b.height() * 0.22f),
            PointF(b.width() * 0.72f, b.height() * 0.62f),
            PointF(b.width() * 0.45f, b.height() * 0.40f)
        )
        fun go(i: Int) {
            if (i >= pts.size) { returnToRest(); return }
            flight.flyTo(pts[i].x, pts[i].y, FlightController.Style.SMOOTH) { avatar.postDelayed({ go(i + 1) }, 350L) }
        }
        go(0)
    }

    fun hideAnimated(done: () -> Unit) {
        if (!attached) {
            done()
            return
        }
        hiding = true
        flight.cancel()
        avatar.play(Motion.EXIT)
        avatar.postDelayed({
            if (hiding) remove()
            done()
        }, 500L)
    }

    fun remove() {
        flight.cancel()
        if (attached) {
            try {
                wm.removeViewImmediate(avatar)
            } catch (e: Exception) {
            }
            attached = false
        }
    }

    /** Aplica tamanho e transparência escolhidos nas configurações. */
    fun applySettings() {
        val cxOld = params.x + params.width / 2f
        val cyOld = params.y + params.height / 2f
        applySizeToParams()
        params.x = (cxOld - params.width / 2f).roundToInt()
        params.y = (cyOld - params.height / 2f).roundToInt()
        clampIntoScreen()
        avatar.bodyOpacity = NovaSettings.bodyOpacity
        update()
        savePosition()
    }

    /** Volta voando para a posição de repouso salva. */
    fun returnToRest(onArrive: (() -> Unit)? = null) {
        val b = screenBounds()
        val x = if (NovaSettings.overlayX >= 0) NovaSettings.overlayX else b.right - params.width
        val y = if (NovaSettings.overlayY >= 0) NovaSettings.overlayY else (b.height() * 0.35f).toInt()
        flight.flyTo(x + params.width / 2f, y + params.height / 2f, FlightController.Style.DECELERATE, onArrive)
    }

    /** Tamanho da tela em pixels (coordenadas absolutas, as mesmas da Acessibilidade). */
    fun screenBounds(): Rect {
        return if (Build.VERSION.SDK_INT >= 30) {
            Rect(wm.currentWindowMetrics.bounds)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Rect(0, 0, dm.widthPixels, dm.heightPixels)
        }
    }

    // ------------------------------------------------------------ toques

    private var downX = 0f
    private var downY = 0f
    private var startX = 0
    private var startY = 0
    private var lastMoveX = 0f
    private var lastMoveY = 0f
    private var lastMoveT = 0L
    private var dragging = false
    private var longPressed = false

    private val longPress = Runnable {
        longPressed = true
        avatar.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        OverlayService.hideAvatar(service)
    }

    private fun onTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX; downY = e.rawY
                startX = params.x; startY = params.y
                lastMoveX = e.rawX; lastMoveY = e.rawY; lastMoveT = SystemClock.uptimeMillis()
                dragging = false
                longPressed = false
                flight.cancel()
                avatar.postDelayed(longPress, 650L)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (!dragging && hypot(dx, dy) > touchSlop) {
                    dragging = true
                    avatar.removeCallbacks(longPress)
                }
                if (dragging) {
                    params.x = startX + dx.toInt()
                    params.y = startY + dy.toInt()
                    update()
                    // Inclina o corpo enquanto é arrastada.
                    val now = SystemClock.uptimeMillis()
                    val dt = max(1L, now - lastMoveT).toFloat()
                    val r = max(1f, params.width / NovaAvatarView.SIZE_FACTOR)
                    avatar.setFlightVelocity(
                        (e.rawX - lastMoveX) / dt * 1000f / r,
                        (e.rawY - lastMoveY) / dt * 1000f / r
                    )
                    lastMoveX = e.rawX; lastMoveY = e.rawY; lastMoveT = now
                }
            }
            MotionEvent.ACTION_UP -> {
                avatar.removeCallbacks(longPress)
                avatar.setFlightVelocity(0f, 0f)
                if (longPressed) return true
                if (dragging) {
                    dragging = false
                    clampIntoScreen()
                    update()
                    savePosition()
                } else {
                    onTap()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                avatar.removeCallbacks(longPress)
                avatar.setFlightVelocity(0f, 0f)
                dragging = false
            }
        }
        return true
    }

    private fun onTap() {
        NovaCore.play(Motion.ATTENTION, avatar)
        val i = Intent(service, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        )
        try {
            service.startActivity(i)
        } catch (e: Exception) {
        }
    }

    // ------------------------------------------------------------ utilidades

    private fun applySizeToParams() {
        val size = (NovaSettings.avatarSizeDp * density * WINDOW_FACTOR).toInt()
        params.width = size
        params.height = size
    }

    private fun clampIntoScreen() {
        val b = screenBounds()
        val margin = (params.width * 0.2f).toInt()
        val minX = b.left - margin
        val maxX = b.right - params.width + margin
        val minY = b.top - margin
        val maxY = b.bottom - params.height + margin
        if (minX <= maxX) params.x = params.x.coerceIn(minX, maxX)
        if (minY <= maxY) params.y = params.y.coerceIn(minY, maxY)
    }

    private fun savePosition() {
        NovaSettings.overlayX = params.x
        NovaSettings.overlayY = params.y
    }

    private fun update() {
        if (attached) {
            try {
                wm.updateViewLayout(avatar, params)
            } catch (e: Exception) {
            }
        }
    }
}
