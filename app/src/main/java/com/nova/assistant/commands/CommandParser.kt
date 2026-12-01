package com.nova.assistant.commands

import com.nova.assistant.avatar.Expression
import com.nova.assistant.avatar.Motion
import com.nova.assistant.control.AppResolver

/** O que o usuário pediu. */
sealed class Command {
    data class OpenApp(val query: String, val raw: String = "") : Command()
    data class Search(val term: String, val where: String?) : Command()
    data class MakeImage(val prompt: String, val style: String, val ratio: String) : Command()
    object ImageAgain : Command()
    data class ImageChange(val change: String) : Command()
    object Time : Command()
    object Date : Command()
    object Hello : Command()
    object Who : Command()
    object Thanks : Command()
    object Help : Command()
    object Stop : Command()
    object Hide : Command()
    object Show : Command()
    object Test : Command()
    object Yes : Command()
    object No : Command()
    data class Move(val motion: Motion) : Command()
    data class SetExpression(val expression: Expression) : Command()
    data class Busy(val on: Boolean) : Command()
    object MissedCalls : Command()
    data class Chat(val text: String) : Command()
}

/**
 * Entende frases em português (faladas ou digitadas) e transforma em [Command].
 * Funciona sem internet. O que não for um comando vira conversa ([Command.Chat]).
 */
object CommandParser {

    // Verbos de "abrir" do jeito que o reconhecimento de voz costuma escrever (abra, abre, abro, abrir...).
    private val openRe = Regex(
        "\\b(abr\\w*|abert\\w*|entr[aeo]\\w*|inici\\w*|acess\\w*|execut\\w*|bot[ae] o|coloc[ae] o|vai (?:pro|pra|para o|para a|no|na)|va (?:pro|pra|para o|para a|no|na)|me leva (?:pro|pra|para o|para a|no|na)|lig[ae] o|ligar o|quero (?:ver o|ver a|usar o|usar a|o|a))\\s+(?:no |na |o |a |em |pro |pra |para o |para a |aplicativo |app |um |uma )*(.+)$"
    )
    private val searchRe = Regex("\\b(pesquis\\w*|procur\\w*|busc\\w*)\\b\\s*(.*)$")
    private val whereRe = Regex("\\b(?:no|na|pelo|pela|em|do|da)\\s+(youtube|you tube|iutubi|iutube|tiktok|tik tok|tique toque|spotify|mapa|mapas|maps|google maps|play store|playstore|loja|google|internet|navegador|chrome)\\b")
    private val imageRe = Regex(
        "\\b(cri[ae]r?|ger[ae]r?|faca|fazer|faz|desenh[ae]r?|desenha|mostr[ae])\\b.*?\\b(imagem|imagens|foto|desenho|logo|logotipo|personagem|cenario|figura|arte|ilustracao|wallpaper|papel de parede)\\b(?:\\s+(?:de|do|da|dos|das|com|sobre|que)\\s+)?(.*)$"
    )

