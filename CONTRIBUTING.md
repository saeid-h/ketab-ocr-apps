# Contributing

Thank you for helping. Issues and pull requests are welcome in English or Farsi.

## Ways to help

- **A photo or scan it reads badly.** Open an issue with the image (only images you may share) and what it should
  read. These are the most useful reports. If the Python reference (`ketab-ocr`) reads it badly too, it is a model
  problem: please also report it [upstream](https://github.com/iw4p/ketab-ocr/issues).
- **An app.** Each platform is a phase in the [roadmap](ROADMAP.md); pick an open issue of the current milestone.
- **Translations and manuals.** The UI strings and `docs/manuals/` in English and Farsi.

## Ground rules

1. **The Python reference is the truth.** Every app reproduces `ketab-ocr`'s pipeline step by step
   ([docs/pipeline-spec.md](docs/pipeline-spec.md)) and must pass its golden tests on [samples/](samples/MANIFEST.md).
   Improving the reading itself belongs upstream, in ketab-ocr; then we follow its release.
2. **Never edit upstream code here.** `upstream/ketab-ocr` is a submodule; update it with `scripts/bump_upstream.py`.
3. **Pinned models.** Apps bundle the files in `models/models.lock.json` and nothing else.
4. **Credit.** Keep the credits to Ketab OCR and its author in READMEs, About screens, manuals and release notes.
   Files ported from ketab-ocr keep their Apache-2.0 header (see [NOTICE](NOTICE)).

## Workflow

- Branch from `main`: `feat/android-page-mode`, `fix/windows-crash-on-tiff`, `docs/manual-fa`.
- Commits follow [Conventional Commits](https://www.conventionalcommits.org/) with the app as scope:
  `feat(android): …`, `fix(windows): …`, `docs(manual): …`, `test(samples): …`, `ci: …`, `chore(upstream): …`.
- Open a pull request; CI runs the checks of the folders you touched. `main` is protected: a pull request needs green
  CI to merge.
- User-visible changes get a line in [CHANGELOG.md](CHANGELOG.md) under the app's next version.

## Setting up

```bash
git clone --recurse-submodules https://github.com/saeid-h/ketab-ocr-apps && cd ketab-ocr-apps
uv run scripts/fetch_models.py      # needs uv: https://docs.astral.sh/uv/
```

Then follow the app's section in [docs/development.md](docs/development.md).

## Adding a platform or a mode

1. Read [docs/architecture.md](docs/architecture.md) and [docs/pipeline-spec.md](docs/pipeline-spec.md).
2. Write the port with the golden tests first: contrast images, line boxes, crops, text, for every sample.
3. Add a CI workflow filtered to the app's folder and a release workflow on the app's tag prefix
   ([docs/releasing.md](docs/releasing.md)).
4. Write the user manual in English and Farsi with screenshots (`docs/manuals/<app>/`) before the first release.
5. Record notable decisions as an ADR in [docs/decisions/](docs/decisions/).
