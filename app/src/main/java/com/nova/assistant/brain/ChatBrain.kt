package com.nova.assistant.brain

import android.os.Handler
import android.os.Looper
import com.nova.assistant.settings.NovaSettings
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Conversa da NOVA com uma IA na internet.
 *
 *  - Sem chave: usa o serviço gratuito Pollinations (sem cadastro; pode ser lento ou instável).
 *  - Com chave do Gemini (opcional, nas configurações): usa o Gemini do Google (plano gratuito com limite diário).
 *
 * A personalidade vem das configurações do proprietário. O serviço de IA escolhido
 * tem regras próprias, que o app não consegue remover.
 */
object ChatBrain {

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val history = ArrayList<Pair<String, String>>() // ("user"|"model", texto)

    val usingGemini: Boolean get() = NovaSettings.geminiKey.isNotBlank()

    fun reset() = synchronized(history) { history.clear() }

    /** Pergunta à IA. [done] recebe (resposta, erro) na thread principal. */
    fun ask(question: String, done: (String?, String?) -> Unit) {
        val snapshot = synchronized(history) { history.toList() }
        worker.execute {
            val result = try {
                val answer = if (usingGemini) askGemini(question, snapshot) else askFree(question, snapshot)
                val clean = cleanForSpeech(answer)
                if (clean.isBlank()) null to "A IA não respondeu nada." else clean to null
            } catch (e: Exception) {
                null to (e.message ?: "falha de conexão")
            }
            result.first?.let { a ->
                synchronized(history) {
                    history.add("user" to question)
                    history.add("model" to a)
                    while (history.size > 12) history.removeAt(0)
                }
            }
            main.post { done(result.first, result.second) }
        }
    }

    /** O que o Gemini entendeu do pedido. */
    data class Smart(val action: String, val app: String?, val where: String?, val term: String?, val answer: String?)

    /**
     * Pedido que os comandos prontos não entenderam: o Gemini interpreta (mesmo com erros
     * de reconhecimento de voz) e diz se é para abrir um app, pesquisar, criar imagem ou responder.
     */
    fun askSmart(question: String, apps: List<String>, done: (Smart?, String?) -> Unit) {
        if (!usingGemini) {
            ask(question) { a, e -> done(a?.let { Smart("responder", null, null, null, it) }, e) }
            return
        }
        val snapshot = synchronized(history) { history.toList() }
        worker.execute {
            var smart: Smart? = null
            var error: String? = null
            try {
                val system = systemPrompt() + "\n\n" +
                    "Você também controla o tablet. O pedido veio de reconhecimento de voz e pode ter palavras erradas: " +
                    "descubra a intenção mais provável. Responda SOMENTE com um JSON em um destes formatos:\n" +
                    "{\"acao\":\"abrir_app\",\"app\":\"<nome exato de um app da lista>\"}\n" +
                    "{\"acao\":\"pesquisar\",\"onde\":\"youtube|google|tiktok|spotify|mapa|play store\",\"termo\":\"<o que pesquisar>\"}\n" +
                    "{\"acao\":\"imagem\",\"termo\":\"<descrição da imagem>\"}\n" +
                    "{\"acao\":\"responder\",\"texto\":\"<sua resposta falada, curta, em português>\"}\n" +
                    "Apps instalados: " + apps.take(120).joinToString(", ")
                val raw = askGemini(question, snapshot, system, json = true)
                val o = try { JSONObject(raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()) } catch (e: Exception) { null }
                smart = if (o == null) {
                    Smart("responder", null, null, null, cleanForSpeech(raw))
                } else {
                    Smart(
                        o.optString("acao", "responder"),
                        o.optString("app").takeIf { it.isNotBlank() },
                        o.optString("onde").takeIf { it.isNotBlank() },
                        o.optString("termo").takeIf { it.isNotBlank() },
                        o.optString("texto").takeIf { it.isNotBlank() }?.let { cleanForSpeech(it) }
                    )
                }
                val said = smart?.answer
                if (said != null) synchronized(history) {
                    history.add("user" to question)
                    history.add("model" to said)
                    while (history.size > 12) history.removeAt(0)
                }
            } catch (e: Exception) {
                error = e.message ?: "falha de conexão"
            }
            main.post { done(smart, error) }
        }
    }

    private fun systemPrompt(): String {
        val name = NovaSettings.userName
        val style = when (NovaSettings.style) {
            "formal" -> "elegante e formal"
            "divertida" -> "divertida, leve e bem-humorada"
            else -> "amigável, calorosa e inteligente"
        }
        val sb = StringBuilder()
        sb.append("Você é a NOVA, uma assistente pessoal tecnológica com a forma de uma esfera robótica flutuante, ")
        sb.append("que vive no tablet Android")
        if (name.isNotBlank()) sb.append(" de ").append(name)
        sb.append(". Seu jeito é ").append(style).append(". ")
        sb.append("Responda sempre em português do Brasil, de forma curta (no máximo 3 frases), porque sua resposta será falada em voz alta. ")
        sb.append("Não use listas, emojis nem formatação. ")
        sb.append("Não diga que abriu aplicativos, enviou mensagens ou fez ações no aparelho: essas ações são feitas por comandos separados.")
        val custom = NovaSettings.customInstructions.trim()
        if (custom.isNotEmpty()) sb.append(" Instruções do proprietário: ").append(custom)
        return sb.toString()
    }

