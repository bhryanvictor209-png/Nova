package com.nova.assistant

import android.app.Application
import com.nova.assistant.core.NovaCore
import com.nova.assistant.settings.NovaSettings
import com.nova.assistant.voice.VoiceManager

/**
 * Ponto de entrada do aplicativo.
 * Carrega as configurações salvas e liga o mecanismo de voz uma única vez.
 */
class NovaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NovaCore.appContext = applicationContext
        NovaSettings.init(this)
        VoiceManager.init(this)
    }
}
