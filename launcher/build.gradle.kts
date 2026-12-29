import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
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
val houseAppId = localProp("app.applicationId", "com.houseconsole.app")
val launcherAppId = localProp("launcher.applicationId", "com.houseconsole.launcher")

fun quote(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.houseconsole.launcher"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = launcherAppId
        minSdk = 28
        targetSdk = 37
        versionCode = vc
        versionName = "1.0.$vc"
        buildConfigField("String", "HOUSE_APP_ID", quote(houseAppId))
        manifestPlaceholders["houseAppId"] = houseAppId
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
        buildConfig = true
    }
}

dependencies {
    // Intentionally zero external runtime dependencies so the launcher APK stays tiny (~70 KB) and instant-booting.
    testImplementation(libs.junit)
}

kover {
    reports {
        filters {
            excludes {
                classes("*.BuildConfig", "*.R", "*.R$*")
            }
        }
        verify {
            rule {
                minBound(1) // current measured line coverage is 1.5%; ratchets upward as launcher tests grow
            }
        }
    }
}
