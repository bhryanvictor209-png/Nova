package com.nova.assistant.core

import com.nova.assistant.settings.NovaSettings

/** Frases da NOVA em três jeitos de falar (escolhidos nas configurações). */
object Phrases {
    private val table: Map<String, Map<String, String>> = mapOf(
        "amigavel" to mapOf(
            "hello" to "Oi{n}! Em que posso ajudar?",
            "listening" to "Oi{n}! Pode falar.",
            "opening" to "Claro, abrindo o {app}.",
            "confirmOpen" to "Posso abrir o {app}?",
            "opened" to "Pronto, o {app} está aberto.",
            "openedList" to "Não achei o ícone na tela, então abri o {app} pela lista de apps.",
            "requested" to "Pedi ao Android para abrir o {app}. Ative o controle da NOVA para eu voar até o ícone e conferir.",
            "notFound" to "Não encontrei nenhum app parecido com {app} instalado.",
            "failed" to "Não consegui abrir o {app}.",
            "thanks" to "De nada! Estou sempre aqui.",
            "who" to "Eu sou a NOVA, sua assistente pessoal. Posso abrir aplicativos, criar imagens e conversar com você.",
            "help" to "Experimente dizer: NOVA, entre no TikTok. Ou: NOVA, crie uma imagem de um dragão. Ou só converse comigo.",
            "notOwner" to "Desculpe, só sigo comandos da voz cadastrada.",
            "unsure" to "Não consegui confirmar a sua voz. Pode repetir, mais perto de mim?",
            "denied" to "Essa ação está desligada nas minhas permissões.",
            "thinking" to "Hmm, deixa eu pensar.",
            "chatError" to "Não consegui falar com o serviço de conversa agora. {err}"
        ),
        "formal" to mapOf(
            "hello" to "Olá{n}. Estou à disposição.",
            "listening" to "Pois não{n}?",
            "opening" to "Certamente. Abrindo o {app}.",
            "confirmOpen" to "Deseja que eu abra o {app}?",
            "opened" to "O {app} foi aberto.",
            "openedList" to "O ícone não estava visível; abri o {app} pela lista de aplicativos.",
            "requested" to "Solicitei ao Android a abertura do {app}. Para confirmar e voar até o ícone, ative o controle da NOVA.",
            "notFound" to "Não localizei o aplicativo {app} neste aparelho.",
            "failed" to "Não foi possível abrir o {app}.",
            "thanks" to "Disponha.",
            "who" to "Sou a NOVA, sua assistente pessoal tecnológica.",
            "help" to "Posso abrir aplicativos, criar imagens e conversar. Por exemplo: NOVA, entre no YouTube.",
            "notOwner" to "Lamento, atendo apenas à voz cadastrada.",
            "unsure" to "Não foi possível confirmar sua voz. Poderia repetir?",
            "denied" to "Essa ação está desativada nas permissões.",
            "thinking" to "Um momento.",
            "chatError" to "O serviço de conversa não respondeu. {err}"
        ),
        "divertida" to mapOf(
            "hello" to "E aí{n}! Bora fazer alguma coisa legal?",
            "listening" to "Tô ouvindo{n}!",
            "opening" to "Bora! Voando até o {app}!",
            "confirmOpen" to "Abro o {app} pra você?",
            "opened" to "Missão cumprida: {app} aberto!",
            "openedList" to "O ícone tava escondido, mas abri o {app} pela lista. Funcionou!",
            "requested" to "Mandei o Android abrir o {app}. Me dá o controle nas configurações que eu voo até o ícone!",
            "notFound" to "Hmm, não achei nenhum {app} por aqui.",
            "failed" to "Ih, o {app} não abriu.",
            "thanks" to "Imagina! Tamo junto.",
            "who" to "Eu sou a NOVA! Uma esfera robô cheia de luz, pronta pra te ajudar.",
            "help" to "Fala assim: NOVA, entra no TikTok! Ou: NOVA, cria uma imagem de um gato astronauta!",
            "notOwner" to "Opa, essa voz não é a do meu dono!",
            "unsure" to "Não reconheci sua voz direitinho. Repete pra mim?",
            "denied" to "Ih, isso tá desligado nas minhas permissões.",
            "thinking" to "Deixa eu pensar...",
            "chatError" to "Deu ruim pra falar com a IA agora. {err}"
        )
    )

    fun get(key: String, vars: Map<String, String> = emptyMap()): String {
        val styleTable = table[NovaSettings.style] ?: table.getValue("amigavel")
        var s = styleTable[key] ?: table.getValue("amigavel")[key] ?: ""
        val name = NovaSettings.userName
        s = s.replace("{n}", if (name.isBlank()) "" else ", $name")
        for ((k, v) in vars) s = s.replace("{$k}", v)
        return s
    }
}
