package io.github.saeidh.ketab.book

import ai.onnxruntime.OrtEnvironment
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import io.github.saeidh.ketab.MainActivity
import io.github.saeidh.ketab.ActiveModels
import io.github.saeidh.ketab.CrashLog
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.core.KetabOcr
import io.github.saeidh.ketab.core.book.BookJob
import io.github.saeidh.ketab.core.book.CoupletModel
import io.github.saeidh.ketab.core.book.EnglishReader
import io.github.saeidh.ketab.core.book.LayoutDetector
import io.github.saeidh.ketab.core.book.TableModel
import io.github.saeidh.ketab.core.book.BookModels as Models

/**
 * Runs the waiting book conversions one after another, in the background with a notification (a book takes minutes).
 * After every page the job is saved, so a stop, a crash or a restart of the phone loses at most one page.
 */
class BookWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
  private val jobs = BookJobs.get(context)

  companion object {
    private const val CHANNEL = "books"
    private const val PROGRESS_ID = 1
  }

  override suspend fun getForegroundInfo(): ForegroundInfo = foreground(applicationContext.getString(R.string.book_notify_starting), 0, 0)

  private fun foreground(text: String, done: Int, total: Int): ForegroundInfo {
    channel()
    val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
      .setSmallIcon(R.drawable.ic_launcher_monochrome)
      .setContentTitle(applicationContext.getString(R.string.book_notify_title))
      .setContentText(text)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setProgress(total, done, total == 0)
      .setContentIntent(openApp())
      .build()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ForegroundInfo(PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else ForegroundInfo(PROGRESS_ID, notification)
  }

  private fun channel() {
    val manager = applicationContext.getSystemService(NotificationManager::class.java)
    manager.createNotificationChannel(
      NotificationChannel(CHANNEL, applicationContext.getString(R.string.book_notify_channel), NotificationManager.IMPORTANCE_LOW),
    )
  }

  private fun openApp(): PendingIntent = PendingIntent.getActivity(
    applicationContext, 0,
    Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
  )

  private suspend fun show(text: String, done: Int, total: Int) {
    // a worker restarted in the background may not be allowed a foreground service: it then runs without one
    runCatching { setForeground(foreground(text, done, total)) }
  }

  override suspend fun doWork(): Result {
    CrashLog.start(applicationContext)  // the worker can run without the app's screen
    var models: Models? = null
    try {
      while (true) {
        val job = jobs.next() ?: break
        val pack = BookModels.get(applicationContext)
        if (pack.state.value != BookModels.State.Ready) {
          jobs.update(job.id) { it.copy(state = BookJobs.State.FAILED, failed = true) }
          continue
        }
        models = models ?: load(pack)
        convert(job, models)
      }
    } finally {
      models?.close()
    }
    return Result.success()
  }

  private fun load(pack: BookModels): Models {
    val env = OrtEnvironment.getEnvironment()
    val context = applicationContext
    val updates = ActiveModels.updates(context)
    updates.fetchMissing(updates.active.bookFiles) { _, _ -> }  // a model update's book files, if the pack came after it
    fun file(name: String) = ActiveModels.bookFile(context, name).path
    return Models(
      reader = ActiveModels.reader(context),
      layout = LayoutDetector(env, file("book/layout.onnx")),
      couplets = CoupletModel(env, file("book/couplets.onnx")),
      english = EnglishReader(env, file("book/english.onnx")),
      tables = TableModel(env, file("book/tables.onnx")),
    )
  }

  private suspend fun convert(start: BookJobs.Job, models: Models) {
    val id = start.id
    jobs.update(id) { it.copy(state = BookJobs.State.RUNNING, secondsPerPage = 0.0) }
    val total = start.pages.size
    val job = BookJob(jobs.dir(id)).also { it.readPageSizes(jobs.source(id)) }
    try {
      PdfRenderer(ParcelFileDescriptor.open(jobs.source(id), ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
        var measured = 0
        var seconds = 0.0
        for ((k, index) in start.pages.withIndex()) {
          if (jobs.job(id)?.state != BookJobs.State.RUNNING) return  // stopped or deleted
          show(applicationContext.getString(R.string.book_notify_page, start.title, k + 1, total), k, total)
          if (!job.isDone(index)) {
            val t0 = System.nanoTime()
            job.analyze(models, renderer, index, jobs.source(id).path)
            seconds += (System.nanoTime() - t0) / 1e9
            measured++
          }
          val perPage = if (measured > 0) seconds / measured else 0.0
          jobs.update(id) { it.copy(done = k + 1, secondsPerPage = perPage) }
        }
        if (jobs.job(id)?.state != BookJobs.State.RUNNING) return
        jobs.update(id) { it.copy(state = BookJobs.State.WRITING) }
        show(applicationContext.getString(R.string.book_notify_writing, start.title), 0, 0)
        jobs.out(id).deleteRecursively()
        job.write(start.pages, start.title, start.formats, renderer, jobs.out(id))
      }
      jobs.update(id) { it.copy(state = BookJobs.State.DONE) }
      notifyDone(start.title, failed = false)
    } catch (e: kotlinx.coroutines.CancellationException) {
      // the system stopped the worker: WorkManager runs it again later, and the job goes on from its last page
      jobs.update(id) { if (it.state == BookJobs.State.RUNNING || it.state == BookJobs.State.WRITING) it.copy(state = BookJobs.State.QUEUED) else it }
      throw e
    } catch (e: Throwable) {  // also OutOfMemoryError: the job is marked, the next one still runs
      Log.w("KetabOCR", "book conversion failed", e)
      CrashLog.record("Book conversion failed", e.stackTraceToString())
      jobs.update(id) { it.copy(state = BookJobs.State.FAILED, failed = true) }
      notifyDone(start.title, failed = true)
    }
  }

  private fun notifyDone(title: String, failed: Boolean) {
    channel()
    val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
      .setSmallIcon(R.drawable.ic_launcher_monochrome)
      .setContentTitle(title)
      .setContentText(applicationContext.getString(if (failed) R.string.book_notify_failed else R.string.book_notify_done))
      .setAutoCancel(true)
      .setContentIntent(openApp())
      .build()
    val allowed = Build.VERSION.SDK_INT < 33 ||
      ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    if (allowed) NotificationManagerCompat.from(applicationContext).notify(title.hashCode(), notification)
  }
}
