package io.github.saeidh.ketab.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Model updates (docs/models.md) against a fake release and Hub in a scratch folder, as in the other apps' tests. The
 * self-test reading runs on the device (SelfTestTest); here it is a stand-in that checks it got the new reader.
 */
class ModelUpdatesTest {
  private val root = generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
    .first { File(it, "samples/expected/reference.json").exists() }
  private fun model(name: String) = File(root, "models/.cache/$name")
  private fun sample(name: String) = File(root, "samples/$name")

  private val dir = Files.createTempDirectory("ketab-updates").toFile()
  private val lock = JSONObject(File(root, "models/models.lock.json").readText())
  private var list = list()
  private var github = true
  private var hub: Triple<JSONObject, JSONObject, JSONArray>? = null
  private var corrupt = false
  private var cer = 0.0
  private val downloads = mutableListOf<String>()
  private val served = mutableMapOf<String, ByteArray>()  // stand-ins for model files CI does not fetch
  private val testedReaders = mutableListOf<String>()

  @After
  fun cleanUp() {
    dir.deleteRecursively()
  }

  private fun list(tag: String = "v9.9.9", revision: String = NEW): JSONObject {
    val truth = JSONObject(sample("ground_truth.json").readText())
    val lines = JSONArray()
    for (n in SELFTEST) {
      lines.put(JSONObject().put("image", "selftest-$n").put("sha256", ModelUpdates.sha256(sample("lines/$n").readBytes()))
        .put("text", truth.getString("lines/$n")))
    }
    return JSONObject().put("schema", 1).put("contract", 1).put("hf_repo", "iw4p/ketab-ocr").put("hub_tag", tag)
      .put("revision", revision).put("reader", "v10").put("files", JSONObject(lock.getJSONObject("files").toString()))
      .put("min_app", JSONObject().put("android", "0.2.0"))
      .put("selftest", JSONObject().put("max_cer", 0.05).put("lines", lines))
  }

  /** The app's models as built from the lock, with the reader's (and optionally other files') sha256 made "older". */
  private fun updates(vararg older: String): ModelUpdates {
    val builtIn = ModelSet.fromLock(lock)
    val files = builtIn.files.mapValues { (n, f) -> if (n == "models/v10.onnx" || n in older) f.copy(sha256 = "0".repeat(64)) else f }
    return ModelUpdates(dir, builtIn.copy(files = files), { model(it).readBytes() }, "android", "0.2.0", { reader, _, _ ->
      testedReaders += ModelUpdates.sha256(reader)
      cer
    }).apply {
      get = { url ->
        if (url.startsWith(ModelUpdates.LIST_URL)) {
          if (!github) throw IOException("GitHub can't be reached")
          val name = url.removePrefix(ModelUpdates.LIST_URL)
          if (name == "models.json") list.toString().toByteArray() else sample("lines/" + name.removePrefix("selftest-")).readBytes()
        } else {
          val (refs, config, tree) = hub ?: throw IOException("the Hub can't be reached")
          (if (url.endsWith("/refs")) refs.toString() else if (url.endsWith("config.json")) config.toString() else tree.toString()).toByteArray()
        }
      }
      download = { url, target, progress ->
        val after = url.substringAfter("/resolve/")
        val name = after.substring(41)
        downloads += "$name@${after.take(40)}"
        val stand = served[name]
        when {
          stand != null -> target.writeBytes(stand)
          corrupt -> target.writeBytes(ByteArray(model(name).length().toInt()))
          else -> model(name).copyTo(target, overwrite = true)
        }
        progress(target.length())
      }
    }
  }

  private fun offer(u: ModelUpdates, book: Boolean = false) = u.check(book) as ModelCheck.Offer

  @Test
  fun anUpdateIsDownloadedTestedAndSwitchedTo() {
    val u = updates()
    val offer = offer(u)
    assertEquals(listOf("models/v10.onnx"), offer.download)  // the line finder is the same as the built-in one
    u.install(offer, { _, _ -> })
    assertEquals(listOf("models/v10.onnx@$NEW"), downloads)
    assertEquals(listOf(ModelUpdates.sha256(model("models/v10.onnx"))), testedReaders)
    assertTrue(u.updated)
    assertEquals("v9.9.9" to NEW, u.active.tag to u.active.revision)
    assertEquals(File(dir, "updates/${NEW.take(10)}/models/v10.onnx"), u.updated("models/v10.onnx"))
    assertNull(u.updated(ModelSet.LINES))
    assertFalse(File(dir, "staging").exists())
    assertEquals(ModelCheck.Current, u.check(false))
    assertTrue(updates().updated)  // a new start reads active.json
  }

  @Test
  fun aFileWithTheWrongSha256ChangesNothing() {
    val u = updates()
    corrupt = true
    assertThrows(BadModelFile::class.java) { u.install(offer(u), { _, _ -> }) }
    assertFalse(u.updated)
    assertFalse(File(dir, "staging").exists())
  }

  @Test
  fun aReaderThatFailsTheSelfTestChangesNothing() {
    val u = updates()
    cer = 0.5
    assertThrows(SelfTestFailed::class.java) { u.install(offer(u), { _, _ -> }) }
    assertFalse(u.updated)
  }

