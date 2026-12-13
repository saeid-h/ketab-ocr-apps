"""Model updates (docs/models.md): the model list, the download, the self-test, the switch and the way back, against a
fake release and Hub in a scratch folder. The reader is the real one (models/.cache), so the self-test reads for real.

Run: uv run --project apps/python pytest apps/python/tests  (models from `uv run scripts/fetch_models.py`)."""

import importlib.util
import json
import shutil
import sys
from pathlib import Path

import pytest
from test_ketab_gui import CACHE, REPO, gui  # noqa: F401  (the gui fixture)

sys.path.insert(0, str(REPO / "scripts"))
_spec = importlib.util.spec_from_file_location("make_models_json", REPO / "scripts/make_models_json.py")
make_models_json = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(make_models_json)

NEW_REVISION = "1" * 40


def release_list(**changes) -> dict:
    """models.json as the release job builds it, for a newer Hub tag on another commit."""
    lock = json.loads((REPO / "models/models.lock.json").read_text(encoding="utf-8"))
    truth = json.loads((REPO / "samples/ground_truth.json").read_text(encoding="utf-8"))
    entry = make_models_json.build(lock, truth)
    entry.update({"hub_tag": "v9.9.9", "revision": NEW_REVISION, **changes})
    return entry


@pytest.fixture
def world(gui, tmp_path, monkeypatch):  # noqa: F811
    """A model folder with the pinned reader in place (its recorded sha256 made "older", so the list's is newer), a
    release that serves ``world.entry`` and Hub downloads copied from models/.cache (``world.corrupt`` breaks them)."""
    folder = tmp_path / "models"
    pinned_files = dict(gui.MODELS)
    pinned_files["models/v10.onnx"] = (gui.MODELS["models/v10.onnx"][0], "0" * 64)
    pinned = gui.ModelSet("v1.8.0", gui.REVISION, "v10", pinned_files, folder)
    for name in pinned.reader_files:
        (folder / name).parent.mkdir(parents=True, exist_ok=True)
        (folder / name).symlink_to(CACHE / name)
    monkeypatch.setattr(gui, "MODEL_DIR", folder)
    monkeypatch.setattr(gui, "PINNED", pinned)
    monkeypatch.setattr(gui, "UPDATES", folder / "updates")
    monkeypatch.setattr(gui, "ACTIVE", folder / "active.json")
    monkeypatch.setattr(gui, "SELFTEST", folder / "selftest")
    monkeypatch.setattr(gui, "fell_back", "")
    gui._reset_models()

    class World:
        entry = release_list()
        github = True
        hub = None  # (refs, config, tree) answers, or None for no Hub
        corrupt = False
        downloads: list = []

    w = World()

    def get(url):
        if url.startswith(gui.MODEL_LIST):
            if not w.github:
                raise OSError("GitHub can't be reached")
            name = url[len(gui.MODEL_LIST) :]
            if name == "models.json":
                return json.dumps(w.entry).encode()
            return (REPO / "samples/lines" / name.removeprefix("selftest-")).read_bytes()
        if w.hub is None:
            raise OSError("the Hub can't be reached")
        refs, config, tree = w.hub
        return json.dumps(refs if url.endswith("/refs") else config if url.endswith("config.json") else tree).encode()

    def hub_download(repo, name, revision, local_dir, tqdm_class=None):
        w.downloads.append((name, revision))
        target = Path(local_dir) / name
        target.parent.mkdir(parents=True, exist_ok=True)
        if w.corrupt:
            target.write_bytes(b"\0" * (CACHE / name).stat().st_size)
        else:
            shutil.copyfile(CACHE / name, target)
        return str(target)

    import huggingface_hub

    monkeypatch.setattr(gui, "_get", get)
    monkeypatch.setattr(huggingface_hub, "hf_hub_download", hub_download)
    yield w
    gui._reset_models()


def test_an_update_is_downloaded_tested_and_switched_to(gui, world):  # noqa: F811
    offer = gui.check_models()
    assert isinstance(offer, gui.Offer)
    assert offer.download == ["models/v10.onnx"]  # the line finder is unchanged: linked, not downloaded
    assert offer.size == gui.MODELS["models/v10.onnx"][0]
    gui.install_update(offer, lambda p: None)
    assert world.downloads == [("models/v10.onnx", NEW_REVISION)]
    m = gui.active()
    assert (m.tag, m.revision, m.folder) == ("v9.9.9", NEW_REVISION, gui.UPDATES / NEW_REVISION[:10])
    assert gui.installed(m.reader_files, m)
    assert not (gui.MODEL_DIR / "staging").exists()
    assert (
        gui.reader().read(REPO / "samples/lines/upstream_example_1.png") == "کتاب خواندن بهترین راه برای یادگیری است."
    )
    assert gui.check_models() == "current"


