package com.nova.assistant.voice

import android.content.Context
import java.io.File

/**
 * Os modelos de voz (reconhecimento de fala e de locutor) vêm dentro do app.
 * Na primeira vez, são copiados para a memória interna do app, onde a biblioteca Vosk lê.
 * Tudo fica no tablet: nada é enviado para a internet.
 */
object ModelStore {
    private const val VERSION = "1"

    /** Garante que o modelo [name] (pasta em assets) está copiado. Retorna a pasta ou null. */
    @Synchronized
    fun ensure(context: Context, name: String): File? {
        val dir = File(context.filesDir, name)
        val marker = File(dir, ".copiado_v$VERSION")
        if (marker.exists()) return dir
        val assets = context.assets
        val top = try { assets.list(name) } catch (e: Exception) { null }
        if (top == null || top.isEmpty()) return null
        dir.deleteRecursively()
        return try {
            copyDir(context, name, dir)
            marker.writeText("ok")
            dir
        } catch (e: Exception) {
            dir.deleteRecursively()
            null
        }
    }

    fun isBundled(context: Context, name: String): Boolean =
        try { !context.assets.list(name).isNullOrEmpty() } catch (e: Exception) { false }

    private fun copyDir(context: Context, assetPath: String, out: File) {
        out.mkdirs()
        val children = context.assets.list(assetPath) ?: emptyArray()
        for (child in children) {
            val path = "$assetPath/$child"
            val sub = context.assets.list(path)
            if (sub != null && sub.isNotEmpty()) {
                copyDir(context, path, File(out, child))
            } else {
                context.assets.open(path).use { input ->
                    File(out, child).outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                }
            }
        }
    }
}
