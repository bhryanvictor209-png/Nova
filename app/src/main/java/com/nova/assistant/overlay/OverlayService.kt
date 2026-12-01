package com.nova.assistant.overlay

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.telephony.TelephonyManager
import com.nova.assistant.R
import com.nova.assistant.avatar.Expression
import com.nova.assistant.avatar.Motion
import com.nova.assistant.busy.BusyMode
import com.nova.assistant.core.CommandRouter
import com.nova.assistant.core.NovaCore
import com.nova.assistant.core.Phrases
import com.nova.assistant.settings.NovaSettings
import com.nova.assistant.ui.MainActivity
import com.nova.assistant.voice.SpeakerProfile
import com.nova.assistant.voice.SpeechInput
import com.nova.assistant.voice.WakeListener
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Serviço em primeiro plano que mantém a NOVA ativa com o app fechado:
 *  - a NOVA flutuando sobre os outros apps (pode ser escondida e chamada de volta);
 *  - o "ouvido" escutando a palavra "NOVA" (microfone, sem internet);
 *  - o modo ocupado (ligações), quando ligado.
 * O Android exige um aviso fixo (notificação) enquanto ele estiver ativo.
 */
class OverlayService : Service(), WakeListener.Listener {

    companion object {
        const val ACTION_SHOW = "com.nova.assistant.action.SHOW"
        const val ACTION_HIDE_AVATAR = "com.nova.assistant.action.HIDE_AVATAR"
        const val ACTION_STOP = "com.nova.assistant.action.STOP"
        const val ACTION_REFRESH = "com.nova.assistant.action.REFRESH"
        private const val CHANNEL_ID = "nova_overlay"
        private const val NOTIFICATION_ID = 7001

        /** Janela flutuante atual (null se a NOVA não estiver ativa). */
        @Volatile var overlay: OverlayWindow? = null
            private set

        @Volatile var isRunning = false
            private set

        @Volatile var listenStatus: String = "Escuta desligada"
            private set

        /** Último texto ouvido (para o modo de teste). */
        @Volatile var lastHeard: String = ""
            private set
        @Volatile var lastSimilarity: Float = -1f
            private set

        /** Quando não é nulo, as frases ouvidas vão para o cadastro de voz (e não viram comandos). */
        @Volatile var enrollment: ((FloatArray?, String) -> Unit)? = null

        private val uiListeners = CopyOnWriteArrayList<() -> Unit>()
        fun addUiListener(l: () -> Unit) { uiListeners.add(l) }
        fun removeUiListener(l: () -> Unit) { uiListeners.remove(l) }
        private fun notifyUi() = NovaCore.runOnMain { uiListeners.forEach { it() } }

        fun show(context: Context) {
            val i = Intent(context, OverlayService::class.java).setAction(ACTION_SHOW)
            context.startForegroundService(i)
        }

        /** Esconde a NOVA, mas continua ouvindo "NOVA" (se a escuta estiver ligada). */
        fun hideAvatar(context: Context) {
            if (!isRunning) return
            context.startService(Intent(context, OverlayService::class.java).setAction(ACTION_HIDE_AVATAR))
        }

        /** Desliga tudo: NOVA flutuante, escuta e modo ocupado em segundo plano. */
        fun stop(context: Context) {
            if (!isRunning) return
            context.startService(Intent(context, OverlayService::class.java).setAction(ACTION_STOP))
        }

        /** Reaplica as configurações (escuta ligada/desligada, permissões novas). */
        fun refresh(context: Context) {
            if (!isRunning) return
            context.startForegroundService(Intent(context, OverlayService::class.java).setAction(ACTION_REFRESH))
        }
    }

