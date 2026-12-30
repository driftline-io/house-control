import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
}

// Match :app's applicationId and release signing config so Google Play Services Wearable Data Layer
// automatically pairs the phone and watch apps over encrypted Bluetooth / Wi-Fi cloud sync.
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
    namespace = "com.houseconsole.wear"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = appId
        minSdk = 30
        targetSdk = 37
        versionCode = vc
        versionName = "$baseVersion.$vc-wear"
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
    }
}

dependencies {
    implementation(project(":core-ha"))
    implementation(project(":core-transport"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.icons)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.fragment)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.wear.compose.material)
    implementation(libs.wear.compose.foundation)
    implementation(libs.wear.compose.navigation)
    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.protolayout.material)
    implementation(libs.wear.protolayout.expression)
    implementation(libs.wear.complications.ktx)
    implementation(libs.wear.input)
    implementation(libs.concurrent.futures.ktx)
    implementation(libs.okhttp)
    implementation(libs.kxser.json)
    implementation(libs.coroutines.android)
    implementation(libs.coroutines.play.services)
    implementation(libs.play.services.wearable)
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
                minBound(16)
            }
        }
    }
}
