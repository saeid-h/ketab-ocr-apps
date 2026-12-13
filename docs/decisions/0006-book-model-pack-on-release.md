# 0006 – Book models as a pack attached to the release, downloaded by the app

Status: accepted, 2026-12-09. Where the pack is attached: changed by [0010](0010-one-release-for-all-apps.md).

## Context

Book mode (whole pages and PDF books) needs Ketab OCR's layout model (`book/layout.onnx`, 172 MB) and three smaller
book models (couplets, English, tables: about 23 MB together). Bundling them would make the Android APK about
250 MB for everyone, including people who only read photos. The app so far has no internet permission.

## Decision

- The book models are a **model pack**: one file with the pinned models (the same Hub revision as
  `models/models.lock.json`), their sha256 and Ketab OCR's Apache-2.0 licence and NOTICE.
- The pack is **attached to the app's GitHub Release** next to the APKs, so the release page carries everything the
  app uses.
- The app **downloads it from the release page** the first time book mode is used, **after a notice** the user
  accepts (size, source, Wi-Fi recommended, nothing of the user's is sent). The download is checked against the sha256
  built into the app; the pack can be deleted in the app.
- The app gets the internet permission for this download only. Images, text and books never leave the phone; the
  privacy texts and manuals say so.
- The image mode keeps its bundled models and keeps working offline without the pack.

## Consequences

- The APK stays small; book mode costs one ~195 MB download.
- The privacy promise changes from "no internet permission" to "internet only to download the book models, on your
  request".
- Each Android release must attach the pack that matches the app's pinned models (the release workflow builds it).
