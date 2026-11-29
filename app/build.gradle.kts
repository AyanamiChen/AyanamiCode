import java.util.Properties

plugins {
    id("com.android.application")
}

val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.cbuddy.mobile"
    compileSdk = 34

    defaultConfig {
        // 包名长度必须保持 10 个字符：Termux 前缀
        // /data/data/com.termux/files 与 /data/data/com.cbuddy/files 等长（27 字节），
        // 打包时按字节原位替换，所有 RUNPATH / shebang 才能指向本应用目录。
        applicationId = "com.cbuddy"
        minSdk = 24
        // 关键：targetSdk 必须 < 29。Android 10 起禁止 targetSdk>=29 的应用执行自身数据目录
        // 里的可执行文件（W^X），而 Termux userland 就装在 files/usr 下。
        targetSdk = 28
        versionCode = 2
        versionName = "1.1.0"
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file(keystoreProps.getProperty("storeFile", "cbuddy-release.jks"))
            storePassword = keystoreProps.getProperty("storePassword", "cbuddy123")
            keyAlias = keystoreProps.getProperty("keyAlias", "cbuddy")
            keyPassword = keystoreProps.getProperty("keyPassword", "cbuddy123")
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    androidResources {
        // payload.zip 自带 deflate，交给系统原样存放：构建更快，且可用 openFd 读总长度做进度。
        noCompress += "zip"
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}
