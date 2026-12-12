# 0010 – One release for every app

Status: accepted, 2026-12-12. Changes where [0006](0006-book-model-pack-on-release.md)'s pack is attached.

## Context

The 0.1 apps were released one by one, each with its own tag (`android-v0.1.0`, `windows-v0.1.1`, …). A user looking
for one app had to find the right release among several; the book model pack sat on the Android release only, and
the Windows, macOS and iOS apps had that tag written into their code. The apps share one model revision and one
upstream release, so they change together.

## Decision

- One tag `release-YYYY.MM.DD` publishes one GitHub Release with **every** app's files, also those of apps that did
  not change, plus the book model pack and one `SHA256SUMS.txt`.
- Each app keeps its own semantic version; the release notes show each app's version and whether it changed since
  the previous release.
- `release.yml` calls the five per-app builders as reusable workflows; a per-app tag no longer publishes anything.
  A `release-test-*` tag makes a draft release, for dry runs.
- Apps download the book pack from the release they were built for (the tag is passed in at build time), other builds
  from the latest release, and from Hugging Face when the file is missing.

## Consequences

- One page to download from (`releases/latest`), one place for the pack; links in the README and manuals stay valid
  across releases.
- Each release uploads every app again (about 400 MB), even unchanged ones.
- A release waits for all five builds; one failing app blocks the release until it is fixed.
- The 0.1 releases stay published, so 0.1 apps keep finding their pack.
