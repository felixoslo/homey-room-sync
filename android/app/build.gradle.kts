import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.android)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.ksp)
  id("com.google.dagger.hilt.android")
  alias(libs.plugins.errorprone)
}

// Compose stack-trace group mapping is not needed in this private app.
// Without it, the release minifier does not need an uncached Kotlin mapping
// artifact solely for Compose deobfuscation.
composeCompiler {
  includeComposeMappingFile.set(false)
}

android {
  namespace = "no.klevenberg.homeyroomsync"
  compileSdk = 36

  defaultConfig {
    applicationId = "no.klevenberg.homeyroomsync"
    ndk { abiFilters += "arm64-v8a" }
    minSdk = 29
    targetSdk = 36
    versionCode = 72
    versionName = "1.37.0-viewmodel"

    // Store your GCP project web client ID and Playground OAuth Client ID in local.properties and
    // access them
    // via project properties.
    // If local.properties doesn't exist in your app root folder, just create it
    // e.g. add these lines to your local.properties
    // WEB_CLIENT_ID_DEV={ProjectNumber}....apps.googleusercontent.com
    // PLAYGROUND_OAUTH_CLIENT_ID=your-oauth-client-id
    val localProperties = Properties()
    val localPropertiesFile = rootProject.file("local.properties")
    if (localPropertiesFile.exists()) {
      localPropertiesFile.inputStream().use { localProperties.load(it) }
    }
    val webClientIdDevRaw =
      localProperties.getProperty("WEB_CLIENT_ID_DEV")
        ?: project.findProperty("WEB_CLIENT_ID_DEV") as? String
        ?: "YOUR_DEFAULT_WEB_CLIENT_ID"
    val webClientIdDev = webClientIdDevRaw.replace("\"", "")
    buildConfigField("String", "DEFAULT_WEB_CLIENT_ID", "\"$webClientIdDev\"")
    // Read-only LAN inventory key, never the Homey API key. Not committed to source control.
    val roomSyncKey = localProperties.getProperty("ROOM_SYNC_READ_TOKEN")
      ?: error("ROOM_SYNC_READ_TOKEN missing from local.properties")
    buildConfigField("String", "ROOM_SYNC_READ_TOKEN", "\"$roomSyncKey\"")
    // Household-specific values stay out of the public repository.
    for (key in listOf("ROOM_SYNC_ENDPOINT", "EXPECTED_HOME_NAME")) {
      val value = localProperties.getProperty(key) ?: error("$key missing from local.properties")
      buildConfigField("String", key, "\"${value.replace("\"", "")}\"")
    }


    // Note: PLAYGROUND_OAUTH_CLIENT_ID is only required for the Google Home Playground simulation
    // to retrieve the auth code via a web redirect (Custom Tabs).
    // In a production partner app, you would likely retrieve this code silently from your own
    // backend, which would not require this Client ID to be stored in the mobile app.
    val playgroundOauthClientIdRaw =
      localProperties.getProperty("PLAYGROUND_OAUTH_CLIENT_ID")
        ?: project.findProperty("PLAYGROUND_OAUTH_CLIENT_ID") as? String
        ?: "abc" // Default client ID for GHP Playground environment
    val playgroundOauthClientId = playgroundOauthClientIdRaw.replace("\"", "")
    buildConfigField("String", "PLAYGROUND_OAUTH_CLIENT_ID", "\"$playgroundOauthClientId\"")
  }
  // Google sample APK stored 100+ MiB of uncompressed DEX plus 42 MiB
  // native binaries. Android's supported legacy packaging compresses both.
  // This does not remove functionality or change the app's package/signature.
  packaging {
    dex { useLegacyPackaging = true }
    jniLibs { useLegacyPackaging = true }
  }
  lint { disable += "NullSafeMutableLiveData" }

  buildTypes {
    release {
      // Keep safe non-minified releases until the Home SDK R8 toolchain is
      // verified against Kotlin 2.4 on a connected phone.
      isMinifyEnabled = false
      signingConfig = signingConfigs.getByName("debug")
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
  buildFeatures {
    compose = true
    buildConfig = true
  }
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation("androidx.work:work-runtime-ktx:2.10.5")
  testImplementation("junit:junit:4.13.2")
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.ui)
  implementation(libs.androidx.ui.graphics)
  implementation(libs.androidx.material3)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.play.services)
  implementation(libs.play.services.home)
  implementation(libs.play.services.home.types)
  implementation(libs.play.services.auth)
  implementation(libs.androidx.browser)
  implementation(libs.dagger.hilt.android)
  ksp(libs.hilt.android.compiler)
  ksp("org.jetbrains.kotlin:kotlin-metadata-jvm:2.4.0")
}
