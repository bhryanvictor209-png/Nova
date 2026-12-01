package com.nova.assistant.images

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * Criação de imagens a partir de uma descrição.
 * Usa o serviço gratuito Pollinations (sem conta e sem custo). Ele pode ficar lento
 * ou fora do ar; quando isso acontece, a NOVA avisa. O app não limita quantas imagens você cria.
 * As imagens ficam guardadas no histórico do app; salvar na galeria é opcional.
 */
object ImageGenerator {

    data class Request(val prompt: String, val style: String, val ratio: String, val seed: Int)
    data class Item(val request: Request, val file: File)

    val STYLES: LinkedHashMap<String, String> = linkedMapOf(
        "livre" to "Livre", "realista" to "Realista", "3d" to "3D", "desenho" to "Desenho animado",
        "anime" to "Anime", "personagem" to "Personagem", "cenario" to "Cenário", "logotipo" to "Logotipo"
    )
    val RATIOS = listOf("1:1", "16:9", "9:16", "4:3", "3:4")

    private val hints = mapOf(
        "realista" to "photorealistic, highly detailed, natural light",
        "3d" to "3D render, glossy materials, studio lighting",
        "desenho" to "cartoon illustration, vibrant colors, clean lines",
        "anime" to "anime style illustration",
        "personagem" to "character design, full body, clean background",
        "cenario" to "wide landscape scenery, cinematic lighting",
        "logotipo" to "minimalist flat vector logo, centered, plain background"
    )
    private val sizes = mapOf("1:1" to (1024 to 1024), "16:9" to (1344 to 768), "9:16" to (768 to 1344), "4:3" to (1152 to 864), "3:4" to (864 to 1152))

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile var last: Request? = null
        private set
    @Volatile var busy = false
        private set

    fun newRequest(prompt: String, style: String, ratio: String) = Request(prompt.trim(), style, ratio, Random.nextInt(1, 1_000_000_000))

    fun url(r: Request): String {
        val (w, h) = sizes[r.ratio] ?: (1024 to 1024)
        val full = listOf(r.prompt, hints[r.style] ?: "").filter { it.isNotBlank() }.joinToString(", ")
        val enc = URLEncoder.encode(full, "UTF-8").replace("+", "%20")
        return "https://image.pollinations.ai/prompt/$enc?width=$w&height=$h&seed=${r.seed}&nologo=true"
    }

    /** Gera a imagem. [done] recebe (item, erro) na thread principal. */
    fun generate(context: Context, r: Request, done: (Item?, String?) -> Unit) {
        last = r
        busy = true
        val app = context.applicationContext
        worker.execute {
            var item: Item? = null
            var error: String? = null
            try {
                val conn = URL(url(r)).openConnection() as HttpURLConnection
                try {
                    conn.connectTimeout = 20000
                    conn.readTimeout = 120000
                    val code = conn.responseCode
                    if (code !in 200..299) throw RuntimeException("o serviço respondeu erro $code")
                    val bytes = conn.inputStream.use { it.readBytes() }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        ?: throw RuntimeException("o serviço não devolveu uma imagem")
                    val dir = File(app.filesDir, "imagens").apply { mkdirs() }
                    val file = File(dir, "nova_${System.currentTimeMillis()}.jpg")
                    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                    item = Item(r, file)
                    addToHistory(app, item)
                } finally {
                    conn.disconnect()
                }
            } catch (e: Exception) {
                error = e.message ?: "sem conexão"
            }
            main.post {
                busy = false
                done(item, error)
            }
        }
    }

    // ------------------------------------------------------------ histórico

    private fun prefs(context: Context) = context.getSharedPreferences("nova_images", Context.MODE_PRIVATE)

    private fun addToHistory(context: Context, item: Item) {
        synchronized(this) {
            val arr = try { JSONArray(prefs(context).getString("history", "[]")) } catch (e: Exception) { JSONArray() }
            val o = JSONObject()
                .put("prompt", item.request.prompt).put("style", item.request.style)
                .put("ratio", item.request.ratio).put("seed", item.request.seed).put("file", item.file.absolutePath)
            val out = JSONArray().put(o)
            for (i in 0 until arr.length()) out.put(arr.get(i))
            prefs(context).edit().putString("history", out.toString()).apply()
        }
    }

    fun history(context: Context): List<Item> {
        val arr = try { JSONArray(prefs(context).getString("history", "[]")) } catch (e: Exception) { JSONArray() }
        val list = ArrayList<Item>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val f = File(o.optString("file"))
            if (!f.exists()) continue
            list.add(Item(Request(o.optString("prompt"), o.optString("style", "livre"), o.optString("ratio", "1:1"), o.optInt("seed")), f))
        }
        return list
    }

    fun clearHistory(context: Context) {
        history(context).forEach { it.file.delete() }
        prefs(context).edit().putString("history", "[]").apply()
    }

    fun select(r: Request) { last = r }

    /** Salva na galeria (pasta Imagens/NOVA). No Android 9 ou anterior precisa de permissão de armazenamento. */
    fun saveToGallery(context: Context, file: File): Boolean {
        return try {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/NOVA")
            }
            if (Build.VERSION.SDK_INT >= 29) {
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: return false
                true
            } else {
                val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return false
                @Suppress("DEPRECATION")
                MediaStore.Images.Media.insertImage(resolver, bmp, file.name, "Criada pela NOVA") != null
            }
        } catch (e: Exception) {
            false
        }
    }
}
