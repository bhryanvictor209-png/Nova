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

    private fun askGemini(question: String, past: List<Pair<String, String>>): String {
        val model = NovaSettings.geminiModel
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val contents = JSONArray()
        for ((role, text) in past) {
            contents.put(JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text))))
        }
        contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", question))))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt()))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("maxOutputTokens", 400).put("temperature", 0.8))
        val conn = url.openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 30000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("x-goog-api-key", NovaSettings.geminiKey)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try { JSONObject(text).optJSONObject("error")?.optString("message") } catch (e: Exception) { null }
                throw RuntimeException("Gemini respondeu erro $code${if (msg.isNullOrBlank()) "" else ": $msg"}")
            }
            val json = JSONObject(text)
            val parts = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) for (i in 0 until parts.length()) sb.append(parts.optJSONObject(i)?.optString("text", "") ?: "")
            return sb.toString()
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
