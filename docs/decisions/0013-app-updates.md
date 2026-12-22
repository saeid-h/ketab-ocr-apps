# 0013 – The apps look for their own new versions

Status: accepted, 2026-12-21. Builds on [0010](0010-one-release-for-all-apps.md) (one release) and
[0011](0011-model-updates.md) (model updates).

## Context

The apps are not in any store, so nothing told their users about a new version. The release page is public, but few people
come back to look.

## Decision

- Every release attaches `apps.json` (built by `scripts/make_apps_json.py`): for each app its version and files with size and
  sha256, and what is new in English and Farsi, from `whats-new.json`.
- The list is signed (`apps.json.sig`, ECDSA P-256 with SHA-256) with our own key, which costs nothing. The private half is only
  on the maintainer's computer, the public half in every app, and an app refuses a list without that signature. So someone who
  gets into the GitHub account, where the files and their checksums are, still can't offer the apps a false update.
- An app looks only when the user asks (Settings → **Check for a new version**), or once a week if they turn that on. It is off
  by default. The request carries nothing about the user.
- A newer version is offered with its size and what is new, in Settings and on the first screen. **Later** hides it until the
  next check. Nothing is downloaded or installed without the user's say.
- What the offer does depends on what the platform allows:
  - **Android** downloads the APK for the phone's processor, checks its size and sha256 and that it has this app's id and
    signing key, and hands it to Android's installer, which asks the user.
  - **Windows, macOS, Python** open the download in the browser, and say how to replace the old version. An app that
    replaces itself is left for later: the signed list is what it would need, not a paid certificate.
  - **iOS** opens the release page: a sideloaded app can't install its own update.

## Consequences

- `apps.json` is read by released apps: its layout (`schema`) can only grow.
- A release is published in two steps: GitHub builds a draft, and `scripts/sign_release.py` signs and publishes it from the
  maintainer's computer ([releasing](../releasing.md#update-signing)). Losing the key would cut released apps off from updates.
- The signature says the list is ours. It does not remove the warnings of Windows and macOS about apps without a paid
  certificate, and a file downloaded in the browser is not checked by the app.
- The Python app needs one more package, `cryptography`.
- `whats-new.json` must be written anew for every release, in both languages.
- Versions before 0.3 have no such check: their users have to come to the release page once more.
- Android needs the permission to request installs (`REQUEST_INSTALL_PACKAGES`), used only for this.
