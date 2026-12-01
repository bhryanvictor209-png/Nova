package com.nova.assistant.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.nova.assistant.avatar.Expression
import com.nova.assistant.avatar.Motion
import com.nova.assistant.core.NovaCore
import com.nova.assistant.images.ImageGenerator
import com.nova.assistant.settings.NovaSettings
import java.io.File

/** Tela de criação de imagens (por texto ou pelos comandos de voz). */
class ImagesActivity : Activity() {

    companion object {
        private const val EXTRA_PROMPT = "prompt"
        private const val EXTRA_STYLE = "style"
        private const val EXTRA_RATIO = "ratio"
        private const val EXTRA_MODE = "mode" // "new", "again", "change"
        private const val EXTRA_CHANGE = "change"

        fun open(context: Context, prompt: String, style: String, ratio: String) = start(context) {
            putExtra(EXTRA_MODE, "new"); putExtra(EXTRA_PROMPT, prompt); putExtra(EXTRA_STYLE, style); putExtra(EXTRA_RATIO, ratio)
        }

        fun openAgain(context: Context) = start(context) { putExtra(EXTRA_MODE, "again") }

        fun openChange(context: Context, change: String) = start(context) { putExtra(EXTRA_MODE, "change"); putExtra(EXTRA_CHANGE, change) }

        fun openEmpty(context: Context) = start(context) {}

        private fun start(context: Context, fill: Intent.() -> Unit) {
            val i = Intent(context, ImagesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            i.fill()
            try { context.startActivity(i) } catch (e: Exception) {}
        }
    }

    private val cyan = Color.rgb(0x3E, 0xE8, 0xFF)
    private val soft = Color.rgb(0xB9, 0xC3, 0xF0)
    private lateinit var prompt: EditText
    private lateinit var styleSpinner: Spinner
    private lateinit var ratioSpinner: Spinner
    private lateinit var change: EditText
    private lateinit var result: ImageView
    private lateinit var status: TextView
    private lateinit var history: GridLayout
    private var current: ImageGenerator.Item? = null
    private val styleKeys = ImageGenerator.STYLES.keys.toList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(32)) }
        col.addView(TextView(this).apply { text = "Criar imagens"; setTextColor(Color.WHITE); textSize = 24f; typeface = Typeface.DEFAULT_BOLD })
        label(col, "Descreva a imagem. Também dá para pedir por voz: \"NOVA, crie uma imagem de um dragão em 3D\".")
        prompt = EditText(this).apply { hint = "Ex.: um gato astronauta perto da Lua"; setTextColor(Color.WHITE); setHintTextColor(soft); minLines = 2; textSize = 16f }
        col.addView(prompt, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        label(col, "Estilo")
        styleSpinner = Spinner(this).apply { adapter = spinnerAdapter(ImageGenerator.STYLES.values.toList()) }
        col.addView(styleSpinner)
        label(col, "Proporção")
        ratioSpinner = Spinner(this).apply { adapter = spinnerAdapter(ImageGenerator.RATIOS) }
        col.addView(ratioSpinner)
        val g = grid(col, 2)
        button(g, "Criar") { create(ImageGenerator.newRequest(prompt.text.toString(), styleKeys[styleSpinner.selectedItemPosition], ImageGenerator.RATIOS[ratioSpinner.selectedItemPosition])) }
        button(g, "Nova versão") { again() }
        label(col, "Pedir alteração na última imagem")
        change = EditText(this).apply { hint = "Ex.: deixe o fundo roxo"; setTextColor(Color.WHITE); setHintTextColor(soft); textSize = 16f }
        col.addView(change, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        button(col, "Alterar") { applyChange(change.text.toString()) }
        status = label(col, "")
        result = ImageView(this).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER }
        col.addView(result, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        button(col, "Salvar na galeria") { saveCurrent() }
        label(col, "Serviço gratuito Pollinations: sem conta e sem custo. Pode ficar lento ou fora do ar; quando acontecer, a NOVA avisa. Não há limite de imagens no app.", 12f)
        col.addView(TextView(this).apply { text = "Histórico"; setTextColor(cyan); textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(16), 0, dp(6)) })
        history = grid(col, 3)
        button(col, "Apagar histórico") { ImageGenerator.clearHistory(this); refreshHistory() }

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.rgb(0x07, 0x0A, 0x1F)); addView(col) }
        setContentView(scroll)
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            }
            insets
        }
        refreshHistory()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() { super.onResume(); NovaCore.appInForeground = true }
    override fun onPause() { NovaCore.appInForeground = false; super.onPause() }

    private fun handleIntent(i: Intent?) {
        when (i?.getStringExtra(EXTRA_MODE)) {
            "new" -> {
                val p = i.getStringExtra(EXTRA_PROMPT) ?: ""
                val s = i.getStringExtra(EXTRA_STYLE) ?: "livre"
                val r = i.getStringExtra(EXTRA_RATIO) ?: "1:1"
                prompt.setText(p)
                styleSpinner.setSelection(styleKeys.indexOf(s).coerceAtLeast(0))
                ratioSpinner.setSelection(ImageGenerator.RATIOS.indexOf(r).coerceAtLeast(0))
                create(ImageGenerator.newRequest(p, s, r))
            }
            "again" -> again()
            "change" -> applyChange(i.getStringExtra(EXTRA_CHANGE) ?: "")
        }
    }

    private fun create(r: ImageGenerator.Request) {
        if (!NovaSettings.permImages) { toast("Criar imagens está desligado nas permissões."); return }
        if (r.prompt.isBlank()) { toast("Descreva a imagem primeiro."); return }
        if (ImageGenerator.busy) { toast("Já estou criando uma imagem. Um momento."); return }
        status.text = "Criando a imagem… isso pode levar alguns segundos."
        NovaCore.setProcessing(true)
        ImageGenerator.generate(this, r) { item, error ->
            NovaCore.setProcessing(false)
            if (item != null) {
                show(item)
                refreshHistory()
                status.text = "Pronto: ${item.request.prompt}"
                NovaCore.play(Motion.CELEBRATE)
                NovaCore.say("Pronto! Olha a imagem que eu criei.", Expression.EXCITED)
            } else {
                status.text = "Não consegui criar a imagem: $error"
                NovaCore.play(Motion.ERROR)
                NovaCore.say("Não consegui criar a imagem agora. O serviço gratuito pode estar fora do ar, ou estamos sem internet.", Expression.SAD)
            }
        }
    }

    private fun again() {
        val l = ImageGenerator.last ?: run { toast("Ainda não criei nenhuma imagem."); return }
        create(ImageGenerator.newRequest(l.prompt, l.style, l.ratio))
    }

    private fun applyChange(what: String) {
        val l = ImageGenerator.last ?: run { toast("Ainda não criei nenhuma imagem."); return }
        if (what.isBlank()) return
        change.setText("")
        create(ImageGenerator.Request("${l.prompt}, $what", l.style, l.ratio, l.seed))
    }

    private fun show(item: ImageGenerator.Item) {
        current = item
        ImageGenerator.select(item.request)
        val bmp = BitmapFactory.decodeFile(item.file.absolutePath)
        if (bmp != null) result.setImageBitmap(bmp)
    }

    private fun saveCurrent() {
        val item = current ?: run { toast("Nenhuma imagem para salvar."); return }
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 30)
            return
        }
        toast(if (ImageGenerator.saveToGallery(this, item.file)) "Salva na galeria (Imagens/NOVA)." else "Não consegui salvar na galeria.")
    }

    private fun refreshHistory() {
        history.removeAllViews()
        for (item in ImageGenerator.history(this)) {
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(thumb(item.file))
                setOnClickListener { show(item); prompt.setText(item.request.prompt) }
            }
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f))
            lp.width = 0
            lp.height = dp(110)
            lp.setMargins(dp(3), dp(3), dp(3), dp(3))
            history.addView(iv, lp)
        }
    }

    private fun thumb(f: File) = BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = 4 })

    // ------------------------------------------------------------ construção da interface

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun spinnerAdapter(items: List<String>): ArrayAdapter<String> =
        ArrayAdapter(this, android.R.layout.simple_spinner_item, items).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

    private fun label(parent: LinearLayout, s: String, size: Float = 14f): TextView {
        val tv = TextView(this).apply { text = s; setTextColor(soft); textSize = size; setPadding(0, dp(6), 0, dp(4)) }
        parent.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return tv
    }

    private fun grid(parent: LinearLayout, cols: Int): GridLayout {
        val g = GridLayout(this)
        g.columnCount = cols
        parent.addView(g, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return g
    }

    private fun button(parent: ViewGroup, text: String, onClick: () -> Unit): Button {
        val b = Button(this).apply {
            this.text = text
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(Color.rgb(0x14, 0x1B, 0x4A)); setStroke(dp(1), Color.rgb(0x3A, 0x5B, 0xFF)) }
            setOnClickListener { onClick() }
        }
        if (parent is GridLayout) {
            val lp = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f))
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
}
