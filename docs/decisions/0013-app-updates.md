# 0013 – The apps look for their own new versions

Status: accepted, 2026-12-21. Builds on [0010](0010-one-release-for-all-apps.md) (one release) and
[0011](0011-model-updates.md) (model updates).

## Context

The apps are not in any store, so nothing told their users about a new version. The release page is public, but few people
come back to look.

## Decision

- Every release attaches `apps.json` (built by `scripts/make_apps_json.py`): for each app its version and files with size and
  sha256, and what is new in English and Farsi, from `whats-new.json`.
- An app looks only when the user asks (Settings → **Check for a new version**), or once a week if they turn that on. It is off
  by default. The request carries nothing about the user.
- A newer version is offered with its size and what is new, in Settings and on the first screen. **Later** hides it until the
  next check. Nothing is downloaded or installed without the user's say.
- What the offer does depends on what the platform allows:
  - **Android** downloads the APK for the phone's processor, checks its size and sha256 and that it has this app's id and
    signing key, and hands it to Android's installer, which asks the user.
  - **Windows, macOS, Python** open the download in the browser, and say how to replace the old version. The Windows and Mac
    apps are not signed by a certificate authority, so an app that replaced itself would teach people to trust the wrong thing.
  - **iOS** opens the release page: a sideloaded app can't install its own update.

## Consequences

- `apps.json` is read by released apps: its layout (`schema`) can only grow.
- `whats-new.json` must be written anew for every release, in both languages.
- Versions before 0.3 have no such check: their users have to come to the release page once more.
- Android needs the permission to request installs (`REQUEST_INSTALL_PACKAGES`), used only for this.
