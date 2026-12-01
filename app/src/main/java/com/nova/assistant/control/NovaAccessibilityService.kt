package com.nova.assistant.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Serviço de Acessibilidade da NOVA (ativado pelo usuário nas Configurações do Android).
 *
 * Usado SOMENTE para: ver os ícones e botões visíveis, tocar no item pedido,
 * voltar à tela inicial e saber qual app abriu (para conferir a ação).
 * Não lê mensagens, não guarda nada e não envia nada para a internet.
 */
class NovaAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: NovaAccessibilityService? = null
            private set
        @Volatile var lastPackage: String? = null
            private set
        @Volatile var lastPackageTime: Long = 0L
            private set

        val isOn: Boolean get() = instance != null
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val p = event.packageName?.toString() ?: return
            lastPackage = p
            lastPackageTime = SystemClock.uptimeMillis()
        }
    }

    /** App que está na frente agora. */
    fun currentPackage(): String? = try {
        rootInActiveWindow?.packageName?.toString()
    } catch (e: Exception) {
        null
    }

    fun goHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    /**
     * Procura na tela um item visível com o nome pedido (texto ou descrição).
     * Ignora a própria NOVA.
     */
    fun findByLabel(label: String, minScore: Int = 2): AccessibilityNodeInfo? {
        val target = AppResolver.norm(label)
        if (target.isEmpty()) return null
        val roots = ArrayList<AccessibilityNodeInfo>()
        try {
            windows?.forEach { w -> w.root?.let { roots.add(it) } }
        } catch (e: Exception) {
        }
        if (roots.isEmpty()) rootInActiveWindow?.let { roots.add(it) }

        var best: AccessibilityNodeInfo? = null
        var bestScore = 0
        var visited = 0
        for (root in roots) {
            if (root.packageName?.toString() == packageName) continue
            val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            stack.addLast(root to 0)
            while (stack.isNotEmpty() && visited < 4000) {
                val (n, depth) = stack.removeLast()
                visited++
                val score = matchScore(n, target)
                if (score > bestScore && n.isVisibleToUser) {
                    best = n
                    bestScore = score
                }
                if (depth < 40) {
                    for (i in 0 until n.childCount) {
                        val c = n.getChild(i) ?: continue
                        stack.addLast(c to depth + 1)
                    }
                }
            }
        }
        return if (bestScore >= minScore) best else null
    }

    /** Pacote da tela inicial (launcher) do aparelho. */
    fun homePackage(): String? = try {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        packageManager.resolveActivity(i, 0)?.activityInfo?.packageName
    } catch (e: Exception) {
        null
    }

    fun isOnHomeScreen(): Boolean {
        val home = homePackage() ?: return false
        return currentPackage() == home
    }

    private fun matchScore(n: AccessibilityNodeInfo, target: String): Int {
        var best = 0
        for (raw in listOf(n.text, n.contentDescription)) {
            if (raw.isNullOrBlank()) continue
            val s = AppResolver.norm(raw.toString())
            val score = when {
                s == target -> 3
                s.startsWith("$target ") || s.startsWith(target) && s.length <= target.length + 3 -> 2
                s.contains(target) && s.length <= target.length + 25 -> 1
                else -> 0
            }
            if (score > best) best = score
        }
        return best
    }

    fun boundsOf(node: AccessibilityNodeInfo): Rect {
        val r = Rect()
        node.getBoundsInScreen(r)
        return r
    }

    /** Toca no item (ou no "pai" clicável mais próximo). */
    fun click(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && depth < 6) {
            if (n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            n = n.parent
            depth++
        }
        return false
    }

    /** Toque real na tela, num ponto (plano B quando o item não aceita clique direto). */
    fun tap(x: Float, y: Float, done: (Boolean) -> Unit) {
        val path = Path()
        path.moveTo(x, y)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
            .build()
        val ok = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                done(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                done(false)
            }
        }, null)
        if (!ok) done(false)
    }
}
