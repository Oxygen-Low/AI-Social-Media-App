plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
}

// Release versioning: defaults for local builds, overridden by CI from the release
// workflow. The workflow (.github/workflows/release.yml) sets VERSION_NAME
// (tag or auto-bumped version) and VERSION_CODE (previous release's code + 1,
// starting at 1 when there are no releases yet; strictly increasing for updates).
val releaseVersionName =
  providers.environmentVariable("VERSION_NAME").orNull?.takeIf { it.isNotBlank() } ?: "1.0.0"
val releaseVersionCode =
  providers.environmentVariable("VERSION_CODE").orNull?.toIntOrNull() ?: 1

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.free.aisocialmedia.sim"
    minSdk = 24
    targetSdk = 36
    versionCode = releaseVersionCode
    versionName = releaseVersionName

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Release signing. Locally: put my-upload-key.jks in the repo root (gitignored) and set
  // KEYSTORE_PASSWORD / KEY_PASSWORD env vars. In CI the release workflow decodes the
  // KEYSTORE_BASE64 repository secret to a temp file and sets KEYSTORE_PATH plus the
  // password/alias env vars below. See RELEASING.md for the exact keytool commands.
  signingConfigs {
    create("release") {
      val keystorePath =
        providers.environmentVariable("KEYSTORE_PATH").orNull ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword =
        providers.environmentVariable("KEYSTORE_PASSWORD").orNull
          ?: providers.environmentVariable("STORE_PASSWORD").orNull
      keyAlias = providers.environmentVariable("KEY_ALIAS").orNull ?: "upload"
      keyPassword =
        providers.environmentVariable("KEY_PASSWORD").orNull
          ?: providers.environmentVariable("KEYSTORE_PASSWORD").orNull
          ?: providers.environmentVariable("STORE_PASSWORD").orNull
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Robolectric extracts a large native runtime under java.io.tmpdir; keep
// unit-test temp files inside the project build dir instead of the system
// temp drive (which can be small/full on dev machines).
tasks.withType<org.gradle.api.tasks.testing.Test> {
  val robolectricTmpDir =
    layout.buildDirectory.dir("robolectric-tmp").get().asFile.apply { mkdirs() }
  systemProperty("java.io.tmpdir", robolectricTmpDir.absolutePath)
}

// Export Room schemas to app/schemas/ so database migrations can be written
// and tested against exact previous schemas (see DatabaseMigrations.kt).
ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // AI text/image generation uses BeaverNet + AI Horde directly (see com.example.ai);
  // Firebase is no longer a dependency of this app.
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  // implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  // Real org.json for JVM unit tests (android.jar only ships method stubs).
  testImplementation("org.json:json:20240303")
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
