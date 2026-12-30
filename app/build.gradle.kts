import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.kover)
}

// Optional local overrides (gitignored in local.properties) so personal builds stay private
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun localProp(key: String, default: String = ""): String =
    (project.findProperty(key) as String?) ?: localProps.getProperty(key) ?: default

// Optional release signing keystore (set app.keystoreProperties in local.properties)
val keyProps = Properties().apply {
    val path = localProp("app.keystoreProperties")
    if (path.isNotBlank()) {
        val f = file(path)
        if (f.exists()) f.inputStream().use { load(it) }
    }
}
// A build's number: given by release.sh (minutes since 2026), 1 for a plain build
val vc = (project.findProperty("vc") as String?)?.toInt() ?: 1
val baseVersion = rootProject.file("VERSION").takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { "0.28.3" } ?: "0.28.3"
val releaseAbis = (project.findProperty("abi") as String?)?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: listOf("arm64-v8a", "armeabi-v7a")
val appId = localProp("app.applicationId", "com.houseconsole.app")
val authSchemeBase = localProp("app.authScheme", "housecontrol")

fun quote(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

android {
    namespace = "com.houseconsole.app"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = appId
        minSdk = 28
        targetSdk = 37
        versionCode = vc
        versionName = "$baseVersion.$vc"
        // Optional prefill defaults (blank in public builds; users configure URLs in Setup)
        buildConfigField("String", "DEFAULT_HA_LAN", quote(localProp("app.defaultHaLan")))
        buildConfigField("String", "DEFAULT_HA_REMOTE", quote(localProp("app.defaultHaRemote")))
        buildConfigField("String", "DEFAULT_HOUSE_LAN", quote(localProp("app.defaultHouseLan")))
        buildConfigField("String", "DEFAULT_HOUSE_REMOTE", quote(localProp("app.defaultHouseRemote")))
        buildConfigField("String", "DEFAULT_CLIENT_ID", quote(localProp("app.defaultClientId")))
        buildConfigField("String", "DEFAULT_HOME_NAME", quote(localProp("app.defaultHomeName")))
        buildConfigField("String", "AUTH_SCHEME", quote(authSchemeBase))
        buildConfigField("String", "OTA_PUBLIC_KEY_B64", quote(localProp("app.otaPublicKeyB64")))
        buildConfigField("boolean", "ALLOW_SELF_UPDATE", "true")
        manifestPlaceholders["authScheme"] = authSchemeBase
        resValue("string", "dream_settings_activity", "$appId/com.houseconsole.app.ambient.HouseDreamSettingsActivity")
    }

    flavorDimensions += "edition"
    productFlavors {
        create("kiosk") {
            dimension = "edition"
            isDefault = true
            buildConfigField("boolean", "KIOSK_EDITION", "true")
            buildConfigField("String", "OTA_MANIFEST_FILE", "\"version.json\"")
        }
        create("phone") {
            dimension = "edition"
            versionNameSuffix = "-phone"
            buildConfigField("boolean", "KIOSK_EDITION", "false")
            buildConfigField("boolean", "ALLOW_SELF_UPDATE", "true")
            buildConfigField("String", "OTA_MANIFEST_FILE", "\"version-phone.json\"")
        }
        create("phoneStore") {
            dimension = "edition"
            versionNameSuffix = "-play"
            buildConfigField("boolean", "KIOSK_EDITION", "false")
            buildConfigField("boolean", "ALLOW_SELF_UPDATE", "false")
            buildConfigField("String", "OTA_MANIFEST_FILE", "\"\"")
        }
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
            applicationIdSuffix = ".debug" // (a test build installs beside the kept one)
            versionNameSuffix = "-debug"
            manifestPlaceholders["authScheme"] = "$authSchemeBase-debug"
            resValue("string", "dream_settings_activity", "$appId.debug/com.houseconsole.app.ambient.HouseDreamSettingsActivity")
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            ndk { abiFilters += releaseAbis }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true; buildConfig = true; resValues = true }
    lint {
        baseline = file("lint-baseline.xml")
        checkTestSources = false
        ignoreTestSources = true
        checkDependencies = false
        abortOnError = true
        warningsAsErrors = false
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

dependencies {
    implementation(project(":core-ha"))
    implementation(project(":core-transport"))
    implementation(project(":feature-lights"))
    implementation(project(":feature-energy"))
    implementation(project(":feature-climate"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.icons)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.activity.compose)
    implementation(libs.fragment)
    implementation(libs.okhttp)
    implementation(libs.kxser.json)
    implementation(libs.coroutines.android)
    implementation(libs.coroutines.play.services)
    implementation(libs.play.services.wearable)
    implementation(libs.browser)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.lifecycle.service)
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation(libs.media3.ui)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.litertlm)
    implementation(libs.car.app)
    implementation(libs.profileinstaller)
    "phoneImplementation"(libs.car.app.projected)
    "phoneStoreImplementation"(libs.car.app.projected)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(platform(libs.compose.bom))
    debugImplementation(libs.compose.ui.test.manifest)
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose_stability.conf"))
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
                minBound(21)
            }
        }
    }
}
