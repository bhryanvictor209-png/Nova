package com.nova.assistant.busy

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.telecom.TelecomManager
import android.telephony.SmsManager
import com.nova.assistant.avatar.Expression
import com.nova.assistant.core.CommandRouter
import com.nova.assistant.core.NovaCore
import com.nova.assistant.settings.NovaSettings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Modo ocupado: enquanto estiver ligado (e a NOVA ativa), a NOVA recusa as ligações
 * recebidas, responde por SMS com a mensagem escolhida pelo proprietário e depois
 * conta quem ligou.
 *
 * O Android não permite que apps comuns falem DENTRO de uma ligação; por isso a
 * resposta é por mensagem de texto. Ligar o modo pede confirmação (envia SMS).
 */
object BusyMode {

    val PERMISSIONS = arrayOf(
        Manifest.permission.READ_PHONE_STATE,
        Manifest.permission.READ_CALL_LOG,
        Manifest.permission.ANSWER_PHONE_CALLS,
        Manifest.permission.SEND_SMS
    )

    private var lastHandled = 0L
    private var lastNumber: String? = null
    private var lastNumberTime = 0L

    /** O aparelho faz e recebe ligações de celular? (tablets só com Wi-Fi não) */
    fun isSupported(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

    fun hasPermissions(context: Context): Boolean =
        PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Ligar/desligar por voz. Ligar sempre pede confirmação ("sim"). */
    fun setFromVoice(context: Context, on: Boolean) {
        if (!on) {
            NovaSettings.busyEnabled = false
            NovaCore.say("Modo ocupado desligado.", Expression.HAPPY)
            if (NovaSettings.missedCalls.isNotBlank()) reportMissed(context)
            return
        }
        when {
            !isSupported(context) -> NovaCore.say("Este aparelho não recebe ligações de celular, então o modo ocupado não funciona aqui.", Expression.SAD)
            !hasPermissions(context) -> {
                NovaCore.say("Para o modo ocupado eu preciso de permissões de ligação e SMS. Abri a tela da NOVA para você liberar.", Expression.DOUBT)
                CommandRouter.openApp(context)
            }
            else -> CommandRouter.ask("Vou recusar as ligações e responder por SMS com a sua mensagem. Posso ligar o modo ocupado?") {
                NovaSettings.busyEnabled = true
                NovaCore.say("Modo ocupado ligado. Eu cuido das ligações.", Expression.SATISFIED)
            }
        }
    }

    /** Chamado quando o telefone começa a tocar. */
    fun onIncomingCall(context: Context, number: String?) {
        if (!NovaSettings.busyEnabled || !hasPermissions(context)) return
        val now = SystemClock.uptimeMillis()
        if (now - lastHandled < 4000L && number == null) return
        lastHandled = now

        var rejected = false
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                val tm = context.getSystemService(TelecomManager::class.java)
                @Suppress("DEPRECATION")
                rejected = tm?.endCall() == true
            } catch (e: Exception) {
            }
        }
        if (number.isNullOrBlank()) return
        // O Android avisa a mesma ligação duas vezes: responde só uma.
        if (number == lastNumber && now - lastNumberTime < 15000L) return
        lastNumber = number
        lastNumberTime = now
        val time = SimpleDateFormat("HH:mm", Locale.forLanguageTag("pt-BR")).format(Date())
        NovaSettings.missedCalls = (NovaSettings.missedCalls + "\n$time|$number").trim()
        try {
            val sms: SmsManager? = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val msg = NovaSettings.busyMessage
            if (sms != null && msg.isNotBlank()) {
                val parts = sms.divideMessage(msg)
                sms.sendMultipartTextMessage(number, null, parts, null, null)
            }
        } catch (e: Exception) {
        }
        if (!rejected) {
            NovaCore.say("Tem uma ligação de $number. Enviei sua mensagem por SMS.", Expression.FOCUSED)
        }
    }

    /** Conta quem ligou enquanto o modo ocupado estava ligado e limpa a lista. */
    fun reportMissed(context: Context) {
        val list = NovaSettings.missedCalls.lines().filter { it.isNotBlank() }
        if (list.isEmpty()) {
            NovaCore.say("Ninguém ligou enquanto você estava ocupado.", Expression.HAPPY)
            return
        }
        val desc = list.takeLast(5).joinToString(", ") { line ->
            val p = line.split("|")
            if (p.size == 2) "${p[1]} às ${p[0]}" else line
        }
        val n = list.size
        NovaCore.say("Enquanto você estava ocupado, ${if (n == 1) "houve uma ligação" else "houve $n ligações"}: $desc.", Expression.FOCUSED)
        NovaSettings.missedCalls = ""
    }
}
