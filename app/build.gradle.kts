import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps = Properties().apply {
  if (keystorePropsFile.exists()) {
    keystorePropsFile.inputStream().use { load(it) }
  }
}

fun signingProp(envKey: String, propKey: String): String? =
  System.getenv(envKey)?.takeIf { it.isNotBlank() }
    ?: keystoreProps.getProperty(propKey)?.takeIf { it.isNotBlank() }

val releaseStorePath = signingProp("WEBHID_KEYSTORE_PATH", "storeFile")
val releaseStorePassword = signingProp("WEBHID_KEYSTORE_PASSWORD", "storePassword")
val releaseKeyAlias = signingProp("WEBHID_KEY_ALIAS", "keyAlias")
val releaseKeyPassword = signingProp("WEBHID_KEY_PASSWORD", "keyPassword")
val hasReleaseSigning = listOf(
  releaseStorePath,
  releaseStorePassword,
  releaseKeyAlias,
  releaseKeyPassword,
).all { it != null } && file(releaseStorePath!!).exists()

android {
  namespace = "org.eightv.webhid"
  compileSdk = 36

  defaultConfig {
    applicationId = "org.eightv.webhid"
    minSdk = 29
    targetSdk = 36
    versionCode = 4
    versionName = "1.0.3"
  }

  signingConfigs {
    if (hasReleaseSigning) {
      create("release") {
        storeFile = file(releaseStorePath!!)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      if (hasReleaseSigning) {
        signingConfig = signingConfigs.getByName("release")
      }
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      val hasNdk = !System.getenv("ANDROID_NDK_HOME").isNullOrBlank() ||
        file("${System.getenv("LOCALAPPDATA") ?: ""}/Android/Sdk/ndk").exists() ||
        file("${System.getenv("ANDROID_HOME") ?: ""}/ndk").exists()
      if (hasNdk) {
        ndk {
          debugSymbolLevel = "FULL"
        }
      }
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
    aidl = false
    buildConfig = true
    shaders = false
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.webkit)
  implementation(libs.shizuku.api)
  implementation(libs.shizuku.provider)

  debugImplementation(libs.androidx.compose.ui.tooling)

  testImplementation(libs.junit)
  testImplementation(libs.json)
}

val playServiceAccountPath = System.getenv("PLAY_SERVICE_ACCOUNT_JSON")
  ?.takeIf { it.isNotBlank() }
  ?: "${System.getProperty("user.home")}/.android/keystores/omnivault-play-service-account.json"

if (file(playServiceAccountPath).exists()) {
  tasks.register<Exec>("publishReleaseBundle") {
    group = "publishing"
    description = "Builds and publishes the signed release .aab to Google Play Internal testing."
    dependsOn("bundleRelease")
    workingDir = rootProject.projectDir
    commandLine(
      "python",
      "scripts/publish_play.py",
      "--package",
      "org.eightv.webhid",
      "--service-account",
      playServiceAccountPath,
      "--track",
      "internal",
      "--status",
      "draft",
    )
  }
}
