package io.github.saeidh.ketab.book

import android.content.Context
import android.net.Uri
import android.util.Log
import io.github.saeidh.ketab.ActiveModels
import io.github.saeidh.ketab.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/**
 * The book model pack (docs/decisions/0006): downloaded once, on the user's request, from the app's GitHub Release
 * and kept in the app's private storage. Every model is checked against the sha256 built into the app (assets
 * book-pack.json, from models/models.lock.json); nothing is sent, the download is a plain GET.
 *
 * One instance per process ([get]): a download keeps going when the user leaves the screen.
 */
class BookModels private constructor(context: Context) {
  private val app = context.applicationContext
  sealed interface State {
    data object Missing : State
    data class Downloading(val done: Long, val total: Long) : State
    data object Ready : State
    data class Failed(val message: Int) : State
  }

  private class Spec(val url: String, val mirror: String, val files: Map<String, Pair<Long, String>>)  // name -> (size, sha256)

  private val spec: Spec = context.assets.open("book-pack.json").use { input ->
    val json = JSONObject(input.readBytes().decodeToString())
    val files = json.getJSONObject("files")
    Spec(
      json.getString("url"),
      json.getString("mirror"),
      files.keys().asSequence().associateWith { name ->
        files.getJSONObject(name).let { it.getLong("size") to it.getString("sha256") }
      },
    )
  }
  private val root = File(context.filesDir, "book-models")
  private val marker = File(root, "verified")
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var job: Job? = null
  private val _state = MutableStateFlow(if (installed()) State.Ready else State.Missing)
  val state: StateFlow<State> = _state.asStateFlow()

  /** Download size: the models (the licence files in the pack are a few kB more). */
  val size: Long = spec.files.values.sumOf { it.first }
  val url: String get() = spec.url

  /** The path of a model in the pack, e.g. "book/layout.onnx"; only meaningful when [state] is Ready. */
  fun file(name: String): File = File(root, name)

  /** Installed: the marker written after a checked download names exactly these hashes, and the sizes match. */
  private fun installed(): Boolean =
    marker.exists() && marker.readText() == fingerprint() &&
      spec.files.all { (name, s) -> File(root, name).length() == s.first }

  private fun fingerprint() = spec.files.entries.sortedBy { it.key }.joinToString("\n") { "${it.key} ${it.value.second}" }

  /** The pack from the app's GitHub Release; if that fails, the same models one by one from Hugging Face. */
  fun download() = install { dir ->
    try {
      get(spec.url) { input, length -> unpack(input, length.takeIf { it > 0 } ?: size, dir) }
    } catch (e: IOException) {
      if (e is BadPack) throw e
      Log.w("KetabOCR", "book pack download failed, trying Hugging Face", e)
      dir.deleteRecursively()
      dir.mkdirs()
      fromMirror(dir)
    }
  }

  private suspend fun fromMirror(dir: File) {
    var done = 0L
    _state.value = State.Downloading(0, size)
    for ((name, expected) in spec.files) {
      val out = File(dir, name)
      out.parentFile?.mkdirs()
      get(spec.mirror + name) { input, _ ->
        val base = done
        val counted = Counted(input) { _state.value = State.Downloading(base + it, size) }
        copyChecked(counted.buffered(1 shl 16), out, name, expected)
      }
      done += expected.first
    }
  }

