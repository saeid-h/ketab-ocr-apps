# Releasing

## One release for every app

Each app keeps its own [semantic version](https://semver.org/), but they are released together: one tag
`release-YYYY.MM.DD` builds **every** app's files in one GitHub Release, also those of apps that did not change
([ADR 0010](decisions/0010-one-release-for-all-apps.md)). The 0.1 releases (`android-v0.1.0`, `windows-v0.1.1`, …)
stay published; old apps keep downloading the book models from them.

| app | version in | release files | builder |
|---|---|---|---|
| Android | `appVersion` (and `versionCode` +1) in `apps/android/app/build.gradle.kts` | `ketab-ocr-android-<v>-arm64-v8a.apk`, `-armeabi-v7a.apk`, `-x86_64.apk`, manual zip | `android-release.yml` |
| Windows | `<Version>` in `apps/windows/src/Ketab.App/Ketab.App.csproj` | `KetabOCR-<v>-windows-x64.exe` (one file, nothing to install), manual zip | `windows-release.yml` |
| Python | `APP_VERSION` in `apps/python/ketab_gui.py` | `ketab_gui.py`, manual zip | `python-release.yml` |
| macOS | `apps/macos/VERSION` | `KetabOCR-<v>-macos-arm64.dmg`, manual zip | `macos-release.yml` |
| iOS | `apps/ios/VERSION` | `KetabOCR-<v>-ios.ipa` (unsigned, for sideloading), manual zip | `ios-release.yml` |

`.github/workflows/release.yml` runs on the tag. It calls the five builders (reusable workflows: they run the app's
tests, build its files and hand them over as an artifact; they publish nothing themselves), then builds the book model
pack `ketab-book-models-<revision>.zip` and the model list `models.json` with its `selftest-*.png` lines (what the
apps read when they check for model updates; [models.md](models.md#model-updates)) and the app list `apps.json` (what they
read when they check for a new version of themselves; [ADR 0013](decisions/0013-app-updates.md)), writes `SHA256SUMS.txt` over every
file and makes a **draft** release. The draft is signed and published from the maintainer's computer
([Update signing](#update-signing)).
`scripts/release_notes.py` writes the notes: a table of the apps with their versions (an app whose version did not
change since the previous `release-*` tag is marked *unchanged*), the ketab-ocr release and model revision used, the
thanks to Ketab OCR's author, and each changed app's CHANGELOG section.

### Where the apps get the book models

Release builds get their tag at build time (Android `-PreleaseTag`, Windows `-p:ReleaseTag`, macOS and iOS
`KETAB_RELEASE_TAG` into Info.plist) and download `ketab-book-models-<revision>.zip` from that release. Other builds
(CI, local) use `releases/latest`. When the file is not there (another model revision), the apps download the models
from Hugging Face at the pinned revision instead.

### Step by step

1. On `main`, with every CI green: set each changed app's version (above); in `CHANGELOG.md` turn each app's
   `### Unreleased` into `### [<version>] – <date>`.
   Write `whats-new.json` anew: two or three plain sentences in English and Farsi, shown in every app when it offers the new
   version.
2. Update the manuals' screenshots if a UI changed (see below).
3. Test the apps from the CI artifacts (Windows `.exe`, Android APK, …) on real devices.
4. Dry run (optional): push a tag `release-test-<n>`. The workflow builds everything and makes a **draft** release
   (unreleased CHANGELOG sections allowed). Check the files and notes, then delete the draft and the tag:
   `gh release delete release-test-<n> --cleanup-tag`.
5. Commit (`chore: release 2026.12.20`), then tag and push:
   ```bash
   git tag release-2026.12.20 && git push origin release-2026.12.20
   ```
6. When the workflow is done, look at the draft, then sign and publish it, with that tag checked out:
   ```bash
   uv run scripts/sign_release.py release-2026.12.20
   ```
   Don't publish the draft on the website: without `apps.json.sig` no app can check for updates.
7. Check the release page: every file there, `sha256sum -c SHA256SUMS.txt`, install the Android APK on a phone and
   read a sample, convert a book in one app (the book models come from the new release), and **Check for model
   updates** and **Check for a new version** in an app of the previous release (it should offer the new version; on Android,
   install it that way).

Notes per app:

- **Android** releases are signed with the release key (below); without the secrets the builder fails.
- **Windows**: the `.exe` is not code-signed. SmartScreen asks once (More info → Run anyway); the manuals say so.
- **macOS**: the app is signed ad hoc only (not notarized): users allow it once in System Settings.
- **iOS**: the `.ipa` is unsigned; users sign it with their own Apple ID when they install it (Sideloadly, AltStore).
- **Python**: check it with `uv run https://github.com/saeid-h/ketab-ocr-apps/releases/download/<tag>/ketab_gui.py`.

## Android signing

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

## Update signing

The apps accept the list of new versions (`apps.json`) only with a signature (`apps.json.sig`) made with our own free key, an
ECDSA P-256 pair ([ADR 0013](decisions/0013-app-updates.md)). Its public half is in every app.

- The private key is **only on the maintainer's computer**, in `~/.config/ketab-ocr/update-signing-key.pem` (or where
  `KETAB_UPDATE_KEY` says): never in the repository, in GitHub's secrets or in CI. Keep an offline backup.
- `scripts/sign_release.py <tag>` compares the draft's `apps.json` with the checkout and with the files on GitHub, signs it,
  uploads the signature and publishes the release.
- If the key is lost, released apps can no longer find updates, and their users have to come to the release page once. If it
  leaks, make a new one, change it in every app and release.
- `samples/app-update` is a list signed with this key (version 0.0.1, so no app is ever offered it): every app's tests check
  it with the public key inside the app.

Creating the key once, and signing the sample with it:

```bash
(umask 077; mkdir -p ~/.config/ketab-ocr; openssl ecparam -name prime256v1 -genkey -noout -out ~/.config/ketab-ocr/update-signing-key.pem)
openssl ec -in ~/.config/ketab-ocr/update-signing-key.pem -pubout -outform DER | base64   # the public half, for the apps
openssl dgst -sha256 -sign ~/.config/ketab-ocr/update-signing-key.pem -out samples/app-update/apps.json.sig samples/app-update/apps.json
```

## Manual screenshots

Each app's manual (`docs/manuals/<app>/en.md`, `fa.md`) shows the app in English and in Farsi. For Android, use an
emulator (clean status bar) and the worn samples (`samples/pages/golestan_worn.png`, `samples/book/golestan_worn.pdf`), which
have lines to check. The pictures have the same names in every manual: `01-home`, `02-read`, `03-check`, `04-export`, `05-pdf`,
`06-book-read`, `07-book-check`, `08-book-export`, `09-settings`, `11-dark`.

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

The Windows app's `apps/windows/tools/Screenshots` does the same with Avalonia's headless platform, on any OS
(`KETAB_OCR_DATA=$(mktemp -d) dotnet run --project apps/windows/tools/Screenshots -- en fa`). Both walk through the app as a user
would and stop with an error when a step does not work, so they are a test too.

For the Mac app, `apps/macos/tools/screenshots.sh` starts the app built by `make_app.sh` with a scratch data folder
and captures only its own window (`screencapture -l`), in both languages, with a photo and the test book at every step.
`apps/ios/tools/screenshots.sh` does the same on the Simulator. `KETAB_SHOTS=<folder>` makes either write somewhere else. The first run may ask to allow screen recording for the terminal.

Keep the file names the manuals use; replace both languages together.

### Demo GIFs

Each manual opens with a short demo, `images/<lang>/demo.gif` (12 fps or less, at most 900 px wide, a palette per
GIF; a few hundred KB). All show the worn page 3 of the test book (`samples/pages/golestan_worn.png`): read it, correct a line,
export. Needs `ffmpeg`.
The README shows the Windows one (English).

- **Python** and **Windows** render the real window offscreen, frame by frame:
  `KETAB_OCR_DATA=<scratch> uv run --project apps/python apps/python/tools/demo.py en` (then `fa`), and
  `KETAB_OCR_DATA=<scratch> dotnet run --project apps/windows/tools/Screenshots -- demo en fa`.
- **Android**: on an emulator, `adb shell screenrecord /sdcard/demo.mp4` while opening the image, reading it, correcting a line
  and going to Export; then ffmpeg (1.8× speed, last frame held 2.5 s, 360 px wide).
- **iOS**: `xcrun simctl io <device> recordVideo` while the app starts with `KETAB_OCR_OPEN=<page>` and `KETAB_OCR_STEP=demo`;
  then ffmpeg (320 px wide).
- **macOS**: pictures of the app's own window (`screencapture -l <window id>`, never the whole screen) one after another, while
  it reads the page and the lines are corrected from the keyboard; then ffmpeg (8 fps, 900 px wide, `format=rgb24`, or the
  window's transparent corners make the file many times larger).
