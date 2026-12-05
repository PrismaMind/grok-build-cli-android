import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

fun localProp(key: String): String {
    val f = rootProject.file("local.properties")
    if (!f.isFile) return ""
    val props = Properties()
    f.inputStream().use { props.load(it) }
    return props.getProperty(key)?.trim().orEmpty()
}

fun readBridgeToken(): String {
    localProp("grok.bridge.token").takeIf { it.isNotEmpty() }?.let { return it }
    System.getenv("GROK_BRIDGE_TOKEN")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    val f = rootProject.file("bridge/token.txt")
    return if (f.isFile) f.readText().trim() else ""
}

fun readBridgeHost(): String {
    localProp("grok.bridge.host").takeIf { it.isNotEmpty() }?.let { return it }
    return System.getenv("GROK_BRIDGE_HOST")?.trim().orEmpty()
}

fun readBridgePort(): Int {
    val raw = localProp("grok.bridge.port").ifEmpty { System.getenv("GROK_BRIDGE_PORT")?.trim().orEmpty() }
    return raw.toIntOrNull()?.takeIf { it in 1..65535 } ?: 8787
}

android {
    namespace = "ai.grokbuild.phone"
    compileSdk = 36

    defaultConfig {
        applicationId = "ai.grokbuild.phone"
        minSdk = 26
        targetSdk = 36
        versionCode = 144
        versionName = "0.1.143"
        buildConfigField("String", "DEFAULT_HOST", "\"${readBridgeHost()}\"")
        buildConfigField("int", "DEFAULT_PORT", "${readBridgePort()}")
        buildConfigField("String", "DEFAULT_TOKEN", "\"${readBridgeToken()}\"")
    }

    signingConfigs {
        getByName("debug") {
            val store = file(
                (System.getenv("USERPROFILE") ?: System.getProperty("user.home")) +
                    "/.android/debug.keystore",
            )
            if (store.isFile) {
                storeFile = store
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
                enableV2Signing = true
                enableV3Signing = true
                enableV4Signing = true
            }
        }
    }

    buildTypes {
        debug {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.bundles.compose.ui)
    implementation("androidx.compose.material:material-icons-extended")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.okhttp)
    implementation("dev.rikka.shizuku:api:12.2.0")
    implementation("dev.rikka.shizuku:provider:12.2.0")
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
}
