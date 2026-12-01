package com.nova.assistant.control

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import java.text.Normalizer
import kotlin.math.max
import kotlin.math.min

/**
 * Descobre quais aplicativos estão instalados e encontra o app que o usuário pediu,
 * mesmo quando o reconhecimento de voz escreve o nome "do jeito que se fala"
 * (ex.: "tique toque" -> TikTok).
 */
object AppResolver {

    data class AppInfo(val label: String, val pkg: String)

    private var cache: List<AppInfo> = emptyList()
    private var cacheTime = 0L

    /** Apelidos falados -> nome do app (como aparece no Android, sem acentos). */
    private val aliases: Map<String, List<String>> = mapOf(
        "tiktok" to listOf("tiktok", "tik tok", "tic toc", "tique toque", "tique toc", "tic tac", "tiquetoque", "tick tock", "ticktock"),
        "youtube" to listOf("youtube", "you tube", "iutubi", "iutube", "yutube", "iu tubi", "iu tube"),
        "whatsapp" to listOf("whatsapp", "whats app", "zap", "zapzap", "zap zap", "uatsap", "watsap", "uats app", "whats"),
        "instagram" to listOf("instagram", "insta", "instagran"),
        "spotify" to listOf("spotify", "espotifai", "spotifai", "espotify"),
        "maps" to listOf("maps", "mapa", "mapas", "google maps"),
        "netflix" to listOf("netflix", "netiflix", "netflics", "net flix"),
        "chrome" to listOf("chrome", "crome", "navegador", "google chrome"),
        "camera" to listOf("camera", "cameras"),
        "configuracoes" to listOf("configuracoes", "configuracao", "ajustes", "configurar"),
        "galeria" to listOf("galeria", "fotos", "minhas fotos"),
        "play store" to listOf("play store", "playstore", "loja de apps", "google play"),
        "gmail" to listOf("gmail", "email", "e mail", "meu email"),
        "telefone" to listOf("telefone", "discador"),
        "mensagens" to listOf("mensagens", "sms"),
        "calculadora" to listOf("calculadora"),
        "relogio" to listOf("relogio", "despertador", "alarme"),
        "calendario" to listOf("calendario", "agenda")
    )

    /** Lista os apps que aparecem na tela inicial (com cache de 1 minuto). */
    fun apps(context: Context): List<AppInfo> {
        val now = SystemClock.uptimeMillis()
        if (cache.isNotEmpty() && now - cacheTime < 60_000L) return cache
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val list = pm.queryIntentActivities(intent, 0)
        cache = list.mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == context.packageName) return@mapNotNull null
            AppInfo(ri.loadLabel(pm).toString(), pkg)
        }.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
        cacheTime = now
        return cache
    }

    /** Encontra o app citado no texto. Retorna null se não houver nenhum parecido. */
    fun find(context: Context, spoken: String): AppInfo? {
        val q = norm(spoken)
        if (q.isEmpty()) return null
        val list = apps(context)

        // 1) apelidos conhecidos
        for ((canon, al) in aliases) {
            if (al.any { containsWord(q, it) }) {
                val hit = list.firstOrNull { norm(it.label) == canon }
                    ?: list.firstOrNull { norm(it.label).startsWith(canon) }
                    ?: list.firstOrNull { norm(it.label).contains(canon) }
                if (hit != null) return hit
            }
        }
        // 2) nome do app escrito dentro da frase
        list.filter { val l = norm(it.label); l.length >= 2 && containsWord(q, l) }
            .maxByOrNull { it.label.length }?.let { return it }

        // 3) parecido pelo som (pedaços de 1 a 3 palavras)
        val words = q.split(" ").filter { it.isNotBlank() }
        val pieces = ArrayList<String>()
        for (size in 1..3) for (i in 0..words.size - size) pieces.add(words.subList(i, i + size).joinToString(" "))
        var best: AppInfo? = null
        var bestScore = 0.0
        for (app in list) {
            val target = phon(norm(app.label))
            if (target.length < 3) continue
            for (p in pieces) {
                val s = similarity(phon(p), target)
                if (s > bestScore) { bestScore = s; best = app }
            }
        }
        return if (bestScore >= 0.72) best else null
    }

    /** Minúsculas, sem acentos e sem pontuação. */
    fun norm(s: String): String {
        val noAccents = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        return noAccents.replace(Regex("[^a-z0-9 ]+"), " ").replace(Regex("\\s+"), " ").trim()
    }

    private fun containsWord(q: String, w: String): Boolean = " $q ".contains(" $w ")

    /** Aproximação "pelo som" para comparar nomes falados com nomes escritos. */
    private fun phon(s: String): String {
        var t = s.replace(" ", "")
        t = t.replace("ph", "f").replace("ck", "k").replace("qu", "k").replace("ch", "x")
            .replace(Regex("c(?=[aou])"), "k").replace("w", "u").replace("y", "i").replace("h", "")
            .replace("z", "s").replace("ss", "s")
        t = t.replace(Regex("e$"), "i").replace(Regex("o$"), "u")
        val sb = StringBuilder()
        for (ch in t) if (sb.isEmpty() || sb[sb.length - 1] != ch) sb.append(ch)
        return sb.toString()
    }

    private fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val d = levenshtein(a, b)
        return 1.0 - d.toDouble() / max(a.length, b.length)
    }

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = min(min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev; prev = cur; cur = tmp
        }
        return prev[b.length]
    }
}
