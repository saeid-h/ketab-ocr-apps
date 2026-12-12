# 0011 – Model updates inside the apps

Status: accepted, 2026-12-12. Builds on [0002](0002-pinned-bundled-models.md) (pinned models) and
[0010](0010-one-release-for-all-apps.md) (one release).

## Context

Each app reads with the models pinned when it was built. A better reader on the Hub meant a new app version for all five
platforms, and the iPhone app is sideloaded, so updating it is work for the user. Since ketab-ocr 1.8.0 every upstream
release has a Hub tag whose files never change, and MODELS.md upstream defines the reader contract
([iw4p/ketab-ocr#8](https://github.com/iw4p/ketab-ocr/issues/8)): a reader that keeps contract 1 runs in an app built
for an older one.

## Decision

- Every release attaches `models.json` (built by `scripts/make_models_json.py` from the lock): Hub tag and commit, every
  file with size and sha256, the reader contract, the lowest app version per platform, and self-test lines
  (`selftest-*.png`, with sha256 and text).
- Apps check only when the user asks (Help → **Check for model updates**; a weekly check is a setting, off by default).
  They read our latest release's `models.json`; when GitHub can't be reached, the newest tagged `config.json` on the Hub,
  once it lists the contract and the files' sha256.
- A list the app can't use (unknown schema or contract, newer `min_app`) is not offered: the app says it needs an update.
- An update downloads only the files that changed, by commit, into a staging folder, sha256-checked; the new reader must
  read the self-test lines within the list's error bound; then one atomic write switches to it and the set it replaces is
  deleted. On disk: the built-in models plus at most one update set.
- An update set that fails to load, or is in use when the app closes unexpectedly twice in a row, is given up for the
  built-in models, and Help says so. Help also has **Use the built-in model**.
- All five apps, the sideloaded iPhone app included.

## Consequences

- A new reader reaches every app without a new app release, as long as it keeps contract 1.
- The release becomes part of what the apps read at run time: `models.json`'s layout (`schema`) can only grow.
- The self-test lines prove the app can run the reader, not that it is better: that is upstream's benchmark.
- The Hub fallback works only once upstream's `config.json` lists the files' sha256, and only with self-test lines kept
  from an earlier check.
