# NOVA — Etapa 1

Avatar 3D animado da assistente NOVA para Android (tablet ou celular, Android 8 ou mais novo).

## O que esta etapa faz
- Esfera robótica 3D com tela facial, olhos, boca e módulos laterais, desenhada em tempo real.
- 9 expressões, 3 estados de olhos (abertos, fechados, processando), 4 bocas, piscar natural.
- 16 animações: entrada, saída, repouso, atenção, processamento, fala, comemoração, erro,
  espera, aproximação, afastamento, voo, rotação, aceleração, desaceleração e toque.
- NOVA flutuante sobre outros apps (arrastar, tocar para abrir, segurar para ocultar).
- Voz em português com a boca sincronizada à fala.
- Teste de voo até um elemento real da tela, com toque e verificação.

## Onde fica cada arquivo
```
NOVA/
├── settings.gradle.kts            módulos do projeto
├── build.gradle.kts               versões dos plugins
├── gradle.properties
├── gradlew, gradlew.bat, gradle/  Gradle Wrapper (para quem usa PC)
└── app/
    ├── build.gradle.kts           configuração do app (SDK, assinatura)
    ├── nova-debug.keystore        chave fixa (atualizações instalam por cima)
    └── src/main/
        ├── AndroidManifest.xml    permissões, tela principal e serviço flutuante
        ├── res/                   ícones, cores, tema
        └── java/com/nova/assistant/
            ├── NovaApp.kt                 inicia configurações e voz
            ├── core/NovaCore.kt           controlador central do avatar
            ├── avatar/AvatarTypes.kt      expressões, olhos, bocas, animações
            ├── avatar/AvatarRenderer.kt   desenho 3D da esfera
            ├── avatar/ExpressionManager.kt  gerenciador de expressões
            ├── avatar/AnimationManager.kt   gerenciador de animações
            ├── avatar/LipSync.kt          boca sincronizada com a fala
            ├── avatar/FlightController.kt voo até elementos da tela
            ├── avatar/NovaAvatarView.kt   a NOVA na tela (fundo transparente)
            ├── overlay/OverlayService.kt  mantém a NOVA flutuando
            ├── overlay/OverlayWindow.kt   janela flutuante, arrastar e tocar
            ├── voice/VoiceManager.kt      gerenciador de voz
            ├── settings/NovaSettings.kt   configurações salvas
            └── ui/MainActivity.kt         tela principal e laboratório de testes
```

## Compilar
- Sem PC: cada envio para este repositório compila o app sozinho. Baixe o NOVA.apk em **Releases**.
- Com PC: abra a pasta `NOVA` no Android Studio e toque em Run.

Versões: Android Gradle Plugin 8.7.3, Gradle 8.10.2, Kotlin 2.1.0, JDK 17, compileSdk 35, minSdk 26.
Nenhuma biblioteca externa e nenhum serviço pago nesta etapa.
