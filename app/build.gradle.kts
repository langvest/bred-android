import java.net.URI
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

fun originOf(rawUrl: String): String {
    val uri = URI(rawUrl.trim())
    val scheme = uri.scheme?.lowercase() ?: error("BRED start URL has no scheme: $rawUrl")
    require(scheme == "https" || scheme == "http") { "BRED start URL must use http or https: $rawUrl" }
    val host = uri.host?.lowercase() ?: error("BRED start URL has no host: $rawUrl")
    val defaultPort = if (scheme == "https") 443 else 80
    val port = if (uri.port == -1 || uri.port == defaultPort) "" else ":${uri.port}"
    return "$scheme://$host$port"
}

val debugStartUrl = providers.gradleProperty("bredStartUrl")
    .orNull
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: "https://bred-dev.langvest.by/"
val debugOrigins = listOf(originOf(debugStartUrl), "https://bred-dev.langvest.by")
    .distinct()
    .joinToString(",")
val releaseStartUrl = providers.gradleProperty("bredReleaseStartUrl")
    .orNull
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?: "https://bred.langvest.by/"
val releaseOrigins = originOf(releaseStartUrl)

val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}

fun quoteBuildConfig(value: String): String = "\"${value.replace("\\", "\\\\").replace("\"", "\\\"")}\""

android {
    namespace = "by.langvest.bred"
    compileSdk = 35

    defaultConfig {
        applicationId = "by.langvest.bred"
        minSdk = 26
        targetSdk = 35
        versionCode = 12
        versionName = "1.0.11"
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "START_URL", quoteBuildConfig(debugStartUrl))
            buildConfigField("String", "PWA_ORIGINS", quoteBuildConfig(debugOrigins))
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            buildConfigField("String", "START_URL", quoteBuildConfig(releaseStartUrl))
            buildConfigField("String", "PWA_ORIGINS", quoteBuildConfig(releaseOrigins))
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.webkit:webkit:1.12.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
