plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

val supabaseUrl = providers.gradleProperty("SUPABASE_URL").orElse(providers.environmentVariable("SUPABASE_URL")).getOrElse("")
val supabaseKey = providers.gradleProperty("SUPABASE_ANON_KEY").orElse(providers.environmentVariable("SUPABASE_ANON_KEY")).getOrElse("")
val turnUrls = providers.gradleProperty("NEXCHAT_TURN_URLS").orElse(providers.environmentVariable("NEXCHAT_TURN_URLS")).getOrElse("")
val turnUsername = providers.gradleProperty("NEXCHAT_TURN_USERNAME").orElse(providers.environmentVariable("NEXCHAT_TURN_USERNAME")).getOrElse("")
val turnCredential = providers.gradleProperty("NEXCHAT_TURN_CREDENTIAL").orElse(providers.environmentVariable("NEXCHAT_TURN_CREDENTIAL")).getOrElse("")

fun buildConfigString(value: String): String = buildString {
    append('"')
    value.forEach { ch ->
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
        }
    }
    append('"')
}

android {
    namespace = "ru.nexchat.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "ru.nexchat.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
        buildConfigField("String", "SUPABASE_URL", buildConfigString(supabaseUrl))
        buildConfigField("String", "SUPABASE_ANON_KEY", buildConfigString(supabaseKey))
        buildConfigField("String", "NEXCHAT_TURN_URLS", buildConfigString(turnUrls))
        buildConfigField("String", "NEXCHAT_TURN_USERNAME", buildConfigString(turnUsername))
        buildConfigField("String", "NEXCHAT_TURN_CREDENTIAL", buildConfigString(turnCredential))
    }
    signingConfigs {
        create("release") {
            val releaseStorePath = System.getenv("NEXCHAT_RELEASE_STORE_FILE")
            storeFile = if (releaseStorePath.isNullOrBlank()) {
                file("missing-release-key.jks")
            } else {
                file(releaseStorePath)
            }
            storePassword = System.getenv("NEXCHAT_RELEASE_STORE_PASSWORD")
            keyAlias = System.getenv("NEXCHAT_RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("NEXCHAT_RELEASE_KEY_PASSWORD")
        }
    }
    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

configurations.configureEach {
    val unifiedPushTink = "com.google.crypto.tink:tink-android:1.20.0"
    resolutionStrategy {
        force(unifiedPushTink)
        // Keep Kotlin runtime metadata compatible with the project's Kotlin 2.0.21 compiler.
        force("org.jetbrains.kotlin:kotlin-stdlib:2.0.21")
        force("org.jetbrains.kotlin:kotlin-stdlib-common:2.0.21")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk7:2.0.21")
        force("org.jetbrains.kotlin:kotlin-stdlib-jdk8:2.0.21")
        dependencySubstitution {
            substitute(module("com.google.crypto.tink:tink")).using(module(unifiedPushTink))
        }
    }
}

dependencies {
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-messaging")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.security:security-crypto:1.1.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.media3:media3-transformer:1.4.1")
    implementation("com.github.k2-fsa:sherpa-onnx:v1.13.8") {
        exclude(group = "com.github.k2-fsa.sherpa-onnx", module = "sherpa-onnx-jvm")
    }
    implementation("org.apache.commons:commons-compress:1.27.1")
    implementation("commons-io:commons-io:2.18.0")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation("io.github.webrtc-sdk:android:150.7871.04")
    implementation("org.unifiedpush.android:connector:3.3.6")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