    fun parse(raw: String): Command {
        val t = AppResolver.norm(raw).replace(Regex("^(ei |oi |ola |hey )?nova\\b ?"), "").trim()
        if (t.isEmpty()) return Command.Hello
        val words = t.split(" ")

        if (t in setOf("sim", "pode", "pode sim", "claro", "isso", "ok", "confirmo", "pode abrir", "beleza")) return Command.Yes
        if (t in setOf("nao", "nao precisa", "cancela", "cancelar", "deixa", "deixa pra la", "nao obrigado")) return Command.No

        // modo ocupado
        if (Regex("\\b(modo ocupado|estou ocupad|to ocupad|vou ficar ocupad)").containsMatchIn(t)) {
            val off = Regex("\\b(desliga|desligue|desativa|desative|sai do|sair do|nao estou mais|terminei|acabou)").containsMatchIn(t)
            return Command.Busy(!off)
        }
        if (Regex("\\b(nao estou mais ocupad|ja estou livre|estou livre)").containsMatchIn(t)) return Command.Busy(false)
        if (Regex("\\b(quem (me )?ligou|ligacoes perdidas|alguem ligou)").containsMatchIn(t)) return Command.MissedCalls

        // imagens
        imageRe.find(t)?.let { m ->
            val kind = m.groupValues[2]
            val style = when {
                Regex("\\brealist").containsMatchIn(t) -> "realista"
                Regex("\\b3d\\b|tres d").containsMatchIn(t) -> "3d"
                Regex("\\banime\\b").containsMatchIn(t) -> "anime"
                Regex("desenho animado|cartoon").containsMatchIn(t) -> "desenho"
                kind == "logo" || kind == "logotipo" -> "logotipo"
                kind == "personagem" -> "personagem"
                kind == "cenario" -> "cenario"
                kind == "desenho" -> "desenho"
                else -> "livre"
            }
            val ratio = when {
                Regex("\\b(vertical|em pe|papel de parede|wallpaper)\\b").containsMatchIn(t) -> "9:16"
                Regex("\\b(horizontal|deitad|paisagem|widescreen)").containsMatchIn(t) -> "16:9"
                else -> "1:1"
            }
            val prompt = m.groupValues[3]
                .replace(Regex("\\b(realista|em 3d|3d|estilo anime|anime|desenho animado|vertical|horizontal|em pe)\\b"), "")
                .replace(Regex("\\s+"), " ").trim()
            return Command.MakeImage(prompt.ifEmpty { raw.trim() }, style, ratio)
        }
        if (Regex("\\b(outra versao|nova versao|refaz|refaca|faz de novo|faca de novo|outra imagem igual)\\b").containsMatchIn(t)) return Command.ImageAgain
        Regex("^(mude|muda|altere|altera|troque|troca|deixe|deixa|adicione|adiciona|coloque|tire|tira)\\b(.*)$").find(t)?.let {
            return Command.ImageChange(raw.trim())
        }

        // pesquisar
        searchRe.find(t)?.let { m ->
            var rest = m.groupValues[2]
            val whereMatch = whereRe.find(rest)
            // "abra o youtube e pesquise gatos": o app citado antes também vale.
            val where = whereMatch?.groupValues?.get(1) ?: Regex("\\b(youtube|tiktok|spotify|play store|mapa|maps)\\b").find(t)?.value
            if (whereMatch != null) rest = rest.removeRange(whereMatch.range)
            val term = rest.replace(Regex("^(por|sobre|de|o|a|os|as)\\s+"), "").replace(Regex("\\s+"), " ").trim()
            if (term.isNotEmpty()) return Command.Search(term, where)
        }

        // abrir apps
        openRe.find(t)?.let { m ->
            val q = m.groupValues[2].trim()
            if (q.isNotEmpty()) return Command.OpenApp(q, raw.trim())
        }

        // expressões
        val wantsFace = Regex("\\b(fique|fica|faca|faz|cara|expressao|mostre|mostra|esteja)\\b").containsMatchIn(t)
        if (wantsFace) {
            val e = when {
                Regex("feliz|alegre|sorri").containsMatchIn(t) -> Expression.HAPPY
                Regex("triste").containsMatchIn(t) -> Expression.SAD
                Regex("surpres").containsMatchIn(t) -> Expression.SURPRISED
                Regex("concentr|seria").containsMatchIn(t) -> Expression.FOCUSED
                Regex("duvid|confus").containsMatchIn(t) -> Expression.DOUBT
                Regex("animad|empolgad").containsMatchIn(t) -> Expression.EXCITED
                Regex("satisfeit").containsMatchIn(t) -> Expression.SATISFIED
                Regex("dorm|olhos fechados|feche os olhos|fecha os olhos").containsMatchIn(t) -> Expression.RESTING
                Regex("normal|neutr").containsMatchIn(t) -> Expression.NEUTRAL
                else -> null
            }
            if (e != null) return Command.SetExpression(e)
        }

        // movimentos
        if (Regex("\\b(danc|comemor|festa)").containsMatchIn(t)) return Command.Move(Motion.CELEBRATE)
        if (Regex("\\b(gire|gira|girar|rode|roda)\\b").containsMatchIn(t)) return Command.Move(Motion.SPIN)
        if (Regex("\\b(vem aqui|venha|aproxim|chegue perto|chega mais)").containsMatchIn(t)) return Command.Move(Motion.APPROACH)
        if (Regex("\\b(afast|vai pra tras|se afasta)").containsMatchIn(t)) return Command.Move(Motion.RETREAT)
        if (Regex("\\b(voa|voe|voar|da uma volta)\\b").containsMatchIn(t)) return Command.Move(Motion.FLY)

        if (Regex("\\b(esconda|esconde|some|sumir|desaparec|tchau|ate logo|ate mais)").containsMatchIn(t)) return Command.Hide
        if (Regex("\\b(apareca|aparece|aparecer|volta|volte|cade voce|onde voce esta)\\b").containsMatchIn(t)) return Command.Show
        if (words.size <= 3 && Regex("\\b(pare|para|silencio|chega|quieta|cala)\\b").containsMatchIn(t)) return Command.Stop
        if (Regex("\\b(teste|testar)\\b").containsMatchIn(t) && words.size <= 4) return Command.Test

        if (Regex("\\b(que horas|horas sao|que hora e)\\b").containsMatchIn(t)) return Command.Time
        if (Regex("\\b(que dia|data de hoje|dia e hoje|hoje e que dia)\\b").containsMatchIn(t)) return Command.Date
        if (Regex("\\b(quem e voce|seu nome|como voce se chama|se apresent)").containsMatchIn(t)) return Command.Who
        if (Regex("\\b(obrigad|valeu|agradec)").containsMatchIn(t)) return Command.Thanks
        if (Regex("\\b(o que voce faz|o que voce sabe|ajuda|comandos)\\b").containsMatchIn(t)) return Command.Help
        if (words.size <= 3 && Regex("^(oi|ola|bom dia|boa tarde|boa noite|e ai|opa|hey)\\b").containsMatchIn(t)) return Command.Hello

        return Command.Chat(raw.trim())
    }
}
