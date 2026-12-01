package com.nova.assistant.core

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.nova.assistant.avatar.Expression
import com.nova.assistant.avatar.Motion
import com.nova.assistant.brain.ChatBrain
import com.nova.assistant.busy.BusyMode
import com.nova.assistant.commands.Command
import com.nova.assistant.commands.CommandParser
import com.nova.assistant.control.AppOpener
import com.nova.assistant.control.AppResolver
import com.nova.assistant.control.SearchLauncher
import com.nova.assistant.images.ImageGenerator
import com.nova.assistant.overlay.OverlayService
import com.nova.assistant.settings.NovaSettings
import com.nova.assistant.ui.ImagesActivity
import com.nova.assistant.voice.SpeakerProfile
import com.nova.assistant.voice.VoiceManager
import java.util.Calendar
import java.util.Locale

/**
 * Sistema de comandos: recebe o que foi falado ou digitado, confere a permissão
 * (e a voz do proprietário, se ligado) e executa a ação certa.
 */
object CommandRouter {

    private val main = Handler(Looper.getMainLooper())

    /** Ação esperando "sim" ou "não" (ex.: confirmar antes de abrir um app). */
    private var pendingYes: (() -> Unit)? = null
    private var pendingUntil = 0L

    /** Voz do último comando falado (para conferir o proprietário em ações descobertas pelo Gemini). */
    private var lastFromVoice = false
    private var lastVoice: FloatArray? = null

    fun handle(context: Context, raw: String, fromVoice: Boolean, voice: FloatArray? = null, onlyIfClear: Boolean = false) {
        if (raw.isBlank()) return
        lastFromVoice = fromVoice
        lastVoice = voice
        val cmd = CommandParser.parse(raw)
        // Chamado incerto: só segue se for um comando claro (abrir app, imagem...), nunca conversa solta.
        if (onlyIfClear && (cmd is Command.Chat || cmd is Command.Hello || cmd is Command.Yes || cmd is Command.No)) return

        // Respostas a uma pergunta da NOVA.
        if (pendingYes != null && SystemClock.uptimeMillis() < pendingUntil && (cmd is Command.Yes || cmd is Command.No)) {
            val action = pendingYes
            pendingYes = null
            if (cmd is Command.Yes) action?.invoke() else NovaCore.say("Tudo bem.", Expression.NEUTRAL)
            return
        }

        // Voz do proprietário: comandos pessoais só da voz cadastrada.
        if (fromVoice && NovaSettings.ownerOnly && SpeakerProfile.isEnrolled && isPersonal(cmd)) {
            when (SpeakerProfile.isOwner(voice)) {
                false -> { NovaCore.play(Motion.ERROR); NovaCore.say(Phrases.get("notOwner"), Expression.DOUBT); return }
                null -> { NovaCore.say(Phrases.get("unsure"), Expression.DOUBT); return }
                true -> Unit
            }
        }

        OverlayService.overlay?.ensureVisible()
        // Três bolinhas: processando o comando.
        NovaCore.think(200L) { execute(context, cmd) }
    }

    private fun isPersonal(cmd: Command): Boolean = when (cmd) {
        is Command.OpenApp, is Command.Search, is Command.MakeImage, is Command.ImageAgain, is Command.ImageChange,
        is Command.Busy, is Command.MissedCalls, is Command.Chat, is Command.Hide -> true
        else -> false
    }

