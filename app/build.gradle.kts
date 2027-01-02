import java.util.Base64

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.leantrack"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.leantrack"
        manifestPlaceholders["appLabel"] = "RideMetric Dev"
        minSdk = 26
        targetSdk = 35
        versionCode = 15
        fun cleanEnv(name: String): String =
            (System.getenv(name) ?: "")
                .trim()
                .removeSurrounding("\"")
                .removeSurrounding("'")
                .replace("\r", "")
                .replace("\n", "")
                .trim()

        fun escapeBuildConfig(value: String): String =
            value.replace("\\", "\\\\").replace("\"", "\\\"")

        // Map tile key comes from the CARTO_KEY build secret, never from the repo. Empty means the OpenStreetMap fallback.
        val cartoKey = escapeBuildConfig(cleanEnv("CARTO_KEY"))
        buildConfigField("String", "CARTO_KEY", "\"$cartoKey\"")
        val stadiaKey = escapeBuildConfig(cleanEnv("STADIA_API_KEY"))
        buildConfigField("String", "STADIA_KEY", "\"$stadiaKey\"")
        // Supabase Crew Up multiplayer secrets (publishable/anon client key only). Empty disables online Crew gracefully.
        val supabaseUrl = escapeBuildConfig(cleanEnv("SUPABASE_URL").trimEnd('/'))
        val supabaseKey = escapeBuildConfig(cleanEnv("SUPABASE_KEY"))
        buildConfigField("String", "SUPABASE_URL", "\"$supabaseUrl\"")
        buildConfigField("String", "SUPABASE_KEY", "\"$supabaseKey\"")
        versionName = "0.0.4"
    }

    signingConfigs {
        getByName("debug") {
            // Private key from GitHub Secrets. Without the secrets, fall back to the old committed key if present.
            val secret = (System.getenv("SIGNING_KEYSTORE_BASE64") ?: "").trim()
            val password = (System.getenv("SIGNING_PASSWORD") ?: "").trim()
            if (secret.isNotEmpty() && password.isNotEmpty()) {
                val out = layout.buildDirectory.file("signing.p12").get().asFile
                out.parentFile.mkdirs()
                out.writeBytes(Base64.getMimeDecoder().decode(secret))
                storeFile = out
                storeType = "pkcs12"
                storePassword = password
                keyAlias = "ridemetric"
                keyPassword = password
            } else if (file("debug.p12").exists()) {
                logger.warn("WARNING: signing with the public debug.p12. Set the SIGNING_* secrets.")
                storeFile = file("debug.p12")
                storeType = "pkcs12"
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            // Its own package, so it installs next to the debug app instead of replacing it.
            applicationIdSuffix = ".release"
            manifestPlaceholders["appLabel"] = "RideMetric"
            // Debug builds run Compose unoptimised, which is most of the cold-start stutter.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Same key as the debug APK, so this installs over it and keeps your rides.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    lint { checkReleaseBuilds = false }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

configurations.configureEach {
    // lifecycle-runtime-compose-android 2.11.0 (pulled transitively) requires AGP 9.1.0+ and compileSdk 37+.
    // Pin to 2.8.7 to stay aligned with compose-bom:2024.12.01, AGP 8.9.1, and compileSdk 36.
    resolutionStrategy.force(
        "androidx.lifecycle:lifecycle-runtime-compose:2.8.7",
        "androidx.lifecycle:lifecycle-runtime-compose-android:2.8.7"
    )
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.activity:activity-compose:1.9.3")

    // Supabase Kotlin SDK (Crew Up multiplayer: anonymous auth + realtime broadcast & presence)
    implementation(platform("io.github.jan-tennert.supabase:bom:3.9.0"))
    implementation("io.github.jan-tennert.supabase:auth-kt")
    implementation("io.github.jan-tennert.supabase:realtime-kt")
    implementation("io.github.jan-tennert.supabase:postgrest-kt")
    implementation("io.ktor:ktor-client-okhttp:3.0.3")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
}