def test_a_file_with_the_wrong_sha256_changes_nothing(gui, world):  # noqa: F811
    world.corrupt = True
    with pytest.raises(ValueError, match="sha256"):
        gui.install_update(gui.check_models(), lambda p: None)
    assert gui.active() is gui.PINNED and not gui.ACTIVE.exists()
    assert not (gui.MODEL_DIR / "staging").exists()


def test_a_reader_that_fails_the_self_test_changes_nothing(gui, world):  # noqa: F811
    for line in world.entry["selftest"]["lines"]:
        line["text"] = "متنی کاملاً دیگر که در تصویر نیست"
    with pytest.raises(ValueError):
        gui.install_update(gui.check_models(), lambda p: None)
    assert gui.active() is gui.PINNED and not gui.ACTIVE.exists()


def test_a_failed_second_update_keeps_the_first(gui, world):  # noqa: F811
    gui.install_update(gui.check_models(), lambda p: None)
    first = gui.active()
    world.entry = release_list(hub_tag="v9.9.10", revision="2" * 40)
    world.entry["files"]["models/v10.onnx"]["sha256"] = "f" * 64  # what the download won't match
    with pytest.raises(ValueError):
        gui.install_update(gui.check_models(), lambda p: None)
    gui._reset_models()
    assert gui.active() == first


def test_lists_the_app_cannot_use_are_not_offered(gui, world):  # noqa: F811
    world.entry = release_list(contract=2)
    assert gui.check_models() == "app"
    world.entry = release_list(min_app={"python": "9.0.0"})
    assert gui.check_models() == "app"
    world.entry = release_list(schema=2)
    assert gui.check_models() == "app"


def test_the_same_files_are_current(gui, world):  # noqa: F811
    world.entry = release_list()
    world.entry["files"]["models/v10.onnx"]["sha256"] = gui.PINNED.files["models/v10.onnx"][1]
    assert gui.check_models() == "current"


def test_without_github_the_hub_list_is_used_with_the_kept_self_test(gui, world):  # noqa: F811
    lock_files = world.entry["files"]
    refs = {
        "tags": [{"name": "v1.8.0", "targetCommit": gui.REVISION}, {"name": "v9.9.9", "targetCommit": NEW_REVISION}]
    }
    config = {"default_version": "v10", "contract": 1, "files": {n: f["sha256"] for n, f in lock_files.items()}}
    tree = [{"type": "file", "path": n, "size": f["size"]} for n, f in lock_files.items()]
    world.hub = (refs, config, tree)
    world.github = False
    assert gui.check_models() == "untestable"  # no self-test lines kept yet
    world.github = True
    gui.check_models()  # keeps them
    world.github = False
    offer = gui.check_models()
    assert isinstance(offer, gui.Offer) and offer.models.tag == "v9.9.9"
    gui.install_update(offer, lambda p: None)
    assert gui.active().revision == NEW_REVISION


def test_without_github_and_a_hub_list_without_files_the_check_fails(gui, world):  # noqa: F811
    world.hub = ({"tags": [{"name": "v1.8.0", "targetCommit": gui.REVISION}]}, {"default_version": "v10"}, [])
    world.github = False
    with pytest.raises(OSError):
        gui.check_models()


def test_an_update_that_does_not_load_falls_back_to_the_pinned_models(gui, world):  # noqa: F811
    gui.install_update(gui.check_models(), lambda p: None)
    broken = gui.active().folder / "models/v10.onnx"
    broken.unlink()
    broken.write_bytes(b"\0" * gui.MODELS["models/v10.onnx"][0])  # right size, not a model
    gui._reset_models()
    assert (
        gui.reader().read(REPO / "samples/lines/upstream_example_1.png") == "کتاب خواندن بهترین راه برای یادگیری است."
    )
    assert gui.active() is gui.PINNED and not gui.ACTIVE.exists() and not gui.UPDATES.exists()
    assert "did not load" in gui.fell_back


def test_two_unexpected_exits_in_a_row_give_the_update_up(gui, world):  # noqa: F811
    gui.install_update(gui.check_models(), lambda p: None)
    gui.check_update_crashes(True)
    assert gui.ACTIVE.exists()
    gui.check_update_crashes(True)
    assert not gui.ACTIVE.exists() and gui.active() is gui.PINNED
    assert "twice" in gui.fell_back


def test_a_normal_exit_resets_the_count(gui, world):  # noqa: F811
    gui.install_update(gui.check_models(), lambda p: None)
    gui.check_update_crashes(True)
    gui.check_update_crashes(False)
    gui.check_update_crashes(True)
    assert gui.ACTIVE.exists()


def test_back_to_the_built_in_models(gui, world):  # noqa: F811
    gui.install_update(gui.check_models(), lambda p: None)
    gui.use_pinned()
    assert gui.active() is gui.PINNED and not gui.UPDATES.exists()
    assert gui.fell_back == ""  # asked for: nothing to report