    private fun execute(context: Context, cmd: Command) {
        when (cmd) {
            is Command.OpenApp -> openApp(context, cmd.query, cmd.raw)
            is Command.Search -> search(context, cmd.where, cmd.term)
            is Command.MakeImage -> {
                if (!NovaSettings.permImages) return NovaCore.say(Phrases.get("denied"), Expression.DOUBT)
                NovaCore.say("Certo, vou criar a imagem.", Expression.FOCUSED)
                ImagesActivity.open(context, cmd.prompt, cmd.style, cmd.ratio)
            }
            is Command.ImageAgain -> {
                if (ImageGenerator.last == null) return chat(context, "outra versão")
                ImagesActivity.openAgain(context)
            }
            is Command.ImageChange -> {
                if (ImageGenerator.last == null) return chat(context, cmd.change)
                ImagesActivity.openChange(context, cmd.change)
            }
            is Command.Time -> {
                val c = Calendar.getInstance()
                NovaCore.say("Agora são ${c.get(Calendar.HOUR_OF_DAY)} horas e ${c.get(Calendar.MINUTE)} minutos.", Expression.HAPPY)
            }
            is Command.Date -> {
                val fmt = java.text.SimpleDateFormat("EEEE, d 'de' MMMM", Locale.forLanguageTag("pt-BR"))
                NovaCore.say("Hoje é ${fmt.format(java.util.Date())}.", Expression.HAPPY)
            }
            is Command.Hello -> { NovaCore.play(Motion.ATTENTION); NovaCore.say(Phrases.get("hello"), Expression.HAPPY) }
            is Command.Who -> NovaCore.say(Phrases.get("who"), Expression.HAPPY)
            is Command.Thanks -> NovaCore.say(Phrases.get("thanks"), Expression.SATISFIED)
            is Command.Help -> NovaCore.say(Phrases.get("help"), Expression.HAPPY)
            is Command.Stop -> VoiceManager.stop()
            is Command.Hide -> { NovaCore.say("Até já! É só me chamar.", Expression.HAPPY); main.postDelayed({ OverlayService.hideAvatar(context) }, 1200L) }
            is Command.Show -> { OverlayService.overlay?.ensureVisible(); NovaCore.say("Estou aqui!", Expression.HAPPY) }
            is Command.Test -> { NovaCore.play(Motion.CELEBRATE); NovaCore.say("Estou funcionando direitinho!", Expression.EXCITED) }
            is Command.Yes, is Command.No -> NovaCore.say(Phrases.get("listening"), Expression.HAPPY)
            is Command.Move -> {
                if (cmd.motion == Motion.FLY) OverlayService.overlay?.tour() else NovaCore.play(cmd.motion)
                if (cmd.motion == Motion.CELEBRATE) NovaCore.flashExpression(Expression.EXCITED, 1500)
            }
            is Command.SetExpression -> {
                NovaCore.setExpression(cmd.expression)
                NovaCore.say(if (cmd.expression == Expression.RESTING) "Vou descansar os olhos." else "Assim? ${cmd.expression.label}!")
            }
            is Command.Busy -> BusyMode.setFromVoice(context, cmd.on)
            is Command.MissedCalls -> BusyMode.reportMissed(context)
            is Command.Chat -> chat(context, cmd.text)
        }
    }

    private fun openApp(context: Context, query: String, raw: String = "") {
        if (!NovaSettings.permOpenApps) return NovaCore.say(Phrases.get("denied"), Expression.DOUBT)
        val app = AppResolver.find(context, query)
        if (app == null && raw.isNotBlank() && query.split(" ").size > 3) {
            // Frase longa sem nome de app: provavelmente é conversa ("entregue a mensagem...").
            chat(context, raw)
            return
        }
        if (app == null) {
            // Talvez fosse só conversa ("abre o jogo" sem app com esse nome...).
            NovaCore.play(Motion.ERROR)
            NovaCore.say(Phrases.get("notFound", mapOf("app" to query)), Expression.SAD)
            return
        }
        val go: () -> Unit = {
            NovaCore.say(Phrases.get("opening", mapOf("app" to app.label)), Expression.HAPPY)
            main.postDelayed({
                AppOpener.open(context, app) { result ->
                    val overlay = OverlayService.overlay
                    when (result) {
                        AppOpener.Result.OPENED_BY_ICON, AppOpener.Result.OPENED_BY_LIST -> {
                            // Comemoração discreta e volta ao repouso.
                            NovaCore.play(Motion.ATTENTION)
                            NovaCore.flashExpression(Expression.SATISFIED, 1500)
                            if (result == AppOpener.Result.OPENED_BY_LIST) {
                                NovaCore.say(Phrases.get("openedList", mapOf("app" to app.label)))
                            }
                            main.postDelayed({ overlay?.returnToRest() }, 1300L)
                        }
                        AppOpener.Result.REQUESTED -> NovaCore.say(Phrases.get("requested", mapOf("app" to app.label)))
                        AppOpener.Result.FAILED -> {
                            NovaCore.play(Motion.ERROR)
                            NovaCore.say(Phrases.get("failed", mapOf("app" to app.label)), Expression.SAD)
                            main.postDelayed({ overlay?.returnToRest() }, 1300L)
                        }
                    }
                }
            }, 500L)
        }
        if (NovaSettings.confirmBeforeOpen) ask(Phrases.get("confirmOpen", mapOf("app" to app.label)), go) else go()
    }

