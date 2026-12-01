import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.nova.assistant"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nova.assistant"
        minSdk = 26          // Android 8.0 ou mais novo
        targetSdk = 35
        versionCode = 3
        versionName = "1.0.0"

        // Tablets e celulares Android usam processadores ARM: deixa o app menor.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    // Chave de assinatura fixa: assim cada nova versão instala por cima da anterior
    // sem precisar desinstalar (e sem perder as permissões já concedidas).
    signingConfigs {
        getByName("debug") {
            storeFile = file("nova-debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // Os modelos de voz ficam em assets e são copiados para o aparelho na primeira vez.
    androidResources {
        noCompress += listOf("mdl", "fst", "int", "conf", "mat", "vec", "raw", "dubm", "ie", "stats", "txt")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Reconhecimento de voz offline (palavra "NOVA", comandos e voz do proprietário).
    // Vosk: licença Apache 2.0, gratuita. JNA é exigida pelo Vosk no Android.
    implementation("com.alphacephei:vosk-android:0.3.47@aar")
    implementation("net.java.dev.jna:jna:5.13.0@aar")
}
