package io.github.saeidh.ketab.core

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** One model file: its size and sha256. */
data class ModelFile(val size: Long, val sha256: String)

/** A set of model files from one Hub commit: the one the app came with, or one a model update installed. */
data class ModelSet(val tag: String, val revision: String, val reader: String, val files: Map<String, ModelFile>) {
  val readerFile get() = "models/$reader.onnx"
  val readerFiles get() = listOf(readerFile, LINES)
  val bookFiles get() = files.keys.filter { it.startsWith("book/") && it != LINES }

  fun toJson(): JSONObject = JSONObject()
    .put("tag", tag).put("revision", revision).put("reader", reader)
    .put("files", JSONObject().also { o -> files.forEach { (n, f) -> o.put(n, JSONObject().put("size", f.size).put("sha256", f.sha256)) } })

  companion object {
    const val LINES = "book/lines.onnx"

    /** The set models/models.lock.json describes. */
    fun fromLock(lock: JSONObject): ModelSet {
      val files = files(lock.getJSONObject("files"))
      val reader = files.keys.single { it.startsWith("models/") }.removePrefix("models/").removeSuffix(".onnx")
      return ModelSet(lock.getString("upstream_tag"), lock.getString("revision"), reader, files)
    }

    fun files(o: JSONObject): Map<String, ModelFile> =
      o.keys().asSequence().associateWith { o.getJSONObject(it).let { f -> ModelFile(f.getLong("size"), f.getString("sha256")) } }
  }
}

/** The sample lines a new reader must read before the app switches to it. */
data class SelfTest(val maxCer: Double, val lines: List<Pair<File, String>>)

/** The answer to a check: a newer set to offer, or why there is none. */
sealed interface ModelCheck {
  /** A newer set; [download] are the files to fetch ([size] bytes). */
  data class Offer(val models: ModelSet, val download: List<String>, val size: Long, val selfTest: SelfTest) : ModelCheck
  data object Current : ModelCheck
  /** This app is too old for the newer model. */
  data object AppTooOld : ModelCheck
  /** No self-test lines kept yet (GitHub could not be reached the first time). */
  data object Untestable : ModelCheck
}

/** The new reader misread the self-test lines. */
class SelfTestFailed(val cer: Double) : Exception("the new model misread the sample lines (${"%.1f".format(100 * cer)}% of the letters)")

/** A downloaded file whose sha256 is not the listed one. */
class BadModelFile(name: String) : IOException("$name does not match its sha256")

/**
 * Model updates (docs/models.md, ADR 0011), the same steps in every app: the model list from the latest release (the
 * Hub's newest tagged config.json when GitHub can't be reached), only the changed files downloaded by commit and
 * sha256-checked into a staging folder, the self-test lines read with the new reader, then one atomic rename switches
 * to it. The update folder holds only the files that differ from the ones the app came with: [updated] gives such a
 * file, and null means the built-in one.
 *
 * @param dir the app's folder for updates (holds active.json, updates/, selftest/)
 * @param builtIn the models the app came with
 * @param builtInBytes the built-in reader and line finder (assets)
 * @param platform this app's key in the list's min_app
 * @param selfTestCer reads the self-test lines with a reader and line finder; the mean character error rate
 */
