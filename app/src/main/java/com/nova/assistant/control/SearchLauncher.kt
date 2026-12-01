package com.nova.assistant.control

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Pesquisas por voz: "pesquise gatos no YouTube", "procure receita de bolo",
 * "procure padaria no mapa", "pesquise música no Spotify"...
 * Usa os atalhos oficiais de busca de cada app; se o app não aceitar, abre a busca no navegador.
 */
object SearchLauncher {

    /** Faz a pesquisa e devolve o nome do lugar onde pesquisou (ou null se falhou). */
    fun search(context: Context, where: String?, term: String): String? {
        val w = AppResolver.norm(where ?: "")
        val q = term.trim()
        if (q.isEmpty()) return null
        return when {
            w.contains("youtube") || w.contains("iutub") || w.contains("you tube") -> {
                val i = Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra("query", q)
                if (start(context, i)) "YouTube"
                else if (view(context, "https://www.youtube.com/results?search_query=" + enc(q))) "YouTube" else null
            }
            w.contains("tiktok") || w.contains("tik tok") || w.contains("tique") -> {
                if (view(context, "https://www.tiktok.com/search?q=" + enc(q))) "TikTok" else null
            }
            w.contains("spotify") || w.contains("espotif") -> {
                if (view(context, "spotify:search:" + q) || view(context, "https://open.spotify.com/search/" + enc(q))) "Spotify" else null
            }
            w.contains("mapa") || w.contains("maps") -> {
                if (view(context, "geo:0,0?q=" + enc(q))) "Maps" else null
            }
            w.contains("play store") || w.contains("loja") || w.contains("playstore") -> {
                if (view(context, "market://search?q=" + enc(q)) || view(context, "https://play.google.com/store/search?q=" + enc(q))) "Play Store" else null
            }
            else -> {
                val i = Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q)
                if (start(context, i)) "Google"
                else if (view(context, "https://www.google.com/search?q=" + enc(q))) "Google" else null
            }
        }
    }

    private fun enc(s: String): String = Uri.encode(s)

    private fun view(context: Context, url: String): Boolean = start(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun start(context: Context, intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }
}
