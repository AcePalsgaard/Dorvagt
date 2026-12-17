import java.util.Properties

plugins {
    id("com.android.application")
}

// Secrets stay outside the source tree (~/.config/callerid on services).
val cfgDir = File(System.getProperty("user.home"), ".config/callerid")
val signing = Properties().apply {
    val f = File(cfgDir, "signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun envValue(name: String): String = File(cfgDir, "env").takeIf { it.exists() }
    ?.readLines()?.firstOrNull { it.startsWith("$name=") }
    ?.substringAfter("=")?.trim()?.trim('"', '\'') ?: ""
// Release builds carry NO key: they get a session via Google Play Integrity.
// Debug builds get the server-controlled debug key (CALLERID_DEBUG_KEY, can be switched off).
val debugKey = envValue("CALLERID_DEBUG_KEY")
// Google Cloud project number linked in Play Console (App integrity). 0 = not set up yet.
val cloudProjectNumber: String = Properties().apply {
    val f = File(cfgDir, "play.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}.getProperty("cloudProjectNumber", "0").trim()

android {
    namespace = "dk.rhea.callerid"
    compileSdk = 37
    defaultConfig {
        applicationId = "dk.rhea.callerid"
        minSdk = 29
        targetSdk = 36
        versionCode = 15
        versionName = "1.14"
        // Public API address: Cloudflare -> NPM (gateway) -> services:8099.
        buildConfigField("String", "DEFAULT_URL", "\"https://callerid.rhea.dk\"")
        buildConfigField("String", "DEBUG_KEY", "\"\"")
        buildConfigField("long", "CLOUD_PROJECT_NUMBER", "${cloudProjectNumber}L")
    }
    buildFeatures { buildConfig = true }
    signingConfigs {
        if (signing.getProperty("storeFile") != null) {
            create("release") {
                storeFile = file(signing.getProperty("storeFile"))
                storePassword = signing.getProperty("storePassword")
                keyAlias = signing.getProperty("keyAlias")
                keyPassword = signing.getProperty("keyPassword")
            }
        }
    }
    buildTypes {
        debug {
            buildConfigField("String", "DEBUG_KEY", "\"$debugKey\"")
        }
        release {
            // R8 shrinking: Play Vitals flags releases without it.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("com.google.android.play:integrity:1.6.0")
}
