# Releasing

## Versions and tags

Every app has its own [semantic version](https://semver.org/) and tag prefix; a tag starts that app's release
workflow, which builds the files and attaches them to a GitHub Release.

| app | tag | release files | workflow |
|---|---|---|---|
| Android | `android-v0.1.0` | `ketab-ocr-android-<v>-arm64-v8a.apk`, `-armeabi-v7a.apk`, `-x86_64.apk`, `SHA256SUMS.txt`, the manuals | `.github/workflows/android-release.yml` |
| Windows | `windows-v0.1.0` | `KetabOCR-<v>-windows-x64.exe` (one file, nothing to install), `SHA256SUMS.txt`, the manuals | `.github/workflows/windows-release.yml` |
| Python | `python-v0.1.0` | `ketab_gui.py`, `SHA256SUMS.txt`, the manuals | `.github/workflows/python-release.yml` |
| macOS | `macos-v0.1.0` | `KetabOCR-<v>-macos-arm64.dmg`, `SHA256SUMS.txt`, the manuals | `.github/workflows/macos-release.yml` |
| iOS | `ios-v0.1.0` | `KetabOCR-<v>-ios.ipa` (unsigned, for sideloading), `SHA256SUMS.txt`, the manuals | `.github/workflows/ios-release.yml` |

Release notes name the ketab-ocr release and model revision used and thank Ketab OCR's author.

## Android release, step by step

1. On `main`, with CI green: set `versionCode` (+1) and `versionName` in `apps/android/app/build.gradle.kts`; move the
   `CHANGELOG.md` entry from *unreleased* to the date.
2. Update the manual's screenshots if the UI changed (see below).
3. Commit (`chore(android): release 0.1.0`), then tag and push:
   ```bash
   git tag android-v0.1.0 && git push origin android-v0.1.0
   ```
4. The workflow fetches the models, runs the unit tests, builds the signed release APKs and publishes the release.
   Check the release page, install the arm64 APK on a phone, read a sample.

### Windows release

1. Set `<Version>` in `apps/windows/src/Ketab.App/Ketab.App.csproj` and write the `## Windows` section of the
   CHANGELOG.
2. Test the `KetabOCR.exe` from the Windows CI run (its artifact) on a Windows PC: read an image, a PDF page, convert
   a book.
3. Tag `windows-v<version>` on `main` and push the tag. The workflow runs the tests on Windows, builds the `.exe` and
   publishes the release. The `.exe` is not code-signed: Windows SmartScreen asks once (More info → Run anyway); the
   manuals say so.

The app downloads the book models from the pack attached to the Android release of the same model revision
(`ModelPack.ReleaseTag` in `apps/windows/src/Ketab.App/ModelPack.cs`), or from Hugging Face.

### Signing

Android only installs updates signed with the same key, so the release key must never change or leak:

- It lives **outside the repository** (`*.jks` and `*.keystore` are git-ignored), with a backup in a password manager.
- GitHub Actions gets it through repository secrets: `ANDROID_KEYSTORE_BASE64` (the keystore file, base64),
  `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`. The workflow decodes the keystore and
  passes it to Gradle as `KETAB_KEYSTORE`, `KETAB_KEYSTORE_PASSWORD`, `KETAB_KEY_ALIAS`, `KETAB_KEY_PASSWORD`.
- Without these secrets the workflow fails instead of publishing unsigned APKs.

Creating the key once (keep the passwords):

```bash
keytool -genkeypair -v -keystore ketab-release.jks -alias ketab -keyalg RSA -keysize 4096 -validity 10000
base64 -i ketab-release.jks | gh secret set ANDROID_KEYSTORE_BASE64
gh secret set ANDROID_KEYSTORE_PASSWORD; gh secret set ANDROID_KEY_ALIAS; gh secret set ANDROID_KEY_PASSWORD
```

## Python release, step by step

1. On `main`, with Python CI green: set `APP_VERSION` in `apps/python/ketab_gui.py`; move the `CHANGELOG.md` entry
   under `## Python` from *unreleased* to the date.
2. Update the manual's screenshots if the UI changed (see below).
3. Commit (`chore(python): release 0.1.0`), then tag and push: `git tag python-v0.1.0 && git push origin python-v0.1.0`.
4. The workflow checks that the tag matches `APP_VERSION`, runs the tests and publishes `ketab_gui.py` with the
   checksums and the manuals. Check it with `uv run https://github.com/saeid-h/ketab-ocr-apps/releases/download/python-v0.1.0/ketab_gui.py`.

## macOS release, step by step

1. On `main`, with macOS CI green: set the version in `apps/macos/VERSION`; move the `CHANGELOG.md` entry under
   `## macOS` from *unreleased* to the date.
2. Update the manual's screenshots if the UI changed (see below).
3. Commit (`chore(macos): release 0.1.0`), then tag and push: `git tag macos-v0.1.0 && git push origin macos-v0.1.0`.
4. The workflow checks that the tag matches `VERSION`, runs the tests, builds the app and publishes the `.dmg` with the
   checksums and the manuals. The app is signed ad hoc only (not notarized): users allow it once in System Settings.

## iOS release, step by step

1. On `main`, with iOS CI green: set the version in `apps/ios/VERSION`; move the `CHANGELOG.md` entry under `## iOS`
   from *unreleased* to the date.
2. Update the manual's screenshots if the UI changed (see below).
3. Commit (`chore(ios): release 0.1.0`), then tag and push: `git tag ios-v0.1.0 && git push origin ios-v0.1.0`.
4. The workflow checks that the tag matches `VERSION`, builds the unsigned `.ipa` and publishes it with the checksums
   and the manuals. Users sign it with their own Apple ID when they install it (Sideloadly, AltStore).

## Manual screenshots

Each app's manual (`docs/manuals/<app>/en.md`, `fa.md`) shows the app in English and in Farsi. For Android, use an
emulator (clean status bar) and the samples:

```bash
adb shell settings put global sysui_demo_allowed 1
adb shell am broadcast -a com.android.systemui.demo -e command enter
adb shell am broadcast -a com.android.systemui.demo -e command clock -e hhmm 1000
adb exec-out screencap -p > docs/manuals/android/images/en/01-home.png
```

For the Python app, `apps/python/tools/screenshots.py` renders the real window with no screen (Qt's offscreen
platform). Give each language its own empty data folder, so the downloads are shown (and tested):

```bash
KETAB_OCR_DATA=$(mktemp -d) uv run --project apps/python apps/python/tools/screenshots.py en
KETAB_OCR_DATA=$(mktemp -d) uv run --project apps/python apps/python/tools/screenshots.py fa
```

For the Mac app, `apps/macos/tools/screenshots.sh` starts the app built by `make_app.sh` with a scratch data folder
and captures only its own window (`screencapture -l`), in both languages, reading the samples and converting the test
book. The first run may ask to allow screen recording for the terminal.

Keep the file names the manuals use; replace both languages together.