  @Test
  fun aFailedSecondUpdateKeepsTheFirst() {
    val u = updates()
    u.install(offer(u), { _, _ -> })
    val first = u.active
    list = list("v9.9.10", "2".repeat(40))
    list.getJSONObject("files").getJSONObject("models/v10.onnx").put("sha256", "f".repeat(64))
    assertThrows(BadModelFile::class.java) { u.install(offer(u), { _, _ -> }) }
    assertEquals(first.revision, updates().active.revision)
  }

  @Test
  fun listsTheAppCannotUseAreNotOffered() {
    val u = updates()
    list.put("contract", 2)
    assertEquals(ModelCheck.AppTooOld, u.check(false))
    list = list().also { it.getJSONObject("min_app").put("android", "9.0.0") }
    assertEquals(ModelCheck.AppTooOld, u.check(false))
    list = list().put("schema", 2)
    assertEquals(ModelCheck.AppTooOld, u.check(false))
  }

  @Test
  fun theSameFilesAreCurrent() {
    list.getJSONObject("files").getJSONObject("models/v10.onnx").put("sha256", "0".repeat(64))
    assertEquals(ModelCheck.Current, updates().check(false))
  }

  @Test
  fun withoutGitHubTheHubListIsUsedWithTheKeptSelfTest() {
    val files = lock.getJSONObject("files")
    val hashes = JSONObject()
    val tree = JSONArray()
    for (n in files.keys()) {
      hashes.put(n, files.getJSONObject(n).getString("sha256"))
      tree.put(JSONObject().put("type", "file").put("path", n).put("size", files.getJSONObject(n).getLong("size")))
    }
    hub = Triple(
      JSONObject().put("tags", JSONArray()
        .put(JSONObject().put("name", "v1.8.0").put("targetCommit", lock.getString("revision")))
        .put(JSONObject().put("name", "v9.9.9").put("targetCommit", NEW))),
      JSONObject().put("default_version", "v10").put("contract", 1).put("files", hashes),
      tree,
    )
    val u = updates()
    github = false
    assertEquals(ModelCheck.Untestable, u.check(false))  // no self-test lines kept yet
    github = true
    u.check(false)  // keeps them
    github = false
    val offer = offer(u)
    assertEquals("v9.9.9", offer.models.tag)
    assertTrue(offer.selfTest.lines.all { it.first.exists() })
    u.install(offer, { _, _ -> })
    assertEquals(NEW, u.active.revision)
  }

  @Test
  fun withoutGitHubAndAHubListWithoutFilesTheCheckFails() {
    hub = Triple(
      JSONObject().put("tags", JSONArray().put(JSONObject().put("name", "v1.8.0").put("targetCommit", NEW))),
      JSONObject().put("default_version", "v10"),
      JSONArray(),
    )
    github = false
    assertThrows(IOException::class.java) { updates().check(false) }
  }

  @Test
  fun bookModelsInstalledAfterAnUpdateGetItsChangedFiles() {
    val english = "a stand-in for book/english.onnx".toByteArray()  // Android CI fetches only the bundled models
    served["book/english.onnx"] = english
    list.getJSONObject("files").put("book/english.onnx", JSONObject().put("size", english.size).put("sha256", ModelUpdates.sha256(english)))
    val u = updates("book/english.onnx")
    val offer = offer(u, book = false)
    assertFalse("book/english.onnx" in offer.download)  // no book models yet: nothing of theirs to download
    u.install(offer, { _, _ -> })
    assertEquals(listOf("book/english.onnx"), u.missing(u.active.bookFiles))
    u.fetchMissing(u.active.bookFiles) { _, _ -> }
    assertTrue(u.missing(u.active.bookFiles).isEmpty())
    assertEquals(File(dir, "updates/${NEW.take(10)}/book/english.onnx"), u.updated("book/english.onnx"))
    assertNull(u.updated("book/layout.onnx"))
  }

  @Test
  fun twoUnexpectedExitsInARowGiveTheUpdateUp() {
    val u = updates()
    u.install(offer(u), { _, _ -> })
    u.checkCrashes(true)
    assertTrue(u.updated)
    u.checkCrashes(true)
    assertFalse(u.updated)
    assertTrue("twice" in u.fellBack)
  }

  @Test
  fun aNormalExitResetsTheCount() {
    val u = updates()
    u.install(offer(u), { _, _ -> })
    u.checkCrashes(true)
    u.checkCrashes(false)
    u.checkCrashes(true)
    assertTrue(u.updated)
  }

  @Test
  fun backToTheBuiltInModels() {
    val u = updates()
    u.install(offer(u), { _, _ -> })
    u.useBuiltIn()
    assertFalse(u.updated)
    assertFalse(File(dir, "updates").exists())
    assertEquals("", u.fellBack)
  }

  @Test
  fun cerCountsEdits() {
    assertEquals(0.0, ModelUpdates.cer("کتاب", "کتاب"), 0.0)
    assertEquals(0.25, ModelUpdates.cer("کتب", "کتاب"), 0.0)
  }

  companion object {
    const val NEW = "1111111111111111111111111111111111111111"
    val SELFTEST = listOf("synth_digits.png", "synth_zwnj.png", "upstream_example_3.png")
  }
}
