package io.github.saeidh.ketab

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A plain-text crash report the user can copy from Help and send with an issue: errors that close the app, failed
 * book conversions and, on Android 11+, why the system ended the app's last runs (a crash in native code, too little
 * memory, not responding), as the system records it. It holds no text or images read; error messages in it can name a
 * file the app was using.
 */
object CrashLog {
  private const val MAX_CHARS = 64 * 1024  // keep the newest part
  private const val TRACE_CHARS = 8 * 1024
  private lateinit var file: File
  private lateinit var seen: File  // the time of the newest exit already reported
  private lateinit var pending: File  // written when an error closes the app

  /** The last run ended with a crash (an error that closed the app, or, on Android 11+, one the system recorded). */
  var lastRunCrashed = false
    private set

  fun start(context: Context) {
    if (::file.isInitialized) return
    file = File(context.filesDir, "crash.log")
    seen = File(context.filesDir, "crash.seen")
    pending = File(context.filesDir, "crash.pending")
    lastRunCrashed = pending.exists()
    pending.delete()
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, e ->
      runCatching { pending.writeText("") }
      record("Unhandled error in thread ${thread.name}", e.stackTraceToString())
      previous?.uncaughtException(thread, e)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) reportExits(context)
  }

  @Synchronized
  fun record(what: String, details: String) {
    if (!::file.isInitialized) return
    try {
      val text = (if (file.exists()) file.readText() else "") + "=== ${now()} $what\n$environment\n${details.trimEnd()}\n\n"
      file.writeText(text.takeLast(MAX_CHARS))
    } catch (e: Exception) {
      // no room to write: nothing else to do
    }
  }

  /** The report, or null when there is none. */
  fun read(): String? = if (::file.isInitialized && file.exists()) file.readText().ifBlank { null } else null

  private val environment: String
    get() = "Ketab OCR ${BuildConfig.VERSION_NAME} (Android), Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), " +
      "${Build.MANUFACTURER} ${Build.MODEL}, ${Runtime.getRuntime().availableProcessors()} CPUs, " +
      "${Runtime.getRuntime().maxMemory() / 1_048_576} MB heap"

  private fun now() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

  /** The system's record of how earlier runs ended: the ones that were not the user's or the app's own doing. */
  private fun reportExits(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val manager = context.getSystemService(ActivityManager::class.java) ?: return
    val last = seen.takeIf { it.exists() }?.readText()?.toLongOrNull() ?: 0L
    val exits = try {
      manager.getHistoricalProcessExitReasons(null, 0, 10)
    } catch (e: Exception) {
      return
    }
    val reasons = mapOf(
      ApplicationExitInfo.REASON_CRASH to "Java/Kotlin crash",
      ApplicationExitInfo.REASON_CRASH_NATIVE to "crash in native code",
      ApplicationExitInfo.REASON_LOW_MEMORY to "ended by the system: low memory",
      ApplicationExitInfo.REASON_ANR to "not responding (ANR)",
      ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE to "ended by the system: too much resource use",
      ApplicationExitInfo.REASON_INITIALIZATION_FAILURE to "failed to start",
    )
    val crashes = setOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE)
    if (exits.any { it.timestamp > last && it.reason in crashes }) lastRunCrashed = true
    for (exit in exits.filter { it.timestamp > last && it.reason in reasons }.sortedBy { it.timestamp }) {
      val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(exit.timestamp))
      val details = buildString {
        append("At $time: ${reasons[exit.reason]}")
        exit.description?.let { append(", $it") }
        if (exit.pss > 0) append("\nMemory then: ${exit.pss / 1024} MB (PSS), ${exit.rss / 1024} MB (RSS)")
        if (exit.reason == ApplicationExitInfo.REASON_ANR) {  // the trace is text only for ANRs
          exit.traceInputStream?.use { s -> append("\n").append(s.bufferedReader().readText().take(TRACE_CHARS)) }
        }
      }
      record("The app closed unexpectedly", details)
    }
    exits.maxOfOrNull { it.timestamp }?.let { seen.writeText(it.toString()) }
  }
}
