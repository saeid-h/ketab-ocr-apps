plugins {
  alias(libs.plugins.android.library)
}

// The Kotlin port of the ketab-ocr line reader (upstream/ketab-ocr/src/ketab_ocr/ocr.py, bidi.py,
// book/text_lines.py). Pure logic is unit-tested on the JVM (src/test); the OpenCV and ONNX steps are
// checked on a device against the Python reference's golden outputs (src/androidTest).
android {
  namespace = "io.github.saeidh.ketab.core"
  compileSdk = libs.versions.compileSdk.get().toInt()
  buildToolsVersion = libs.versions.buildTools.get()
  // `-PtestBuildType=release` runs the device tests (e.g. Benchmark) with optimized, non-debuggable code
  testBuildType = providers.gradleProperty("testBuildType").getOrElse("debug")

  defaultConfig {
    minSdk = libs.versions.minSdk.get().toInt()
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  // Shared cross-platform test data: samples/ (images, golden outputs) and the pinned models
  // (models/.cache, filled by `uv run scripts/fetch_models.py`).
  sourceSets.getByName("androidTest").assets.srcDirs(
    rootProject.file("../../samples"),
    rootProject.file("../../models/.cache"),
  )
  sourceSets.getByName("test").resources.srcDir(rootProject.file("../../samples/expected"))

  testOptions.unitTests.isReturnDefaultValues = true
}

dependencies {
  api(libs.onnxruntime.android)
  api(libs.opencv)

  testImplementation(libs.junit)
  testImplementation(libs.org.json)  // the real org.json: android.jar only has stubs on the JVM
  androidTestImplementation(libs.junit)
  androidTestImplementation(libs.androidx.test.junit)
  androidTestImplementation(libs.androidx.test.runner)
}
