package com.nova.assistant.control

import android.content.Context
import android.content.Intent
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import com.nova.assistant.avatar.Motion
import com.nova.assistant.core.NovaCore
import com.nova.assistant.overlay.OverlayService

/**
 * Abre um aplicativo do jeito da NOVA:
 *  1. procura o ícone na tela (se precisar, vai para a tela inicial);
 *  2. a NOVA voa até o ícone, para ao lado dele e faz a animação de toque;
 *  3. o toque real é feito pelo Serviço de Acessibilidade;
 *  4. confere se o app abriu. Se não achar o ícone, abre pela lista de apps.
 * Nunca diz que abriu quando não abriu.
 */
object AppOpener {

    enum class Result { OPENED_BY_ICON, OPENED_BY_LIST, REQUESTED, FAILED }

    private val main = Handler(Looper.getMainLooper())
    private var pending: ((Result) -> Unit)? = null

    fun open(context: Context, app: AppResolver.AppInfo, done: (Result) -> Unit) {
        pending = done
        val acc = NovaAccessibilityService.instance
        val overlay = OverlayService.overlay
        if (acc == null || overlay == null) {
            // Sem Acessibilidade (ou sem a NOVA flutuante) não dá para voar até o ícone.
            val start = SystemClock.uptimeMillis()
            if (!launchDirect(context, app)) { finish(Result.FAILED); return }
            if (acc == null) { finish(Result.REQUESTED); return }
            verify(app, start) { ok -> finish(if (ok) Result.OPENED_BY_LIST else Result.FAILED) }
            return
        }
        // Os ícones ficam na tela inicial: se já estiver nela, procura direto.
        if (acc.isOnHomeScreen()) {
            val node = acc.findByLabel(app.label)
            if (node != null) {
                flyAndTap(context, acc, app, node)
                return
            }
            openByList(context, app)
            return
        }
        // Em outro app: vai para a tela inicial e procura lá.
        acc.goHome()
        main.postDelayed({
            val again = acc.findByLabel(app.label)
            if (again != null) flyAndTap(context, acc, app, again) else openByList(context, app)
        }, 900L)
    }

    private fun finish(r: Result) {
        val cb = pending
        pending = null
        cb?.invoke(r)
    }

    private fun flyAndTap(context: Context, acc: NovaAccessibilityService, app: AppResolver.AppInfo, node: AccessibilityNodeInfo) {
        val overlay = OverlayService.overlay
        if (overlay == null) { openByList(context, app); return }
        overlay.ensureVisible()
        val rect = RectF(acc.boundsOf(node))
        overlay.flight.approachElement(rect) { dirX, dirY ->
            overlay.avatar.setTapDirection(dirX, dirY)
            NovaCore.play(Motion.TAP, overlay.avatar)
            main.postDelayed({
                val start = SystemClock.uptimeMillis()
                if (acc.click(node)) {
                    verify(app, start) { ok -> if (ok) finish(Result.OPENED_BY_ICON) else openByList(context, app) }
                } else {
                    // Plano B: toque real no centro do ícone.
                    overlay.setTouchThrough(true)
                    acc.tap(rect.centerX(), rect.centerY()) {
                        main.post {
                            overlay.setTouchThrough(false)
                            verify(app, start) { ok -> if (ok) finish(Result.OPENED_BY_ICON) else openByList(context, app) }
                        }
                    }
                }
            }, 260L)
        }
    }

    private fun openByList(context: Context, app: AppResolver.AppInfo) {
        val start = SystemClock.uptimeMillis()
        if (!launchDirect(context, app)) { finish(Result.FAILED); return }
        verify(app, start) { ok -> finish(if (ok) Result.OPENED_BY_LIST else Result.FAILED) }
    }

    /** Abre pelo atalho oficial do Android para o app. */
    fun launchDirect(context: Context, app: AppResolver.AppInfo): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(app.pkg) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }

    /** Confere, por até 4 segundos, se o app pedido apareceu na frente. */
    private fun verify(app: AppResolver.AppInfo, since: Long, result: (Boolean) -> Unit) {
        val deadline = SystemClock.uptimeMillis() + 4000L
        val check = object : Runnable {
            override fun run() {
                val front = NovaAccessibilityService.instance?.currentPackage()
                val ok = front == app.pkg ||
                    (NovaAccessibilityService.lastPackage == app.pkg && NovaAccessibilityService.lastPackageTime >= since)
                when {
                    ok -> result(true)
                    SystemClock.uptimeMillis() > deadline -> result(false)
                    else -> main.postDelayed(this, 250L)
                }
            }
        }
        main.postDelayed(check, 300L)
    }
}
