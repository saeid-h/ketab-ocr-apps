import groovy.json.JsonOutput
import groovy.json.JsonSlurper

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
}

// The models are pinned in models/models.lock.json and downloaded (sha256-checked) into models/.cache by
// `uv run scripts/fetch_models.py`. They are bundled in the APK so the app works offline from the first start.
val repoRoot = rootProject.file("../..")
@Suppress("UNCHECKED_CAST")
val lock = JsonSlurper().parse(repoRoot.resolve("models/models.lock.json")) as Map<String, Any>
val bundledModels = listOf("models/v10.onnx", "book/lines.onnx")

// The book models are not bundled: they are the model pack (scripts/make_model_pack.py), attached to the app's GitHub
// Release and downloaded in the app (docs/decisions/0006). The app checks each file against these hashes.
@Suppress("UNCHECKED_CAST")
val packFiles = (lock["files"] as Map<String, Map<String, Any>>).filterValues { it["pack"] == "book" }
  .mapValues { (_, spec) -> mapOf("size" to spec["size"], "sha256" to spec["sha256"]) }
val packName = "ketab-book-models-${(lock["revision"] as String).take(10)}.zip"
val appVersion = "0.3.0"
// The pack is attached to every combined release: release builds get their tag (-PreleaseTag=release-…), other builds
// use the latest release. -PbookPackUrl=http://localhost:8000/<pack> (with `adb reverse tcp:8000 tcp:8000`) tests the
// download before a release.
val releasePath = providers.gradleProperty("releaseTag").map { "download/$it" }.getOrElse("latest/download")
val packUrl = providers.gradleProperty("bookPackUrl")
  .getOrElse("https://github.com/saeid-h/ketab-ocr-apps/releases/$releasePath/$packName")

abstract class CopyModels : DefaultTask() {
  @get:InputFiles
  abstract val models: ConfigurableFileCollection

  @get:Internal
  abstract val cacheDir: DirectoryProperty

  @get:Input
  abstract val packJson: Property<String>

  @get:InputFile
  abstract val lockFile: RegularFileProperty

  @get:OutputDirectory
  abstract val outputDir: DirectoryProperty

  @TaskAction
  fun copy() {
    val cache = cacheDir.get().asFile
    val out = outputDir.get().asFile
    out.deleteRecursively()
    for (model in models) {
      if (!model.exists()) {
        throw GradleException("${model.path} is missing: run `uv run scripts/fetch_models.py` in the repository root")
      }
      model.copyTo(out.resolve(model.relativeTo(cache).path))
    }
    out.resolve("book-pack.json").writeText(packJson.get())
    // the models the app came with, for model updates (docs/models.md)
    lockFile.get().asFile.copyTo(out.resolve("models.lock.json"))
  }
}

val copyModels = tasks.register<CopyModels>("copyModels") {
  cacheDir.set(repoRoot.resolve("models/.cache"))
  models.from(bundledModels.map { repoRoot.resolve("models/.cache/$it") })
  packJson.set(JsonOutput.prettyPrint(JsonOutput.toJson(mapOf(
    "url" to packUrl,
    // fallback: the same files, one by one, from the model's own home on Hugging Face at the pinned revision
    "mirror" to "https://huggingface.co/${lock["hf_repo"]}/resolve/${lock["revision"]}/",
    "files" to packFiles,
  ))))
  lockFile.set(repoRoot.resolve("models/models.lock.json"))
  outputDir.set(layout.buildDirectory.dir("generated/models"))
}

// Release signing comes from the environment (GitHub Actions secrets); without it the release APK is unsigned.
val keystore = System.getenv("KETAB_KEYSTORE")?.let(::file)?.takeIf { it.exists() }

android {
  namespace = "io.github.saeidh.ketab"
  compileSdk = libs.versions.compileSdk.get().toInt()
  buildToolsVersion = libs.versions.buildTools.get()

  defaultConfig {
    applicationId = "io.github.saeidh.ketab"
    minSdk = libs.versions.minSdk.get().toInt()
    targetSdk = libs.versions.targetSdk.get().toInt()
    versionCode = 3
    versionName = appVersion
    buildConfigField("String", "MODEL_VERSION", "\"v10\"")
    buildConfigField("String", "UPSTREAM_VERSION", "\"${lock["upstream_tag"]}\"")
    buildConfigField("String", "MODEL_REVISION", "\"${(lock["revision"] as String).take(10)}\"")
  }

  signingConfigs {
    if (keystore != null) {
      create("release") {
        storeFile = keystore
        storePassword = System.getenv("KETAB_KEYSTORE_PASSWORD")
        keyAlias = System.getenv("KETAB_KEY_ALIAS")
        keyPassword = System.getenv("KETAB_KEY_PASSWORD")
      }
    }
  }

  buildTypes {
    debug {
      applicationIdSuffix = ".debug"  // a test build sits beside the released app and leaves its data alone
    }
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      if (keystore != null) signingConfig = signingConfigs.getByName("release")
    }
  }

  // One APK per processor type; nearly all phones need arm64-v8a.
  splits {
    abi {
      isEnable = true
      reset()
      include("arm64-v8a", "armeabi-v7a", "x86_64")
      isUniversalApk = false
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

  // Compressed native libraries make the APK download about half as big (they are unpacked once at install).
  packaging {
    jniLibs.useLegacyPackaging = true
  }
}

androidComponents {
  onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(copyModels, CopyModels::outputDir)
  }
}

dependencies {
  implementation(project(":ocr-core"))
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.appcompat)
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.core)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.work.runtime)
}
