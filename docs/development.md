# Development

## Everyone

```bash
git clone --recurse-submodules https://github.com/saeid-h/ketab-ocr-apps && cd ketab-ocr-apps
uv run scripts/fetch_models.py
```

[uv](https://docs.astral.sh/uv/) runs every Python script with its own pinned dependencies (PEP 723 headers): no
virtual environment to set up, nothing installed globally. Forgot `--recurse-submodules`? Run
`git submodule update --init`.

## Android (`apps/android`)

Needs JDK 17 or 21, the Android SDK (platform 36, build-tools 36.0.0) — Android Studio brings both — and the models.

```bash
cd apps/android
./gradlew :ocr-core:testDebugUnitTest             # JVM unit tests
./gradlew :ocr-core:connectedDebugAndroidTest     # golden tests on a connected phone or emulator
./gradlew :app:assembleDebug                      # app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
./gradlew :app:installDebug                       # build and install on the connected device
```

Open `apps/android` (not the repository root) in Android Studio. Set `sdk.dir` in `apps/android/local.properties` or
`ANDROID_HOME` if Gradle cannot find the SDK.

| file | what |
|---|---|
| `gradle/libs.versions.toml` | all versions; keep `onnxruntime` and `opencv` equal to the reference's (`scripts/make_golden.py.lock`) |
| `ocr-core/src/main/.../core/` | the pipeline port (see [pipeline-spec.md](pipeline-spec.md)) |
| `app/src/main/.../ui/` | Compose screens: `KetabApp` (the frame), `Workspace` (steps bar, first screen), `StepScreens` (Read, Export, PDFs, books), `SettingsScreen` |
| `app/src/main/res/values*/strings.xml` | English and Farsi texts; add every new string to both |

Tips: the Farsi UI is tested with Settings → Language (it uses AndroidX per-app languages); debug builds have their own app id (`….debug`) and stand beside the released app, or with
`adb shell cmd locale set-app-locales io.github.saeidh.ketab --locales fa`. To put the samples in the photo picker:

```bash
for f in samples/lines/*.png samples/pages/*.jpg; do
  adb push "$f" /sdcard/Pictures/KetabSamples/
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE \
    -d "file:///sdcard/Pictures/KetabSamples/$(basename "$f")"
done
```

Test the share target from a real app (Photos, Files). A `SEND` intent started with `adb shell am start` doesn't
carry the read grant for the image, so the app shows "This image could not be opened".

## Synthetic samples

`swift scripts/render_synthetic.swift` (macOS, uses Core Text for Persian shaping) re-renders `samples/lines/synth_*`
from `samples/synthetic.json`. The PNGs are committed; other platforms never need this.

## Windows

The [.NET 10 SDK](https://dotnet.microsoft.com/download) on Windows, macOS or Linux (the app is Avalonia:
[ADR 0007](decisions/0007-avalonia-for-windows.md)). Fetch the models first (`uv run scripts/fetch_models.py`), then
from `apps/windows`:

```sh
dotnet test                                   # golden tests, book golden test, whole-page reading
dotnet run --project src/Ketab.App            # the app
dotnet publish src/Ketab.App -c Release -r win-x64 --self-contained \
  -p:PublishSingleFile=true -p:IncludeAllContentForSelfExtract=true -p:EnableCompressionInSingleFile=true -o dist
```

The tests and the app run on macOS (arm64) and Windows (x64); the release `.exe` is built on Windows by CI. The
manual's screenshots come from the real app, rendered headless, one language per empty data folder:
`KETAB_OCR_DATA=<empty folder> dotnet run --project tools/Screenshots -- en` (then `fa`). It downloads the book models
into that folder.

## Python

Only uv. The app is `apps/python/ketab_gui.py` (dependencies in its PEP 723 header); `apps/python/pyproject.toml` adds
pytest and ruff for development and must list the same dependencies (a test checks).

```bash
uv run apps/python/ketab_gui.py                                   # the app
uv run scripts/fetch_models.py                                    # the models the tests use
uv run --project apps/python pytest apps/python/tests             # tests, against samples/expected
uv run --project apps/python ruff check apps/python && uv run --project apps/python ruff format apps/python
```

The tests load the app without a screen (`QT_QPA_PLATFORM=offscreen`) and point it at `models/.cache` with
`KETAB_OCR_MODELS`. `KETAB_OCR_DATA` moves the app's data folder (models, list of conversions, `Documents/Ketab OCR`)
to a scratch folder.

## macOS (`apps/macos`)

Swift 6 (Xcode, or just the Command Line Tools: `xcode-select --install`), uv, a Mac with Apple silicon.

```bash
uv run scripts/fetch_models.py                     # the models (the book golden test needs the book models)
uv run apps/macos/tools/fetch_native.py            # ONNX Runtime and PDFium, pinned by sha256, into apps/macos/vendor
swift test --package-path apps/macos               # OpenCV routines, golden and book golden tests
swift run --package-path apps/macos KetabOCR       # the app (models from models/.cache)
apps/macos/tools/make_app.sh                       # the .app and the .dmg in apps/macos/dist
```

With only the Command Line Tools, `swift test` needs the Swift Testing plugin folder:
`-Xswiftc -plugin-path -Xswiftc /Library/Developer/CommandLineTools/usr/lib/swift/host/plugins/testing`. The OpenCV
fixtures are made by `uv run apps/macos/tools/opencv_fixtures.py` (cv2 from the pinned ketab-ocr); the bidi table by
`uv run apps/macos/tools/make_bidi_table.py`. More in [apps/macos/README.md](../apps/macos/README.md).

## iOS (`apps/ios`)

Xcode (with the iOS platform: `xcodebuild -downloadPlatform iOS`), [XcodeGen](https://github.com/yonaskolb/XcodeGen)
(`brew install xcodegen`) and uv. The app compiles the macOS app's `KetabCore` sources, whose tests run with
`swift test --package-path apps/macos`.

```bash
apps/ios/tools/prepare.sh      # ONNX Runtime and PDFium into apps/ios/vendor, the bundled models, KetabOCR.xcodeproj
open apps/ios/KetabOCR.xcodeproj                  # run on a Simulator or your phone (choose your team to sign)
apps/ios/tools/make_ipa.sh     # the unsigned .ipa in apps/ios/dist
```

`KetabOCR.xcodeproj` is generated from `project.yml`: change that file, not the project. More in
[apps/ios/README.md](../apps/ios/README.md).
