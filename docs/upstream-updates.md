# Following upstream

ketab-ocr is under active development (nine releases in its first week). These apps follow its releases on purpose,
one at a time:

```bash
uv run scripts/bump_upstream.py v1.7.0    # submodule → tag, models.lock.json → the Hub tag's commit and hashes
uv run scripts/fetch_models.py            # download the new model files
# set the same version in scripts/make_golden.py's header, then:
uv lock --script scripts/make_golden.py
uv run scripts/make_golden.py             # new expected outputs
git diff --stat samples/                  # what changed in the reference's results
```

`bump_upstream.py` pins the commit of the Hub tag with the same name as the release. A release without a Hub tag
stops it; `--main` pins the newest commit on `main` instead (as before tags existed), but ask upstream to tag first.

Then:

1. Read the upstream release notes and diff the pipeline sources:
   `git -C upstream/ketab-ocr diff -M <old> <new> -- src/ketab_ocr/`. Files that move (1.6.2 sorted the book code
   into `layout/`, `lines/`, `models/`, `output/`) hide real changes in a plain diff: compare function by function.
2. Update [pipeline-spec.md](pipeline-spec.md) and each app's port for every change in those files.
3. Check the OpenCV and ONNX Runtime versions in `scripts/make_golden.py.lock` against each app's pinned versions.
4. Run every app's golden tests; open one pull request `chore(upstream): ketab-ocr 1.7.0` with all of it.
5. Release the apps with a CHANGELOG line naming the new ketab-ocr version.

A new default reader (as `v10` in 1.7.0) means changing `models/<version>.onnx` in `models.lock.json`, the apps' model paths and the
`MODEL_VERSION` shown in About screens.
