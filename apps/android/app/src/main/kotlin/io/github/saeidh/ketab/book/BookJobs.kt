package io.github.saeidh.ketab.book

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import io.github.saeidh.ketab.core.book.BookFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Book conversions, one folder each under the app's private storage (`files/books/<id>/`): the PDF (`source.pdf`),
 * the job (`job.json`), the analysed pages and pictures (see [io.github.saeidh.ketab.core.book.BookJob]) and the
 * finished files (`out/`). Jobs run one at a time in [BookWorker], oldest first; a stopped or interrupted job goes on
 * from the page where it stopped.
 */
class BookJobs private constructor(private val context: Context) {
  enum class State { QUEUED, RUNNING, WRITING, DONE, STOPPED, FAILED }

  data class Job(
    val id: String,
    val title: String,
    val created: Long,
    val pageCount: Int,  // pages in the PDF
    val pages: List<Int>,  // the pages to convert, 0-based, in order
    val formats: Set<BookFormat>,
    val state: State,
    val done: Int = 0,  // pages analysed
    val secondsPerPage: Double = 0.0,  // measured in this run, for the time left
    val failed: Boolean = false,  // the conversion failed (not stopped by the user)
  )

  /** A PDF picked for conversion, not started yet. */
  data class Draft(val id: String, val title: String, val pageCount: Int)

  private val root = File(context.filesDir, "books")
  private val _jobs = MutableStateFlow(load())
  val jobs: StateFlow<List<Job>> = _jobs.asStateFlow()

  /** A picked PDF waiting for the user to choose pages and formats. */
  private val _draft = MutableStateFlow<Draft?>(null)
  val draft: StateFlow<Draft?> = _draft.asStateFlow()

  fun dir(id: String) = File(root, id)
  fun source(id: String) = File(dir(id), "source.pdf")
  fun out(id: String) = File(dir(id), "out")

  fun outputs(job: Job): List<Pair<BookFormat, File>> =
    BookFormat.entries.filter { it in job.formats }.map { it to File(out(job.id), it.file) }.filter { it.second.isFile }

  private fun load(): List<Job> = (root.listFiles() ?: emptyArray()).mapNotNull { dir ->
    runCatching { read(JSONObject(File(dir, "job.json").readText())) }.getOrNull()
  }.map { if (it.state == State.RUNNING || it.state == State.WRITING) it.copy(state = State.QUEUED) else it }  // interrupted
    .sortedByDescending { it.created }

  private fun read(j: JSONObject) = Job(
    id = j.getString("id"),
    title = j.getString("title"),
    created = j.getLong("created"),
    pageCount = j.getInt("page_count"),
    pages = j.getJSONArray("pages").let { a -> List(a.length()) { a.getInt(it) } },
    formats = j.getJSONArray("formats").let { a -> List(a.length()) { BookFormat.valueOf(a.getString(it)) }.toSet() },
    state = State.valueOf(j.getString("state")),
    done = j.optInt("done"),
    failed = j.optBoolean("failed"),
  )

  private fun write(job: Job) {
    val j = JSONObject().put("id", job.id).put("title", job.title).put("created", job.created).put("page_count", job.pageCount)
      .put("pages", JSONArray(job.pages)).put("formats", JSONArray(job.formats.map { it.name })).put("state", job.state.name)
      .put("done", job.done).put("failed", job.failed)
    val tmp = File(dir(job.id), "job.json.part")
    tmp.writeText(j.toString())
    tmp.renameTo(File(dir(job.id), "job.json"))
  }

  fun job(id: String): Job? = _jobs.value.firstOrNull { it.id == id }

  /** Changes a job and saves it (the worker calls this after every page). */
  fun update(id: String, change: (Job) -> Job) {
    var changed: Job? = null
    _jobs.update { list -> list.map { if (it.id == id) change(it).also { c -> changed = c } else it } }
    changed?.let { if (dir(it.id).isDirectory) write(it) }
  }

  /** Copies a picked PDF into a new job folder and offers it for setup; null when it is not a readable PDF. */
  suspend fun importPdf(uri: Uri): Draft? = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val name = runCatching {
      resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()
    resolver.openInputStream(uri)?.use { importStream(it, name?.substringBeforeLast('.') ?: "book") }
  }

  private fun importStream(input: InputStream, title: String): Draft? {
    discardDraft()
    val id = UUID.randomUUID().toString()
    val pdf = source(id).also { it.parentFile?.mkdirs() }
    pdf.outputStream().use { input.copyTo(it) }
    val count = runCatching {
      PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { it.pageCount }
    }.getOrNull()
    if (count == null || count == 0) {
      dir(id).deleteRecursively()
      return null
    }
    return Draft(id, title, count).also { _draft.value = it }
  }

  /** The user closed the setup without starting. */
  fun discardDraft() {
    _draft.value?.let { dir(it.id).deleteRecursively() }
    _draft.value = null
  }

  fun start(draft: Draft, title: String, pages: List<Int>, formats: Set<BookFormat>) {
    val job = Job(draft.id, title.ifBlank { draft.title }, System.currentTimeMillis(), draft.pageCount, pages, formats, State.QUEUED)
    write(job)
    _draft.value = null
    _jobs.update { listOf(job) + it }
    run()
  }

  /** Stops after the page being read; the pages done so far are kept. */
  fun stop(id: String) = update(id) { if (it.state == State.QUEUED || it.state == State.RUNNING) it.copy(state = State.STOPPED) else it }

  fun resume(id: String) {
    update(id) { it.copy(state = State.QUEUED, failed = false) }
    run()
  }

  fun delete(id: String) {
    stop(id)
    _jobs.update { list -> list.filter { it.id != id } }
    dir(id).deleteRecursively()
  }

  /** The next job to run: the oldest waiting one. */
  fun next(): Job? = _jobs.value.filter { it.state == State.QUEUED }.minByOrNull { it.created }

  /** Makes sure a worker runs the queue (one more run is appended if one is running now). */
  fun run() {
    if (_jobs.value.none { it.state == State.QUEUED }) return
    val request = OneTimeWorkRequestBuilder<BookWorker>()
      .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
      .build()
    WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
  }

  companion object {
    const val WORK = "book-conversions"

    @Volatile private var instance: BookJobs? = null

    fun get(context: Context): BookJobs =
      instance ?: synchronized(this) { instance ?: BookJobs(context.applicationContext).also { instance = it } }
  }
}