class ModelUpdates(
  private val dir: File,
  val builtIn: ModelSet,
  private val builtInBytes: (String) -> ByteArray,
  private val platform: String,
  private val appVersion: String,
  private val selfTestCer: (reader: ByteArray, lines: ByteArray, test: SelfTest) -> Double,
  private val hubRepo: String = "iw4p/ketab-ocr",
) {
  /** Fetches a URL (the list, the self-test images, the Hub's answers). Replaced in tests. */
  var get: (String) -> ByteArray = ::defaultGet

  /** Downloads a URL into a file, reporting bytes done. Replaced in tests. */
  var download: (String, File, (Long) -> Unit) -> Unit = ::defaultDownload

  /** Why the app went back to its built-in models during this run, to show once ("" when it didn't). */
  var fellBack = ""
    private set

  private val activeFile = File(dir, "active.json")
  private val updatesDir = File(dir, "updates")
  private val selfTestDir = File(dir, "selftest")
  private fun folder(set: ModelSet) = File(updatesDir, set.revision.take(10))

  private var cached: ModelSet? = null

  /** The set the app reads with. */
  val active: ModelSet get() = cached ?: loadActive().also { cached = it }

  val updated: Boolean get() = active !== builtIn

  private fun differs(set: ModelSet, name: String) = builtIn.files[name]?.sha256 != set.files.getValue(name).sha256

  /** A model of the active set that the update changed (null: use the built-in one). */
  fun updated(name: String): File? = file(active, name)

  private fun file(set: ModelSet, name: String): File? =
    if (set !== builtIn && name in set.files && differs(set, name)) File(folder(set), name) else null

  /** The reader or line finder of the active set. */
  fun bytes(name: String): ByteArray = updated(name)?.readBytes() ?: builtInBytes(name)

  private fun present(f: File, m: ModelFile) = f.isFile && f.length() == m.size

  /** Files of the active set the update changed that are not downloaded yet (book models installed after the update). */
  fun missing(names: Collection<String>): List<String> =
    if (!updated) emptyList() else names.filter { n -> file(active, n)?.let { !present(it, active.files.getValue(n)) } == true }

  private fun loadActive(): ModelSet = try {
    if (!activeFile.exists()) builtIn else {
      val d = JSONObject(activeFile.readText())
      val set = ModelSet(d.getString("tag"), d.getString("revision"), d.getString("reader"), ModelSet.files(d.getJSONObject("files")))
      if (set.readerFiles.all { n -> !differs(set, n) || present(File(folder(set), n), set.files.getValue(n)) }) set else builtIn
    }
  } catch (e: Exception) {
    builtIn
  }

  // ------------------------------------------------------------------ checking

  /** A newer set to offer, or why there is none. Throws [IOException] when neither list can be read.
   * @param bookInstalled the book models are installed: their changes are part of the update too */
  fun check(bookInstalled: Boolean): ModelCheck {
    val entry = try {
      releaseList()
    } catch (first: Exception) {
      try {
        hubList()
      } catch (e: FileNotFoundException) {
        return ModelCheck.Untestable
      } catch (e: Exception) {
        throw first as? IOException ?: IOException(first)
      }
    }
    if (entry.optInt("schema") != LIST_SCHEMA || entry.optInt("contract") !in CONTRACTS) return ModelCheck.AppTooOld
    val minimum = entry.optJSONObject("min_app")?.optString(platform, "0") ?: "0"
    if (compareVersions(appVersion, minimum) < 0) return ModelCheck.AppTooOld
    val files = ModelSet.files(entry.getJSONObject("files"))
    val set = ModelSet(entry.getString("hub_tag"), entry.getString("revision"), entry.getString("reader"), files)
    val needed = set.readerFiles + if (bookInstalled) set.bookFiles else emptyList()
    if (needed.any { it !in files }) return ModelCheck.AppTooOld
    if (needed.none { active.files[it]?.sha256 != files.getValue(it).sha256 }) return ModelCheck.Current
    val download = needed.filter { differs(set, it) && !sameAsActiveUpdate(set, it) }
    val selftest = entry.getJSONObject("selftest")
    val lines = selftest.getJSONArray("lines").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
      .map { File(it.getString("image")) to it.getString("text") }
    return ModelCheck.Offer(set, download, download.sumOf { files.getValue(it).size }, SelfTest(selftest.getDouble("max_cer"), lines))
  }

  private fun sameAsActiveUpdate(set: ModelSet, name: String) =
    updated && active.files[name]?.sha256 == set.files.getValue(name).sha256 && name in active.files && differs(active, name)

  /** models.json of the latest release; its self-test images are kept (sha256-checked) for later checks. */
  private fun releaseList(): JSONObject {
    val entry = JSONObject(get(LIST_URL + "models.json").decodeToString())
    selfTestDir.mkdirs()
    val lines = JSONArray()
    val listed = entry.getJSONObject("selftest").getJSONArray("lines")
    for (i in 0 until listed.length()) {
      val line = listed.getJSONObject(i)
      val image = line.getString("image")
      val sha = line.getString("sha256")
      val path = File(selfTestDir, File(image).name)
      if (!path.exists() || sha256(path.readBytes()) != sha) {
        val data = get(LIST_URL + image)
        if (sha256(data) != sha) throw BadModelFile(image)
        path.writeBytes(data)
      }
      lines.put(JSONObject().put("image", path.path).put("text", line.getString("text")))
    }
    val selftest = JSONObject().put("max_cer", entry.getJSONObject("selftest").getDouble("max_cer")).put("lines", lines)
    File(selfTestDir, "selftest.json").writeText(selftest.toString())
    entry.put("selftest", selftest)
    return entry
  }

  /** The newest tagged config.json on the Hub, when it lists the reader contract and every file's sha256
   * (iw4p/ketab-ocr MODELS.md); the self-test lines kept from the last release list (FileNotFoundException without). */
  private fun hubList(): JSONObject {
    val api = "https://huggingface.co/api/models/$hubRepo"
    val tags = JSONObject(get("$api/refs").decodeToString()).getJSONArray("tags")
    val tag = (0 until tags.length()).map { tags.getJSONObject(it) }
      .filter { parseVersion(it.getString("name").removePrefix("v")).any { p -> p > 0 } }
      .maxWithOrNull { a, b -> compareVersions(a.getString("name").removePrefix("v"), b.getString("name").removePrefix("v")) }
      ?: throw IOException("the Hub has no version tags")
    val commit = tag.getString("targetCommit")
    val config = JSONObject(get("https://huggingface.co/$hubRepo/resolve/$commit/config.json").decodeToString())
    val hashes = config.optJSONObject("files")
    if (!config.has("contract") || hashes == null) throw IOException("the Hub's config.json does not list its files yet")
    val tree = JSONArray(get("$api/tree/$commit?recursive=true").decodeToString())
    val sizes = (0 until tree.length()).map { tree.getJSONObject(it) }.filter { it.optString("type") == "file" }
      .associate { it.getString("path") to it.getLong("size") }
    val kept = File(selfTestDir, "selftest.json")
    if (!kept.exists()) throw FileNotFoundException("no self-test lines kept yet")
    val files = JSONObject()
    for (name in hashes.keys()) sizes[name]?.let { files.put(name, JSONObject().put("size", it).put("sha256", hashes.getString(name))) }
    return JSONObject()
      .put("schema", LIST_SCHEMA).put("contract", config.getInt("contract")).put("hub_tag", tag.getString("name"))
      .put("revision", commit).put("reader", config.getString("default_version")).put("files", files)
      .put("min_app", JSONObject()).put("selftest", JSONObject(kept.readText()))
  }

  // ------------------------------------------------------------------ installing

  /** Downloads the offer into a staging folder (sha256-checked), reads the self-test lines with the new reader, then
   * switches to it in one step and deletes the update it replaces. On any failure nothing changes.
   * @param progress (bytes done, bytes in all) while downloading, then (-1, -1) while testing */
  fun install(offer: ModelCheck.Offer, progress: (Long, Long) -> Unit, cancelled: () -> Boolean = { false }) {
    val set = offer.models
    val staging = File(dir, "staging")
    staging.deleteRecursively()
    try {
      staging.mkdirs()
      for (name in set.files.keys.filter { differs(set, it) && it !in offer.download && sameAsActiveUpdate(set, it) }) {
        val from = File(folder(active), name)
        if (present(from, set.files.getValue(name))) from.copyTo(File(staging, name), overwrite = true)
      }
      var done = 0L
      for (name in offer.download) {
        if (cancelled()) throw InterruptedException("cancelled")
        val start = done
        fetch(set, name, File(staging, name)) { progress(start + it, offer.size) }
        done += set.files.getValue(name).size
      }
      progress(-1, -1)
      fun staged(name: String) = if (differs(set, name)) File(staging, name).readBytes() else builtInBytes(name)
      val cer = selfTestCer(staged(set.readerFile), staged(ModelSet.LINES), offer.selfTest)
      if (cer > offer.selfTest.maxCer) throw SelfTestFailed(cer)
      if (cancelled()) throw InterruptedException("cancelled")
      val target = folder(set)
      target.deleteRecursively()
      updatesDir.mkdirs()
      if (!staging.renameTo(target)) throw IOException("cannot move the update into place")
    } catch (e: Exception) {
      staging.deleteRecursively()
      throw e
    }
    val old = if (updated) folder(active) else null
    val part = File(dir, "active.json.part")
    part.writeText(set.toJson().toString(2))
    if (!part.renameTo(activeFile)) throw IOException("cannot switch to the update")  // the switch
    if (old != null && old != folder(set)) old.deleteRecursively()
    cached = null
  }

  /** Downloads the files [missing] names into the active update's folder. */
  fun fetchMissing(names: Collection<String>, progress: (Long, Long) -> Unit) {
    val missing = missing(names)
    val total = missing.sumOf { active.files.getValue(it).size }
    var done = 0L
    for (name in missing) {
      val start = done
      fetch(active, name, File(folder(active), name)) { progress(start + it, total) }
      done += active.files.getValue(name).size
    }
  }

  private fun fetch(set: ModelSet, name: String, target: File, progress: (Long) -> Unit) {
    target.parentFile?.mkdirs()
    download("https://huggingface.co/$hubRepo/resolve/${set.revision}/$name", target, progress)
    if (sha256(target) != set.files.getValue(name).sha256) {
      target.delete()
      throw BadModelFile(name)
    }
  }

  // ------------------------------------------------------------------ the way back

  /** Back to the built-in models; the update is deleted. With a reason, it is shown once in Help. */
  fun useBuiltIn(reason: String = "") {
    activeFile.delete()
    updatesDir.deleteRecursively()
    if (reason.isNotEmpty()) fellBack = reason
    cached = null
  }

  /** At start: an update in use when the app closed unexpectedly twice in a row is given up. */
  fun checkCrashes(lastRunCrashed: Boolean) {
    val counter = File(dir, "update-crashes.txt")
    if (!activeFile.exists() || !lastRunCrashed) {
      counter.delete()
      return
    }
    val count = (counter.takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() ?: 0) + 1
    if (count >= 2) {
      counter.delete()
      useBuiltIn("the app closed unexpectedly twice in a row with the updated models")
    } else {
      dir.mkdirs()
      counter.writeText(count.toString())
    }
  }

  companion object {
    const val LIST_SCHEMA = 1
    val CONTRACTS = setOf(1)
    const val LIST_URL = "https://github.com/saeid-h/ketab-ocr-apps/releases/latest/download/"

    /** The character error rate: edits needed to turn [text] into [truth], per letter of [truth]. */
    fun cer(text: String, truth: String): Double {
      var previous = IntArray(truth.length + 1) { it }
      for (i in 1..text.length) {
        val row = IntArray(truth.length + 1)
        row[0] = i
        for (j in 1..truth.length) {
          row[j] = minOf(previous[j] + 1, row[j - 1] + 1, previous[j - 1] + if (text[i - 1] == truth[j - 1]) 0 else 1)
        }
        previous = row
      }
      return previous[truth.length].toDouble() / maxOf(1, truth.length)
    }

    private fun parseVersion(v: String) = v.split('.').map { p -> p.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }

    fun compareVersions(a: String, b: String): Int {
      val x = parseVersion(a)
      val y = parseVersion(b)
      for (i in 0 until maxOf(x.size, y.size)) {
        val c = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
        if (c != 0) return c
      }
      return 0
    }

    private fun hex(digest: ByteArray) = digest.joinToString("") { "%02x".format(it) }

    fun sha256(data: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(data))

    fun sha256(file: File): String {
      val md = MessageDigest.getInstance("SHA-256")
      file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
          val n = input.read(buffer)
          if (n < 0) break
          md.update(buffer, 0, n)
        }
      }
      return hex(md.digest())
    }

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
      connectTimeout = 30_000
      readTimeout = 30_000
      instanceFollowRedirects = true
    }.also { if (it.responseCode !in 200..299) throw IOException("HTTP ${it.responseCode} for $url") }

    internal fun defaultGet(url: String): ByteArray = open(url).let { c -> try { c.inputStream.use { it.readBytes() } } finally { c.disconnect() } }

    internal fun defaultDownload(url: String, target: File, progress: (Long) -> Unit) {
      val c = open(url)
      try {
        c.inputStream.use { input ->
          target.outputStream().use { output ->
            val buffer = ByteArray(1 shl 16)
            var done = 0L
            while (true) {
              val n = input.read(buffer)
              if (n < 0) break
              output.write(buffer, 0, n)
              done += n
              progress(done)
            }
          }
        }
      } finally {
        c.disconnect()
      }
    }
  }
}
