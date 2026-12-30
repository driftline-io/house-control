import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun localProp(key: String, default: String = ""): String =
    (project.findProperty(key) as String?) ?: localProps.getProperty(key) ?: default

val keyProps = Properties().apply {
    val path = localProp("app.keystoreProperties")
    if (path.isNotBlank()) {
        val f = file(path)
        if (f.exists()) f.inputStream().use { load(it) }
    }
}
val vc = (project.findProperty("vc") as String?)?.toInt() ?: 1
val baseVersion = rootProject.file("VERSION").takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { "0.28.3" } ?: "0.28.3"
val appId = localProp("app.applicationId", "com.houseconsole.app")

android {
    namespace = "com.houseconsole.tv"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = appId
        minSdk = 26
        targetSdk = 37
        versionCode = vc
        versionName = "$baseVersion.$vc-tv"
        resValue("string", "dream_settings_activity", "${applicationId}/com.houseconsole.tv.surfaces.HouseTvDreamSettingsActivity")
    }

    signingConfigs {
        if (keyProps.getProperty("storeFile") != null) create("release") {
            storeFile = file(keyProps.getProperty("storeFile"))
            storePassword = keyProps.getProperty("storePassword")
            keyAlias = keyProps.getProperty("keyAlias")
            keyPassword = keyProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            resValue("string", "dream_settings_activity", "${appId}.debug/com.houseconsole.tv.surfaces.HouseTvDreamSettingsActivity")
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
        resValues = true
    }
}

dependencies {
    implementation(project(":core-ha"))
    implementation(project(":core-transport"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.icons)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.okhttp)
    implementation(libs.kxser.json)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
}

kover {
    reports {
        filters {
            excludes {
                classes("*.BuildConfig", "*.R", "*.R$*", "*ComposableSingletons*")
            }
        }
        verify {
            rule {
                minBound(20)
            }
        }
    }
}