    private fun search(context: Context, where: String?, term: String) {
        if (!NovaSettings.permOpenApps) return NovaCore.say(Phrases.get("denied"), Expression.DOUBT)
        val place = SearchLauncher.search(context, where, term)
        if (place != null) {
            NovaCore.flashExpression(Expression.SATISFIED, 1500)
            NovaCore.say("Pesquisando $term no $place.", Expression.HAPPY)
        } else {
            NovaCore.play(Motion.ERROR)
            NovaCore.say("Não consegui fazer essa pesquisa.", Expression.SAD)
        }
    }

    private fun chat(context: Context, text: String) {
        // Frase curta com o nome de um app ("youtube", "o tiktok aí"): provavelmente é para abrir.
        val words = AppResolver.norm(text).split(" ").filter { it.isNotBlank() }
        if (words.size <= 5 && NovaSettings.permOpenApps && AppResolver.find(context, text) != null) {
            openApp(context, text)
            return
        }
        if (!NovaSettings.permChat) return NovaCore.say("A conversa com IA está desligada nas permissões. Posso abrir apps e criar imagens.", Expression.DOUBT)
        NovaCore.setProcessing(true)
        val apps = AppResolver.apps(context).map { it.label }
        ChatBrain.askSmart(text, apps) { smart, error ->
            NovaCore.setProcessing(false)
            if (smart == null) {
                val hint = if (ChatBrain.usingGemini) "Confira a chave do Gemini nas configurações." else "Para conversar melhor, coloque uma chave do Gemini nas configurações."
                NovaCore.say("Entendi: \"$text\". " + Phrases.get("chatError", mapOf("err" to hint)), Expression.SAD)
                main.postDelayed({ NovaCore.notice("Detalhe do erro: ${error ?: "desconhecido"}") }, 3500L)
                return@askSmart
            }
            if (smart.action != "responder" && lastFromVoice && NovaSettings.ownerOnly && SpeakerProfile.isEnrolled &&
                SpeakerProfile.isOwner(lastVoice) != true
            ) {
                NovaCore.say(Phrases.get("notOwner"), Expression.DOUBT)
                return@askSmart
            }
            when (smart.action) {
                "abrir_app" -> openApp(context, smart.app ?: text)
                "pesquisar" -> search(context, smart.where, smart.term ?: text)
                "imagem" -> {
                    if (!NovaSettings.permImages) {
                        NovaCore.say(Phrases.get("denied"), Expression.DOUBT)
                    } else {
                        NovaCore.say("Certo, vou criar a imagem.", Expression.FOCUSED)
                        ImagesActivity.open(context, smart.term ?: text, "livre", "1:1")
                    }
                }
                else -> NovaCore.say(smart.answer ?: "Hmm, não sei responder isso.", Expression.HAPPY)
            }
        }
    }

    /** Pergunta "sim ou não" por voz (ou digitado). */
    fun ask(question: String, onYes: () -> Unit) {
        pendingYes = onYes
        pendingUntil = SystemClock.uptimeMillis() + 10_000L
        NovaCore.say(question, Expression.DOUBT)
    }

    /** Abre a tela principal da NOVA. */
    fun openApp(context: Context) {
        val i = Intent(context, com.nova.assistant.ui.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        try { context.startActivity(i) } catch (e: Exception) {}
    }
}
