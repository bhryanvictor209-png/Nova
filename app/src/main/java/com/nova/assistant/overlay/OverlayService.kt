package com.nova.assistant.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import com.nova.assistant.R
import com.nova.assistant.ui.MainActivity

/**
 * Serviço em primeiro plano que mantém a NOVA flutuando sobre os outros apps.
 * O Android exige um aviso fixo (notificação) enquanto ele estiver ativo.
 */
class OverlayService : Service() {

    companion object {
        const val ACTION_SHOW = "com.nova.assistant.action.SHOW"
        const val ACTION_HIDE = "com.nova.assistant.action.HIDE"
        private const val CHANNEL_ID = "nova_overlay"
        private const val NOTIFICATION_ID = 7001

        /** Janela flutuante atual (null se a NOVA não estiver flutuando). */
        @Volatile var overlay: OverlayWindow? = null
            private set

        @Volatile var isRunning = false
            private set

        fun show(context: Context) {
            val i = Intent(context, OverlayService::class.java).setAction(ACTION_SHOW)
            context.startForegroundService(i)
        }

        fun hide(context: Context) {
            if (!isRunning) return
            val i = Intent(context, OverlayService::class.java).setAction(ACTION_HIDE)
            context.startService(i)
        }
    }

    private var hiding = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HIDE -> {
                hideAndStop()
            }
            else -> {
                startInForeground()
                if (!Settings.canDrawOverlays(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                hiding = false
                val current = overlay
                if (current == null) {
                    val w = OverlayWindow(this)
                    if (w.show()) {
                        overlay = w
                    } else {
                        stopSelf()
                    }
                } else {
                    current.replayEntry()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun hideAndStop() {
        if (hiding) return
        hiding = true
        val w = overlay
        if (w == null) {
            stopSelf()
            return
        }
        w.hideAnimated {
            overlay = null
            stopSelf()
        }
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "NOVA flutuante", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Aviso exibido enquanto a NOVA está flutuando na tela"
                setShowBadge(false)
            }
        )
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val hideIntent = PendingIntent.getService(
            this, 1,
            Intent(this, OverlayService::class.java).setAction(ACTION_HIDE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val hideAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_stat_nova), "Ocultar", hideIntent
        ).build()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nova)
            .setContentTitle("NOVA está ativa")
            .setContentText("Toque para abrir. Segure a NOVA ou use Ocultar para escondê-la.")
            .setContentIntent(openIntent)
            .addAction(hideAction)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        overlay?.remove()
        overlay = null
        isRunning = false
        super.onDestroy()
    }
}