    /** Como a chave é enviada: 0 = cabeçalho x-goog-api-key, 1 = ?key=, 2 = Authorization: Bearer. */
    @Volatile private var authMode = 0

    private fun askGemini(question: String, past: List<Pair<String, String>>, system: String = systemPrompt(), json: Boolean = false): String {
        val contents = JSONArray()
        for ((role, text) in past) {
            contents.put(JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text))))
        }
        contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", question))))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put(
                "generationConfig",
                JSONObject().put("maxOutputTokens", 500).put("temperature", 0.7).also {
                    if (json) it.put("responseMimeType", "application/json")
                }
            )
            .toString()

        var model = NovaSettings.geminiModel.removePrefix("models/")
        var res = generate(model, body, authMode)
        // Chave nova (formato "AQ.") ou antiga: tenta os jeitos de enviar a chave até um funcionar.
        if (res.first == 401 || res.first == 403) {
            for (mode in listOf(0, 1, 2)) {
                if (mode == authMode) continue
                val r = generate(model, body, mode)
                if (r.first != 401 && r.first != 403) { authMode = mode; res = r; break }
            }
        }
        // Modelo não existe mais: descobre um modelo "flash" disponível para a sua chave.
        if (res.first == 404 || (res.first == 400 && res.second.contains("model", ignoreCase = true) && res.second.contains("not", ignoreCase = true))) {
            val found = discoverModel()
            if (found != null && found != model) {
                model = found
                NovaSettings.geminiModel = found
                res = generate(model, body, authMode)
            }
        }
        val (code, text) = res
        if (code !in 200..299) {
            val msg = try { JSONObject(text).optJSONObject("error")?.optString("message") } catch (e: Exception) { null }
            throw RuntimeException("Gemini respondeu erro $code${if (msg.isNullOrBlank()) "" else ": " + msg.take(160)}")
        }
        val json = JSONObject(text)
        val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        val sb = StringBuilder()
        if (parts != null) for (i in 0 until parts.length()) {
            val p = parts.optJSONObject(i) ?: continue
            if (!p.optBoolean("thought", false)) sb.append(p.optString("text", ""))
        }
        return sb.toString()
    }

    private fun open(url: String, mode: Int): HttpURLConnection {
        val key = NovaSettings.geminiKey
        val full = if (mode == 1) url + (if (url.contains("?")) "&" else "?") + "key=" + java.net.URLEncoder.encode(key, "UTF-8") else url
        val conn = URL(full).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 40000
        when (mode) {
            0 -> conn.setRequestProperty("x-goog-api-key", key)
            2 -> conn.setRequestProperty("Authorization", "Bearer $key")
        }
        return conn
    }

    private fun readAll(conn: HttpURLConnection): Pair<Int, String> {
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        return code to text
    }

    private fun generate(model: String, body: String, mode: Int): Pair<Int, String> {
        val conn = open("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent", mode)
        try {
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            return readAll(conn)
        } finally {
            conn.disconnect()
        }
    }

    /** Lista os modelos da sua chave e escolhe um "flash" que converse (generateContent). */
    private fun discoverModel(): String? {
        val conn = open("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200", authMode)
        try {
            val (code, text) = readAll(conn)
            if (code !in 200..299) return null
            val arr = JSONObject(text).optJSONArray("models") ?: return null
            val names = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val methods = m.optJSONArray("supportedGenerationMethods")
                var ok = false
                if (methods != null) for (j in 0 until methods.length()) if (methods.optString(j) == "generateContent") ok = true
                if (ok) names.add(m.optString("name").removePrefix("models/"))
            }
            val bad = listOf("image", "tts", "live", "embedding", "audio", "vision", "exp", "preview", "learnlm", "gemma")
            return names.firstOrNull { n -> n.contains("flash") && !n.contains("lite") && bad.none { n.contains(it) } }
                ?: names.firstOrNull { n -> n.contains("flash") && bad.none { n.contains(it) } }
                ?: names.firstOrNull { n -> n.startsWith("gemini") }
        } catch (e: Exception) {
            return null
        } finally {
            conn.disconnect()
        }
    }

    /** Serviço gratuito sem chave (Pollinations, endpoint antigo compatível com OpenAI). */
    private fun askFree(question: String, past: List<Pair<String, String>>): String {
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt()))
        for ((role, text) in past) {
            messages.put(JSONObject().put("role", if (role == "user") "user" else "assistant").put("content", text))
        }
        messages.put(JSONObject().put("role", "user").put("content", question))
        val body = JSONObject().put("model", "openai-fast").put("messages", messages)
        val conn = URL("https://text.pollinations.ai/openai").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 60000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw RuntimeException("o serviço gratuito respondeu erro $code")
            val json = try { JSONObject(text) } catch (e: Exception) { return text }
            val content = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content", "") ?: ""
            if (content.isBlank()) throw RuntimeException("o serviço gratuito não respondeu")
            return content
        } finally {
            conn.disconnect()
        }
    }

    private fun cleanForSpeech(s: String): String =
        s.replace(Regex("[*#_`>]+"), "").replace(Regex("\\s+"), " ").trim().take(700)
}