  private inline fun <T> get(url: String, read: (InputStream, Long) -> T): T {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 20_000
    connection.readTimeout = 30_000
    try {
      if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode} for $url")
      return connection.inputStream.use { read(it, connection.contentLengthLong) }
    } finally {
      connection.disconnect()
    }
  }

  /** Writes [input] to [out]; throws [BadPack] unless size and sha256 match [expected] (when given). */
  private suspend fun copyChecked(input: InputStream, out: File, name: String, expected: Pair<Long, String>?) {
    val buffer = ByteArray(1 shl 16)
    val digest = MessageDigest.getInstance("SHA-256")
    var written = 0L
    out.outputStream().use { o ->
      while (true) {
        coroutineContext.ensureActive()
        val n = input.read(buffer)
        if (n < 0) break
        o.write(buffer, 0, n)
        digest.update(buffer, 0, n)
        written += n
      }
    }
    if (expected != null) {
      val hash = digest.digest().joinToString("") { "%02x".format(it) }
      if (written != expected.first || hash != expected.second) throw BadPack("$name does not match")
    }
  }

  /** Installs the same pack from a file the user picked (e.g. downloaded on a computer); the same checks apply. */
  fun installFile(context: Context, uri: Uri) {
    val resolver = context.applicationContext.contentResolver
    install { dir ->
      val total = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length }?.takeIf { it > 0 } ?: size
      val input = resolver.openInputStream(uri) ?: throw IOException("cannot open $uri")
      input.use { unpack(it, total, dir) }
    }
  }

  private fun install(fetch: suspend (File) -> Unit) {
    if (job?.isActive == true || _state.value == State.Ready) return
    _state.value = State.Downloading(0, size)
    job = scope.launch {
      val tmp = File(root.parentFile, "book-models.part")
      _state.value = try {
        tmp.deleteRecursively()
        tmp.mkdirs()
        fetch(tmp)
        root.deleteRecursively()
        if (!tmp.renameTo(root)) throw IOException("cannot move the models into place")
        marker.writeText(fingerprint())
        // a model update in use may have changed some book models: those too
        val updates = ActiveModels.updates(app)
        updates.fetchMissing(updates.active.bookFiles) { done, total -> _state.value = State.Downloading(done, total) }
        State.Ready
      } catch (e: kotlinx.coroutines.CancellationException) {
        tmp.deleteRecursively()
        State.Missing
      } catch (e: Exception) {
        Log.w("KetabOCR", "book models download failed", e)
        tmp.deleteRecursively()
        State.Failed(if (e is BadPack || e is ZipException) R.string.book_models_bad else R.string.book_models_network)
      }
    }
  }

  fun cancel() {
    job?.cancel()
  }

  fun delete() {
    job?.cancel()
    root.deleteRecursively()
    _state.value = State.Missing
  }

  private class BadPack(message: String) : IOException(message)

  /** Streams the zip into [dir], checking each model's size and sha256 on the way. */
  private suspend fun unpack(input: InputStream, total: Long, dir: File) {
    run {
      val seen = mutableSetOf<String>()
      val counted = Counted(input) { _state.value = State.Downloading(it, total) }
      ZipInputStream(counted.buffered(1 shl 16)).use { zip ->
        while (true) {
          val entry = zip.nextEntry ?: break
          if (entry.isDirectory) continue
          val name = entry.name
          val expected = spec.files[name]
          if (expected == null && name !in setOf("LICENSE", "NOTICE", "pack.json")) continue
          val out = File(dir, name).canonicalFile
          if (!out.path.startsWith(dir.canonicalPath + File.separator)) throw BadPack("bad path $name")
          out.parentFile?.mkdirs()
          copyChecked(zip, out, name, expected)
          if (expected != null) seen += name
        }
      }
      if (seen != spec.files.keys) throw BadPack("missing ${spec.files.keys - seen}")
    }
  }

  /** Reports the bytes read so far (at most every 256 kB). */
  private class Counted(input: InputStream, val report: (Long) -> Unit) : FilterInputStream(input) {
    private var count = 0L
    private var reported = 0L

    private fun add(n: Long) {
      if (n <= 0) return
      count += n
      if (count - reported >= 1 shl 18) {
        reported = count
        report(count)
      }
    }

    override fun read(): Int = super.read().also { if (it >= 0) add(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { add(it.toLong()) }
  }

  companion object {
    @Volatile private var instance: BookModels? = null

    fun get(context: Context): BookModels =
      instance ?: synchronized(this) { instance ?: BookModels(context.applicationContext).also { instance = it } }
  }
}