    private var ears: WakeListener? = null
    private var speech: SpeechInput? = null
    private var googleListening = false
    private var callReceiver: BroadcastReceiver? = null
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_HIDE_AVATAR -> {
                overlay?.hideAnimated {}
                if (!shouldListen()) stopAll()
            }
            ACTION_STOP -> stopAll()
            ACTION_REFRESH -> {
                startInForeground()
                updateListening()
            }
            else -> {
                startInForeground()
                if (!Settings.canDrawOverlays(this)) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                stopping = false
                val current = overlay
                if (current == null) {
                    val w = OverlayWindow(this)
                    overlay = w
                    if (!w.show()) {
                        overlay = null
                        stopSelf()
                        return START_NOT_STICKY
                    }
                } else {
                    current.ensureVisible()
                }
                updateListening()
                registerCalls()
            }
        }
        return START_NOT_STICKY
    }

    private fun stopAll() {
        if (stopping) return
        stopping = true
        speech?.cancel()
        googleListening = false
        ears?.stop()
        ears = null
        val w = overlay
        if (w == null) {
            stopSelf()
            return
        }
        w.hideAnimated {
            w.remove()
            overlay = null
            stopSelf()
        }
    }

    private fun micGranted(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun shouldListen(): Boolean = NovaSettings.listenEnabled && micGranted()

    private fun updateListening() {
        if (shouldListen()) {
            if (ears?.isRunning != true) {
                ears = WakeListener(applicationContext, this).also { it.start() }
            }
        } else {
            ears?.stop()
            ears = null
            listenStatus = if (!micGranted()) "Sem permissão de microfone" else "Escuta desligada"
            notifyUi()
        }
    }

    // ------------------------------------------------------------ ouvido (WakeListener)

    override fun onWake(expectingCommand: Boolean) {
        if (enrollment != null) return
        overlay?.ensureVisible()
        NovaCore.play(Motion.ATTENTION)
        NovaCore.flashExpression(Expression.SURPRISED, 900)
        if (!expectingCommand || googleListening) return
        NovaCore.say(Phrases.get("listening"), Expression.HAPPY)
        listenWithGoogle()
    }

    /**
     * Depois de "NOVA" (e uma pausa), a frase seguinte é ouvida pelo reconhecimento do Android/Google,
     * que entende muito melhor. O ouvido offline fica pausado nesse meio tempo.
     */
    private fun listenWithGoogle() {
        val input = speech ?: SpeechInput(applicationContext).also { speech = it }
        if (!input.isAvailable) return // sem Google: o ouvido offline pega a próxima frase
        val w = ears ?: return
        googleListening = true
        val voice = w.lastVoice
        val started = android.os.SystemClock.uptimeMillis()
        val handler = android.os.Handler(mainLooper)
        // Espera a NOVA terminar de falar "Pode falar" antes de abrir o microfone.
        val go = object : Runnable {
            override fun run() {
                if (!googleListening) return
                if (NovaCore.isSpeaking && android.os.SystemClock.uptimeMillis() - started < 4000L) {
                    handler.postDelayed(this, 100L); return
                }
                w.paused = true
                NovaCore.setProcessing(false)
                handler.postDelayed({
                    input.listen { text ->
                        googleListening = false
                        w.paused = false
                        if (text != null && enrollment == null) {
                            lastHeard = text
                            notifyUi()
                            val cmd = stripWake(text)
                            if (cmd.isNotBlank()) CommandRouter.handle(applicationContext, cmd, fromVoice = true, voice = voice)
                        }
                    }
                }, 150L)
            }
        }
        handler.postDelayed(go, 200L)
    }

    /** Tira um "NOVA" repetido do começo da frase ("nova abre o youtube" -> "abre o youtube"). */
    private fun stripWake(text: String): String =
        text.trim().replace(Regex("^(?i)(ei|oi|ok|hey)?[ ,]*nova[ ,!.]*"), "").trim()

    override fun onCommand(text: String, voice: FloatArray?, onlyIfClear: Boolean) {
        if (enrollment != null) return
        CommandRouter.handle(applicationContext, text, fromVoice = true, voice = voice, onlyIfClear = onlyIfClear)
    }

    override fun onHeard(text: String, voice: FloatArray?) {
        lastHeard = text
        lastSimilarity = if (voice != null && SpeakerProfile.isEnrolled) SpeakerProfile.similarity(voice) else -1f
        enrollment?.invoke(voice, text)
        notifyUi()
    }

    override fun onStatus(status: String) {
        listenStatus = status
        notifyUi()
    }

    // ------------------------------------------------------------ modo ocupado (ligações)

    private fun registerCalls() {
        if (callReceiver != null || !BusyMode.isSupported(this)) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra(TelephonyManager.EXTRA_STATE) != TelephonyManager.EXTRA_STATE_RINGING) return
                @Suppress("DEPRECATION")
                val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
                BusyMode.onIncomingCall(context, number)
            }
        }
        val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(r, filter, Context.RECEIVER_EXPORTED) else registerReceiver(r, filter)
            callReceiver = r
        } catch (e: Exception) {
        }
    }

    // ------------------------------------------------------------ aviso fixo

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "NOVA ativa", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Aviso exibido enquanto a NOVA está ativa"
                setShowBadge(false)
            }
        )
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val hideIntent = PendingIntent.getService(
            this, 1, Intent(this, OverlayService::class.java).setAction(ACTION_HIDE_AVATAR),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 2, Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val icon = Icon.createWithResource(this, R.drawable.ic_stat_nova)
        val listening = shouldListen()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nova)
            .setContentTitle("NOVA está ativa")
            .setContentText(if (listening) "Diga \"NOVA\" para chamar. Toque para abrir." else "Toque para abrir a NOVA.")
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(icon, "Esconder", hideIntent).build())
            .addAction(Notification.Action.Builder(icon, "Desligar", stopIntent).build())
            .setOngoing(true)
            .build()
        try {
            when {
                Build.VERSION.SDK_INT >= 34 -> {
                    var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    if (listening) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    startForeground(NOTIFICATION_ID, notification, type)
                }
                Build.VERSION.SDK_INT >= 30 && listening ->
                    startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                else -> startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            // Ex.: o Android não deixou usar o microfone agora; segue só com a NOVA flutuante.
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    override fun onDestroy() {
        speech?.cancel()
        googleListening = false
        ears?.stop()
        ears = null
        callReceiver?.let { try { unregisterReceiver(it) } catch (e: Exception) {} }
        callReceiver = null
        overlay?.remove()
        overlay = null
        isRunning = false
        listenStatus = "Escuta desligada"
        notifyUi()
        super.onDestroy()
    }
}
