package com.nova.assistant.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.nova.assistant.avatar.Expression
import com.nova.assistant.avatar.EyeMode
import com.nova.assistant.avatar.FlightController
import com.nova.assistant.avatar.MouthShape
import com.nova.assistant.avatar.Motion
import com.nova.assistant.avatar.NovaAvatarView
import com.nova.assistant.busy.BusyMode
import com.nova.assistant.control.NovaAccessibilityService
import com.nova.assistant.core.CommandRouter
import com.nova.assistant.core.NovaCore
import com.nova.assistant.overlay.OverlayService
import com.nova.assistant.settings.NovaSettings
import com.nova.assistant.voice.SpeakerProfile
import com.nova.assistant.voice.VoiceManager
import kotlin.math.hypot
import kotlin.math.max
import kotlin.random.Random

/**
 * Interface completa da NOVA (Etapa 1).
 * Em cima: a NOVA ao vivo, com um "alvo" para testar o voo até um elemento.
 * Embaixo: permissões, NOVA flutuante, voz, laboratório de testes e configurações.
 */
class MainActivity : Activity() {

    /** Um passo do teste automático: o que mostrar, quanto tempo dura e o que fazer. */
    private class TestStep(val label: String, val durationMs: Long, val action: () -> Unit)

    private val bg = Color.rgb(0x07, 0x0A, 0x1F)
    private val cyan = Color.rgb(0x3E, 0xE8, 0xFF)
    private val textSoft = Color.rgb(0xB9, 0xC3, 0xF0)

    private lateinit var preview: NovaAvatarView
    private lateinit var previewBox: FrameLayout
    private lateinit var targetView: TextView
    private lateinit var caption: TextView
    private lateinit var overlayStatus: TextView
    private var notifStatus: TextView? = null
    private lateinit var voiceStatus: TextView
    private lateinit var voiceSpinner: Spinner
    private lateinit var inputText: EditText
    private lateinit var previewFlight: FlightController

    private val handler = Handler(Looper.getMainLooper())
    private val testRunnables = mutableListOf<Runnable>()
    private var targetHit = false
    private var voiceNames: List<String> = emptyList()

    // ---- comandos de voz, voz do proprietário, conversa e modo ocupado
    private lateinit var micStatus: TextView
    private lateinit var accStatus: TextView
    private lateinit var listenStatus: TextView
    private lateinit var heardStatus: TextView
    private lateinit var ownerStatus: TextView
    private lateinit var busyStatus: TextView
    private lateinit var cmdInput: EditText
    private var enrollStep = -1
    private val enrollPhrases = listOf(
        "NOVA, que horas são?",
        "NOVA, abra o YouTube.",
        "Bom dia, NOVA, tudo bem com você?",
        "NOVA, crie uma imagem de um gato.",
        "NOVA, me conte uma curiosidade."
    )
    private val uiListener: () -> Unit = { runOnUiThread { updateVoiceUi() } }
    private val replyListener: (String) -> Unit = { text -> runOnUiThread { showCaption(text) } }

    private val introText = "Olá! Eu sou a NOVA, sua assistente pessoal. " +
        "Posso conversar com você, abrir aplicativos e ajudar no seu dia."

    // ================================================================== ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

        buildPreview()
        val controls = buildControls()
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(controls)
        }

        val root = LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        if (landscape) {
            root.addView(previewBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.45f))
            root.addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.55f))
        } else {
            root.addView(previewBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)))
            root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
        applySystemBarInsets(root)

        VoiceManager.addReadyListener {
            fillVoices()
            updateVoiceStatus()
        }
        previewBox.post {
            placeTarget(previewBox.width * 0.22f, previewBox.height * 0.80f)
            preview.play(Motion.ENTRY)
        }
    }

    override fun onResume() {
        super.onResume()
        NovaCore.appInForeground = true
        OverlayService.addUiListener(uiListener)
        NovaCore.addReplyListener(replyListener)
        updatePermissionStatus()
        updateVoiceStatus()
        updateVoiceUi()
    }

    override fun onPause() {
        NovaCore.appInForeground = false
        OverlayService.removeUiListener(uiListener)
        NovaCore.removeReplyListener(replyListener)
        super.onPause()
    }

    override fun onDestroy() {
        if (enrollStep >= 0) stopEnrollment(false)
        handler.removeCallbacksAndMessages(null)
        previewFlight.cancel()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updatePermissionStatus()
        if (requestCode == 20 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            NovaSettings.listenEnabled = true
            startNova()
        }
        updateVoiceUi()
    }

    // ================================================================== prévia da NOVA

    private fun buildPreview() {
        previewBox = FrameLayout(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(0x0B, 0x10, 0x30), Color.rgb(0x05, 0x07, 0x1A))
            )
        }

        preview = NovaAvatarView(this)
        preview.bodyOpacity = NovaSettings.bodyOpacity
        val size = dp(220)
        previewBox.addView(preview, FrameLayout.LayoutParams(size, size, Gravity.CENTER))

        targetView = TextView(this).apply {
            text = "◎ ALVO"
            setTextColor(cyan)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.argb(0x33, 0x3E, 0xE8, 0xFF))
                setStroke(dp(2), cyan)
            }
            setOnClickListener {
                targetHit = true
                flashTarget()
            }
        }
        previewBox.addView(
            targetView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START)
        )

        val hint = TextView(this).apply {
            text = "Toque numa área vazia para mudar o alvo de lugar"
            setTextColor(Color.argb(0x99, 0xB9, 0xC3, 0xF0))
            textSize = 11f
            setPadding(dp(10), dp(6), dp(10), 0)
        }
        previewBox.addView(
            hint,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END)
        )

        caption = TextView(this).apply {
            setTextColor(Color.rgb(0xCF, 0xF8, 0xFF))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(10))
        }
        previewBox.addView(
            caption,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )

        // Toque na área vazia: move o alvo.
        previewBox.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_UP) placeTarget(e.x, e.y)
            true
        }

        // Toque na NOVA: ela reage. Toques fora da esfera passam para a área.
        preview.touchHandler = { e ->
            val dx = e.x - preview.width / 2f
            val dy = e.y - preview.height / 2f
            val inside = hypot(dx, dy) < preview.sphereRadius * 1.3f
            if (inside && e.actionMasked == MotionEvent.ACTION_UP) {
                NovaCore.play(Motion.ATTENTION, preview)
                showCaption("Oi! 👋")
            }
            inside
        }

        previewFlight = FlightController(object : FlightController.Mover {
            override fun getCenter(out: PointF) {
                out.set(
                    preview.left + preview.translationX + preview.width / 2f,
                    preview.top + preview.translationY + preview.height / 2f
                )
            }

            override fun moveCenterTo(x: Float, y: Float) {
                preview.translationX = x - (preview.left + preview.width / 2f)
                preview.translationY = y - (preview.top + preview.height / 2f)
            }

            override fun avatarRadius(): Float = preview.sphereRadius * 1.25f

            override fun getArea(out: RectF) {
                out.set(0f, 0f, previewBox.width.toFloat(), previewBox.height.toFloat())
            }
        }, preview)
    }

    private fun placeTarget(x: Float, y: Float) {
        val w = max(targetView.width, dp(70))
        val h = max(targetView.height, dp(36))
        val maxX = (previewBox.width - w).coerceAtLeast(0)
        val maxY = (previewBox.height - h).coerceAtLeast(0)
        targetView.translationX = (x - w / 2f).coerceIn(0f, maxX.toFloat())
        targetView.translationY = (y - h / 2f).coerceIn(0f, maxY.toFloat())
    }

    private fun targetRect(): RectF {
        val l = targetView.left + targetView.translationX
        val t = targetView.top + targetView.translationY
        return RectF(l, t, l + targetView.width, t + targetView.height)
    }

    private fun flashTarget() {
        targetView.animate().cancel()
        targetView.scaleX = 1.25f
        targetView.scaleY = 1.25f
        targetView.animate().scaleX(1f).scaleY(1f).setDuration(350L).start()
    }

    private fun homeCenter(): PointF = PointF(previewBox.width / 2f, previewBox.height / 2f)

    /** Voa até o alvo, faz o toque, confere se o toque aconteceu e volta. */
    private fun flyToTarget(style: FlightController.Style = FlightController.Style.SMOOTH) {
        targetHit = false
        showCaption("Indo até o alvo…")
        previewFlight.approachElement(targetRect(), style) { dirX, dirY ->
            preview.setTapDirection(dirX, dirY)
            NovaCore.play(Motion.TAP, preview)
            showCaption("Tocando no alvo…")
            handler.postDelayed({
                targetView.performClick() // o toque real no elemento
                handler.postDelayed({
                    if (targetHit) {
                        NovaCore.play(Motion.CELEBRATE, preview)
                        showCaption("Alvo tocado com sucesso ✔")
                    } else {
                        NovaCore.play(Motion.ERROR, preview)
                        showCaption("Não consegui tocar o alvo")
                    }
                    handler.postDelayed({
                        val home = homeCenter()
                        previewFlight.flyTo(home.x, home.y, FlightController.Style.DECELERATE)
                    }, 1600L)
                }, 250L)
            }, 260L)
        }
    }

    private fun flyRandom(style: FlightController.Style) {
        val r = preview.sphereRadius * 1.25f
        val w = previewBox.width.toFloat()
        val h = previewBox.height.toFloat()
        val x = r + Random.nextFloat() * max(1f, w - 2 * r)
        val y = r + Random.nextFloat() * max(1f, h - 2 * r)
        showCaption(
            when (style) {
                FlightController.Style.SMOOTH -> "Voo suave"
                FlightController.Style.ACCELERATE -> "Aceleração"
                FlightController.Style.DECELERATE -> "Desaceleração"
            }
        )
        previewFlight.flyTo(x, y, style)
    }

    private fun showCaption(text: String) {
        caption.text = text
    }

    // ================================================================== controles

    private fun buildControls(): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(32))
        }

        col.addView(TextView(this).apply {
            text = "NOVA"
            setTextColor(Color.WHITE)
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
        })
        label(col, "Sua assistente pessoal. Diga \"NOVA\" ou use os botões abaixo.")

        // ---------- permissões ----------
        val perm = section(col, "Permissões")
        overlayStatus = label(perm, "")
        label(
            perm,
            "\"Exibir sobre outros apps\" deixa a NOVA aparecer por cima de qualquer aplicativo. " +
                "Ela só desenha o próprio corpo; não lê nada da tela.",
            12f
        )
        button(perm, "Permitir sobreposição") { openOverlaySettings() }
        if (Build.VERSION.SDK_INT >= 33) {
            notifStatus = label(perm, "")
            label(perm, "Notificações mostram o aviso \"NOVA está ativa\", com o botão Ocultar.", 12f)
            button(perm, "Permitir notificações") {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
            }
        }

        // ---------- NOVA flutuante ----------
        val ov = section(col, "NOVA flutuante")
        val ovGrid = grid(ov, 2)
        button(ovGrid, "Mostrar sobre os apps") { showOverlay() }
        button(ovGrid, "Esconder") { OverlayService.hideAvatar(this) }
        button(ovGrid, "Voar pela tela") { overlayTour() }
        button(ovGrid, "Chamar atenção") { NovaCore.play(Motion.ATTENTION) }
        button(ov, "Desligar a NOVA (para de ouvir)") { OverlayService.stop(this) }
        label(ov, "Na NOVA flutuante: arraste para mover • toque para abrir este app • segure para esconder (ela continua ouvindo).", 12f)

        // ---------- comandos de voz e controle do Android ----------
        val vc = section(col, "Comandos de voz e controle")
        label(vc, "Com tudo ligado, você pode sair do app e dizer: \"NOVA, entre no TikTok\". A NOVA aparece, voa até o ícone e abre o app.", 13f)
        micStatus = label(vc, "", 13f)
        accStatus = label(vc, "", 13f)
        listenStatus = label(vc, "", 13f)
        heardStatus = label(vc, "", 12f)
        val vg = grid(vc, 2)
        button(vg, "1. Permitir microfone") { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 20) }
        button(vg, "2. Ativar controle") { openAccessibility() }
        button(vg, "Liberar config. restritas") { openAppDetails() }
        button(vg, "Não economizar bateria") { askBattery() }
        button(vg, "Ligar escuta \"NOVA\"") { NovaSettings.listenEnabled = true; startNova() }
        button(vg, "Desligar escuta") { NovaSettings.listenEnabled = false; OverlayService.refresh(this); updateVoiceUi() }
        label(
            vc,
            "Se a NOVA aparecer cinza em Acessibilidade: toque em \"Liberar config. restritas\", depois no menu ⋮ no canto de cima e em \"Permitir configurações restritas\". Volte e ative a NOVA em Acessibilidade.",
            12f
        )
        cmdInput = EditText(this).apply {
            hint = "Digite um comando (ex.: entre no YouTube)"
            setTextColor(Color.WHITE)
            setHintTextColor(textSoft)
            textSize = 15f
        }
        vc.addView(cmdInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val cg = grid(vc, 3)
        button(cg, "Executar") { runCommand(cmdInput.text.toString()); cmdInput.setText("") }
        button(cg, "Abrir o TikTok") { runCommand("entre no TikTok") }
        button(cg, "Que horas são?") { runCommand("que horas são") }

        // ---------- voz do proprietário ----------
        val own = section(col, "Minha voz (proprietário)")
        ownerStatus = label(own, "", 13f)
        label(
            own,
            "A NOVA aprende a sua voz com 5 frases, sem guardar gravações. Com \"Só minha voz\" ligado, comandos pessoais de outras vozes são recusados. A voz não é uma senha: ações sensíveis continuam pedindo confirmação.",
            12f
        )
        val og = grid(own, 2)
        button(og, "Cadastrar minha voz") { startEnrollment() }
        button(og, "Cancelar cadastro") { stopEnrollment(false) }
        button(og, "Só minha voz: ligar") {
            if (!SpeakerProfile.isEnrolled) toast("Cadastre sua voz primeiro.") else NovaSettings.ownerOnly = true
            updateVoiceUi()
        }
        button(og, "Qualquer voz: ligar") { NovaSettings.ownerOnly = false; updateVoiceUi() }
        button(og, "Apagar minha voz") { SpeakerProfile.clear(); NovaSettings.ownerOnly = false; updateVoiceUi() }
        seek(own, "Rigor do reconhecimento", 20, 90, (NovaSettings.ownerThreshold * 100).toInt(), { "$it%" }) {
            NovaSettings.ownerThreshold = it / 100f
        }
        label(own, "Modo de teste: fale qualquer frase com \"NOVA\" e veja abaixo de \"Comandos de voz\" o que ela ouviu e a semelhança com a sua voz.", 12f)

        // ---------- imagens ----------
        val imgs = section(col, "Criar imagens")
        label(imgs, "Peça por voz (\"NOVA, crie uma imagem de um dragão em 3D\") ou abra a tela de criação.", 13f)
        button(imgs, "Abrir criação de imagens") { ImagesActivity.openEmpty(this) }

        // ---------- conversa e personalidade ----------
        val br = section(col, "Conversa e personalidade")
        val nameInput = edit(br, "Como a NOVA deve te chamar", NovaSettings.userName)
        label(br, "Jeito de falar", 13f)
        val styleKeys = listOf("amigavel", "formal", "divertida")
        val styleSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item, listOf("Amigável", "Elegante e formal", "Divertida"))
                .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(styleKeys.indexOf(NovaSettings.style).coerceAtLeast(0))
        }
        br.addView(styleSpinner)
        val instrInput = edit(br, "Instruções de personalidade (opcional)", NovaSettings.customInstructions, 3)
        val keyInput = edit(br, "Chave do Gemini (opcional)", NovaSettings.geminiKey)
        keyInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        val modelInput = edit(br, "Modelo do Gemini", NovaSettings.geminiModel)
        label(
            br,
            "Sem chave, a NOVA conversa usando um serviço gratuito sem cadastro (mais lento). Com uma chave gratuita do Gemini (aistudio.google.com), a conversa fica melhor. O serviço escolhido tem regras próprias, que o app não consegue mudar.",
            12f
        )
        val bg = grid(br, 2)
        button(bg, "Salvar") {
            NovaSettings.userName = nameInput.text.toString()
            NovaSettings.style = styleKeys[styleSpinner.selectedItemPosition.coerceIn(0, 2)]
            NovaSettings.customInstructions = instrInput.text.toString()
            NovaSettings.geminiKey = keyInput.text.toString()
            NovaSettings.geminiModel = modelInput.text.toString()
            toast("Personalidade salva.")
        }
        button(bg, "Testar conversa") { runCommand("me conte uma curiosidade curta sobre o espaço") }

        // ---------- autonomia e permissões ----------
        val perm2 = section(col, "Autonomia e permissões")
        switch(perm2, "Pode abrir aplicativos", NovaSettings.permOpenApps) { NovaSettings.permOpenApps = it }
        switch(perm2, "Pode criar imagens", NovaSettings.permImages) { NovaSettings.permImages = it }
        switch(perm2, "Pode conversar com IA na internet", NovaSettings.permChat) { NovaSettings.permChat = it }
        switch(perm2, "Perguntar antes de abrir um app", NovaSettings.confirmBeforeOpen) { NovaSettings.confirmBeforeOpen = it }
        label(perm2, "A NOVA nunca faz compras e nunca envia mensagens sem você ligar a função e confirmar.", 12f)

        // ---------- modo ocupado ----------
        val busy = section(col, "Modo ocupado (ligações)")
        busyStatus = label(busy, "", 13f)
        label(
            busy,
            "O Android não deixa apps falarem dentro de uma ligação. No modo ocupado, a NOVA recusa a ligação, responde por SMS com a mensagem abaixo e depois te conta quem ligou. Funciona enquanto a NOVA estiver ativa.",
            12f
        )
        val busyMsg = edit(busy, "Mensagem enviada por SMS", NovaSettings.busyMessage, 3)
        val bz = grid(busy, 2)
        button(bz, "Permitir ligações e SMS") { requestPermissions(BusyMode.PERMISSIONS, 40) }
        button(bz, "Salvar mensagem") { NovaSettings.busyMessage = busyMsg.text.toString(); toast("Mensagem salva.") }
        button(bz, "Ligar modo ocupado") { confirmBusy() }
        button(bz, "Desligar") { NovaSettings.busyEnabled = false; updateVoiceUi() }
        button(bz, "Quem ligou?") { BusyMode.reportMissed(this) }

        // ---------- voz ----------
        val talk = section(col, "Conversa e voz")
        inputText = EditText(this).apply {
            setText(introText)
            setTextColor(Color.WHITE)
            setHintTextColor(textSoft)
            hint = "Digite o que a NOVA deve falar"
            minLines = 2
            textSize = 15f
        }
        talk.addView(inputText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val talkGrid = grid(talk, 3)
        button(talkGrid, "Falar") { say(inputText.text.toString()) }
        button(talkGrid, "Parar") { VoiceManager.stop() }
        button(talkGrid, "Apresentação") { say(introText) }
        button(talkGrid, "Abrindo o TikTok") { say("Claro, abrindo o TikTok.") }
        button(talkGrid, "Sons em O e U") { say("O ouriço comeu o ovo do outro com muito gosto.") }
        button(talkGrid, "Pausas") { say("Certo. Vou verificar, um momento... Pronto! Tudo funcionando.") }
        voiceStatus = label(talk, "", 12f)

        // ---------- expressões ----------
        val ex = section(col, "Expressões")
        val exGrid = grid(ex, 3)
        for (e in Expression.values()) {
            button(exGrid, e.label) {
                NovaCore.eyeMode = EyeMode.AUTO
                NovaCore.setExpression(e)
                showCaption("Expressão: ${e.label}")
            }
        }

        // ---------- olhos ----------
        val eyes = section(col, "Olhos (3 estados)")
        val eyesGrid = grid(eyes, 3)
        button(eyesGrid, "Abertos") { setEyes(EyeMode.OPEN) }
        button(eyesGrid, "Fechados") { setEyes(EyeMode.CLOSED) }
        button(eyesGrid, "Processando") { setEyes(EyeMode.PROCESSING) }
        button(eyesGrid, "Automático") { setEyes(EyeMode.AUTO) }
        button(eyesGrid, "Piscar agora") { NovaCore.blinkAll() }

        // ---------- boca ----------
        val mouth = section(col, "Boca (4 estados)")
        val mouthGrid = grid(mouth, 3)
        for (m in MouthShape.values()) {
            button(mouthGrid, m.label) {
                NovaCore.mouthOverride = m
                showCaption("Boca: ${m.label}")
            }
        }
        button(mouthGrid, "Automática") {
            NovaCore.mouthOverride = null
            showCaption("Boca automática")
        }

        // ---------- animações ----------
        val anim = section(col, "Animações")
        val animGrid = grid(anim, 3)
        for (m in Motion.values()) {
            button(animGrid, m.label) { runMotion(m) }
        }

        // ---------- testes ----------
        val tests = section(col, "Testes")
        button(tests, "▶ Teste automático completo") { runFullTest() }
        button(tests, "Voar até o alvo e tocar") { flyToTarget() }
        button(tests, "Parar testes") { stopTests(); showCaption("Testes parados") }

        // ---------- aparência ----------
        val look = section(col, "Aparência")
        seek(look, "Tamanho da NOVA flutuante", 80, 280, NovaSettings.avatarSizeDp, { "$it dp" }) {
            NovaSettings.avatarSizeDp = it
            OverlayService.overlay?.applySettings()
        }
        seek(look, "Opacidade do corpo (o rosto não muda)", 30, 100, (NovaSettings.bodyOpacity * 100).toInt(), { "$it%" }) {
            NovaSettings.bodyOpacity = it / 100f
            preview.bodyOpacity = NovaSettings.bodyOpacity
            OverlayService.overlay?.applySettings()
        }
        seek(look, "Brilho", 30, 100, (NovaSettings.glowLevel * 100).toInt(), { "$it%" }) {
            NovaSettings.glowLevel = it / 100f
        }

        // ---------- voz: configurações ----------
        val voice = section(col, "Voz da NOVA")
        label(voice, "O Android não informa se cada voz é feminina ou masculina. Escolha ouvindo o teste.", 12f)
        voiceSpinner = Spinner(this)
        voice.addView(voiceSpinner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        voiceSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val name = voiceNames.getOrNull(position) ?: return
                if (name != NovaSettings.voiceName) VoiceManager.selectVoice(name)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        seek(voice, "Velocidade", 60, 160, (NovaSettings.speechRate * 100).toInt(), { "${it}%" }) {
            NovaSettings.speechRate = it / 100f
            VoiceManager.applyRateAndPitch()
        }
        seek(voice, "Tom", 70, 150, (NovaSettings.speechPitch * 100).toInt(), { "${it}%" }) {
            NovaSettings.speechPitch = it / 100f
            VoiceManager.applyRateAndPitch()
        }
        val voiceGrid = grid(voice, 2)
        button(voiceGrid, "Testar voz") { say("Oi! Esta é a minha voz. Gostou?") }
        button(voiceGrid, "Instalar vozes") { openTtsInstall() }

        // ---------- próximas etapas ----------
        val next = section(col, "Sobre esta versão")
        label(
            next,
            "NOVA versão 1.0: avatar 3D, NOVA flutuante, palavra \"NOVA\" com o app fechado, " +
                "abrir apps voando até o ícone, voz do proprietário, imagens, conversa com IA, " +
                "personalidade, permissões e modo ocupado.\n" +
                "Reconhecimento de voz e da sua voz funcionam sem internet. Imagens e conversa usam a internet.",
            13f
        )
        return col
    }

    // ================================================================== ações

    private fun say(text: String) {
        if (text.isBlank()) return
        showCaption(text)
        if (!VoiceManager.speak(text)) {
            toast(VoiceManager.status)
        }
    }

    private fun setEyes(mode: EyeMode) {
        NovaCore.eyeMode = mode
        showCaption("Olhos: ${mode.label}")
    }

    private fun runMotion(m: Motion) {
        showCaption("Animação: ${m.label}")
        when (m) {
            Motion.IDLE -> {
                NovaCore.baseOverride = null
                NovaCore.waiting = false
                NovaCore.setProcessing(false)
                val home = homeCenter()
                previewFlight.flyTo(home.x, home.y, FlightController.Style.DECELERATE)
            }
            Motion.PROCESSING -> {
                NovaCore.setProcessing(true)
                handler.postDelayed({
                    NovaCore.setProcessing(false)
                    showCaption("Processamento concluído: os olhos voltam ao normal")
                }, 4500L)
            }
            Motion.SPEAKING -> say("Esta é a minha animação de fala. Repare na boca acompanhando a voz.")
            Motion.WAITING -> {
                NovaCore.waiting = true
                handler.postDelayed({ NovaCore.waiting = false }, 6000L)
            }
            Motion.FLY -> flyRandom(FlightController.Style.SMOOTH)
            Motion.ACCELERATE -> flyRandom(FlightController.Style.ACCELERATE)
            Motion.DECELERATE -> flyRandom(FlightController.Style.DECELERATE)
            Motion.TAP -> {
                preview.setTapDirection(0f, 1f)
                NovaCore.play(Motion.TAP, preview)
            }
            Motion.EXIT -> {
                NovaCore.play(Motion.EXIT, preview)
                handler.postDelayed({ NovaCore.play(Motion.ENTRY, preview) }, 1300L)
            }
            else -> NovaCore.play(m, preview)
        }
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Primeiro permita \"Exibir sobre outros apps\" para a NOVA.")
            openOverlaySettings()
            return
        }
        OverlayService.show(this)
    }

    private fun overlayTour() {
        val ow = OverlayService.overlay
        if (ow == null) {
            toast("Toque em \"Mostrar sobre os apps\" primeiro.")
            return
        }
        val b = ow.screenBounds()
        val points = listOf(
            PointF(b.width() * 0.25f, b.height() * 0.22f),
            PointF(b.width() * 0.72f, b.height() * 0.62f),
            PointF(b.width() * 0.45f, b.height() * 0.40f)
        )
        fun go(i: Int) {
            if (i >= points.size) {
                ow.returnToRest()
                return
            }
            val p = points[i]
            ow.flight.flyTo(p.x, p.y, FlightController.Style.SMOOTH) {
                handler.postDelayed({ go(i + 1) }, 350L)
            }
        }
        go(0)
    }

    private fun runFullTest() {
        stopTests()
        val steps = ArrayList<TestStep>()
        for (e in Expression.values()) {
            steps.add(TestStep("Expressão: ${e.label}", 1700L) {
                NovaCore.eyeMode = EyeMode.AUTO
                NovaCore.setExpression(e)
            })
        }
        steps.add(TestStep("Olhos: abertos", 1500L) {
            NovaCore.setExpression(Expression.NEUTRAL)
            NovaCore.eyeMode = EyeMode.OPEN
        })
        steps.add(TestStep("Olhos: piscar", 1200L) { NovaCore.blinkAll() })
        steps.add(TestStep("Olhos: fechados", 1600L) { NovaCore.eyeMode = EyeMode.CLOSED })
        steps.add(TestStep("Olhos: processando (3 bolinhas)", 2600L) { NovaCore.eyeMode = EyeMode.PROCESSING })
        steps.add(TestStep("Olhos: voltam ao normal", 1500L) { NovaCore.eyeMode = EyeMode.AUTO })
        for (m in MouthShape.values()) {
            steps.add(TestStep("Boca: ${m.label}", 1400L) { NovaCore.mouthOverride = m })
        }
        steps.add(TestStep("Boca: automática", 1000L) { NovaCore.mouthOverride = null })
        val oneShots = listOf(Motion.ATTENTION, Motion.APPROACH, Motion.RETREAT, Motion.SPIN, Motion.CELEBRATE, Motion.ERROR, Motion.TAP)
        for (m in oneShots) {
            val dur = if (m == Motion.APPROACH || m == Motion.RETREAT || m == Motion.SPIN || m == Motion.CELEBRATE) 2100L else 1400L
            steps.add(TestStep("Animação: ${m.label}", dur) {
                if (m == Motion.TAP) preview.setTapDirection(0f, 1f)
                NovaCore.play(m, preview)
            })
        }
        steps.add(TestStep("Animação: saída e entrada", 2400L) {
            NovaCore.play(Motion.EXIT, preview)
            handler.postDelayed({ NovaCore.play(Motion.ENTRY, preview) }, 900L)
        })
        steps.add(TestStep("Processamento (corpo + olhos)", 3200L) {
            NovaCore.setProcessing(true)
            handler.postDelayed({ NovaCore.setProcessing(false) }, 2800L)
        })
        steps.add(TestStep("Voo até o alvo e toque real", 5600L) { flyToTarget() })
        steps.add(TestStep("Fala com boca sincronizada", 6000L) {
            say("Teste concluído! Olhos, boca, expressões e movimentos estão funcionando.")
        })

        var at = 300L
        steps.forEachIndexed { i, step ->
            val r = Runnable {
                showCaption("Teste ${i + 1}/${steps.size} — ${step.label}")
                step.action()
            }
            testRunnables.add(r)
            handler.postDelayed(r, at)
            at += step.durationMs
        }
    }

    private fun stopTests() {
        testRunnables.forEach { handler.removeCallbacks(it) }
        testRunnables.clear()
        NovaCore.eyeMode = EyeMode.AUTO
        NovaCore.mouthOverride = null
        NovaCore.setExpression(Expression.NEUTRAL)
        NovaCore.setProcessing(false)
        NovaCore.baseOverride = null
    }

    // ================================================================== permissões e voz

    private fun openOverlaySettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (e2: Exception) {
                toast("Abra Configurações > Apps > NOVA > Exibir sobre outros apps")
            }
        }
    }

    private fun openTtsInstall() {
        try {
            startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))
        } catch (e: Exception) {
            toast("Abra Configurações > Acessibilidade > Saída de conversão de texto em voz")
        }
    }

    private fun updatePermissionStatus() {
        overlayStatus.text = if (Settings.canDrawOverlays(this)) {
            "✔ Exibir sobre outros apps: permitido"
        } else {
            "✖ Exibir sobre outros apps: ainda não permitido"
        }
        val ns = notifStatus
        if (ns != null && Build.VERSION.SDK_INT >= 33) {
            val ok = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            ns.text = if (ok) "✔ Notificações: permitidas" else "✖ Notificações: não permitidas (a NOVA funciona, só o aviso fica escondido)"
        }
    }

    private fun updateVoiceStatus() {
        if (::voiceStatus.isInitialized) voiceStatus.text = VoiceManager.status
    }

    private fun fillVoices() {
        val voices = VoiceManager.portugueseVoices()
        voiceNames = voices.map { it.name }
        val labels = if (voices.isEmpty()) {
            listOf("Nenhuma voz em português encontrada")
        } else {
            voices.mapIndexed { i, v ->
                "Voz ${i + 1} • ${v.name}" + if (v.isNetworkConnectionRequired) " (precisa de internet)" else ""
            }
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        voiceSpinner.adapter = adapter
        val idx = voiceNames.indexOf(NovaSettings.voiceName)
        voiceSpinner.setSelection(max(0, idx))
    }

    // ================================================================== voz, controle e modo ocupado

    private fun startNova() {
        if (!Settings.canDrawOverlays(this)) {
            toast("Primeiro permita \"Exibir sobre outros apps\" para a NOVA.")
            openOverlaySettings()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 20)
            return
        }
        OverlayService.show(this)
        handler.postDelayed({ updateVoiceUi() }, 600L)
    }

    private fun runCommand(text: String) {
        if (text.isBlank()) return
        showCaption(text)
        if (!OverlayService.isRunning && Settings.canDrawOverlays(this)) {
            OverlayService.show(this)
            handler.postDelayed({ CommandRouter.handle(applicationContext, text, fromVoice = false) }, 900L)
        } else {
            CommandRouter.handle(applicationContext, text, fromVoice = false)
        }
    }

    private fun openAccessibility() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Procure \"NOVA\" na lista e ative.")
        } catch (e: Exception) {
            toast("Abra Configurações > Acessibilidade > NOVA")
        }
    }

    private fun openAppDetails() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            toast("Toque no menu ⋮ no canto de cima e em \"Permitir configurações restritas\".")
        } catch (e: Exception) {
        }
    }

    private fun askBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (e2: Exception) {}
        }
    }

    private fun confirmBusy() {
        if (!BusyMode.isSupported(this)) { toast("Este aparelho não recebe ligações de celular."); return }
        if (!BusyMode.hasPermissions(this)) { requestPermissions(BusyMode.PERMISSIONS, 40); return }
        AlertDialog.Builder(this)
            .setTitle("Ligar o modo ocupado?")
            .setMessage("A NOVA vai recusar as ligações recebidas e responder por SMS com a sua mensagem, enquanto estiver ativa.")
            .setPositiveButton("Ligar") { _, _ ->
                NovaSettings.busyEnabled = true
                startNova()
                updateVoiceUi()
                NovaCore.say("Modo ocupado ligado. Eu cuido das ligações.", Expression.SATISFIED)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun startEnrollment() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 20)
            return
        }
        NovaSettings.listenEnabled = true
        startNova()
        SpeakerProfile.startEnrollment()
        enrollStep = 0
        OverlayService.enrollment = { vec, _ -> runOnUiThread { onEnrollHeard(vec) } }
        showEnrollPrompt()
    }

    private fun showEnrollPrompt() {
        val msg = "Cadastro ${enrollStep + 1}/${enrollPhrases.size}: diga \"${enrollPhrases[enrollStep]}\""
        showCaption(msg)
        ownerStatus.text = msg
    }

    private fun onEnrollHeard(vec: FloatArray?) {
        if (enrollStep < 0) return
        if (vec == null) {
            showCaption("Não captei bem. Repita: \"${enrollPhrases[enrollStep]}\"")
            return
        }
        if (SpeakerProfile.addSample(vec) || enrollStep >= enrollPhrases.size - 1) {
            stopEnrollment(true)
        } else {
            enrollStep++
            showEnrollPrompt()
        }
    }

    private fun stopEnrollment(save: Boolean) {
        OverlayService.enrollment = null
        val wasActive = enrollStep >= 0
        enrollStep = -1
        if (save && SpeakerProfile.finishEnrollment()) {
            NovaCore.say("Pronto! Aprendi a sua voz.", Expression.SATISFIED)
        } else if (wasActive) {
            showCaption("Cadastro de voz cancelado")
        }
        updateVoiceUi()
    }

    private fun updateVoiceUi() {
        if (!::micStatus.isInitialized) return
        val mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        micStatus.text = if (mic) "✔ Microfone: permitido" else "✖ Microfone: não permitido"
        accStatus.text = if (NovaAccessibilityService.isOn) "✔ Controle (Acessibilidade): ativo" else "✖ Controle (Acessibilidade): desativado. Sem ele, a NOVA abre apps pela lista, sem voar até o ícone."
        listenStatus.text = when {
            !NovaSettings.listenEnabled -> "Escuta \"NOVA\": desligada"
            !OverlayService.isRunning -> "Escuta \"NOVA\": toque em \"Ligar escuta\""
            else -> "Escuta: ${OverlayService.listenStatus}"
        }
        val heard = OverlayService.lastHeard
        val sim = OverlayService.lastSimilarity
        heardStatus.text = if (heard.isBlank()) "Ainda não ouvi nada." else
            "Ouvi: \"$heard\"" + if (sim >= 0f) " • semelhança com sua voz: ${(sim * 100).toInt()}%" else ""
        if (enrollStep < 0) {
            ownerStatus.text = when {
                !SpeakerProfile.isEnrolled -> "Voz do proprietário: não cadastrada"
                NovaSettings.ownerOnly -> "✔ Voz cadastrada • só obedece à sua voz"
                else -> "✔ Voz cadastrada • obedece a qualquer voz"
            }
        }
        busyStatus.text = when {
            !BusyMode.isSupported(this) -> "Este aparelho não recebe ligações de celular."
            !BusyMode.hasPermissions(this) -> "✖ Faltam permissões de ligação e SMS"
            NovaSettings.busyEnabled -> "✔ Modo ocupado ligado"
            else -> "Modo ocupado desligado"
        }
    }

    // ================================================================== construção da interface

    private fun edit(parent: LinearLayout, title: String, value: String, lines: Int = 1): EditText {
        label(parent, title, 13f)
        val e = EditText(this).apply {
            setText(value)
            setTextColor(Color.WHITE)
            setHintTextColor(textSoft)
            textSize = 15f
            if (lines > 1) minLines = lines
        }
        parent.addView(e, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return e
    }

    private fun switch(parent: LinearLayout, title: String, value: Boolean, onChange: (Boolean) -> Unit) {
        val sw = Switch(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 15f
            isChecked = value
            setPadding(0, dp(8), 0, dp(8))
            setOnCheckedChangeListener { _, checked -> onChange(checked) }
        }
        parent.addView(sw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    private fun section(parent: LinearLayout, title: String): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.rgb(0x0C, 0x11, 0x31))
                setStroke(dp(1), Color.rgb(0x1F, 0x2A, 0x6B))
            }
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.setMargins(0, dp(8), 0, dp(8))
        parent.addView(card, lp)
        card.addView(TextView(this).apply {
            text = title
            setTextColor(cyan)
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        })
        return card
    }

    private fun label(parent: LinearLayout, text: String, size: Float = 14f): TextView {
        val tv = TextView(this).apply {
            this.text = text
            setTextColor(textSoft)
            textSize = size
            setPadding(0, dp(3), 0, dp(3))
        }
        parent.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return tv
    }

    private fun grid(parent: LinearLayout, cols: Int): GridLayout {
        val g = GridLayout(this)
        g.columnCount = cols
        parent.addView(g, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return g
    }

    private fun buttonBackground(): Drawable {
        val shape = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(Color.rgb(0x14, 0x1B, 0x4A))
            setStroke(dp(1), Color.rgb(0x3A, 0x5B, 0xFF))
        }
        return RippleDrawable(ColorStateList.valueOf(Color.argb(0x55, 0x3E, 0xE8, 0xFF)), shape, null)
    }

    private fun button(parent: ViewGroup, text: String, onClick: () -> Unit): Button {
        val b = Button(this).apply {
            this.text = text
            isAllCaps = false
            setTextColor(Color.WHITE)
            textSize = 14f
            background = buttonBackground()
            stateListAnimator = null
            minHeight = dp(46)
            minimumHeight = dp(46)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener { onClick() }
        }
        if (parent is GridLayout) {
            val lp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            )
            lp.width = 0
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            lp.setMargins(dp(4), dp(4), dp(4), dp(4))
            parent.addView(b, lp)
        } else {
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, dp(4), 0, dp(4))
            parent.addView(b, lp)
        }
        return b
    }

    private fun seek(
        parent: LinearLayout, title: String, minValue: Int, maxValue: Int, value: Int,
        format: (Int) -> String, onChange: (Int) -> Unit
    ) {
        val tv = label(parent, "$title: ${format(value)}", 13f)
        val sb = SeekBar(this)
        sb.min = minValue
        sb.max = maxValue
        sb.progress = value.coerceIn(minValue, maxValue)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tv.text = "$title: ${format(progress)}"
                if (fromUser) onChange(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        parent.addView(sb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** Android 15+: o app desenha atrás das barras do sistema; aqui damos o espaço certo. */
    private fun applySystemBarInsets(root: View) {
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom
                )
            }
            insets
        }
        root.requestApplyInsets()
    }
}
