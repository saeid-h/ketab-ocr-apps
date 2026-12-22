package io.github.saeidh.ketab

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import io.github.saeidh.ketab.core.AppUpdate
import io.github.saeidh.ketab.core.AppUpdates
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The app's own updates (ADR 0013): looked for when the user asks, or weekly if they turned that on. The new version is
 * downloaded only when they take the offer, checked against its sha256, and handed to Android's installer.
 */
object AppUpdater {
  sealed interface State {
    /** [answer]: a string resource for Settings (0: nothing to say). */
    data class Idle(val answer: Int = 0) : State
    data class Offer(val update: AppUpdate, val failed: Boolean = false) : State
    data class Downloading(val update: AppUpdate, val done: Long) : State
    data class Ready(val update: AppUpdate, val file: File) : State
  }

  private val _state = MutableStateFlow<State>(State.Idle())
  val state: StateFlow<State> = _state.asStateFlow()

  private val updates = AppUpdates("android", Build.SUPPORTED_ABIS.toList(), BuildConfig.VERSION_NAME)
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var job: Job? = null
  private val cancelled = AtomicBoolean(false)

  fun check(context: Context, quiet: Boolean = false) {
    if (job?.isActive == true) return
    val app = context.applicationContext
    if (!quiet) _state.value = State.Idle(R.string.app_checking)
    job = scope.launch {
      _state.value = try {
        val update = updates.check()
        Settings.get(app).setAppChecked(System.currentTimeMillis())
        if (update != null) State.Offer(update) else State.Idle(if (quiet) 0 else R.string.app_current)
      } catch (e: Exception) {
        Log.w("KetabOCR", "app update check failed", e)
        State.Idle(if (quiet) 0 else R.string.app_no_network)
      }
    }
  }

  /** At start, if the user turned the weekly check on and a week has passed. */
  fun weeklyCheck(context: Context) {
    val settings = Settings.get(context)
    if (settings.appWeekly.value && System.currentTimeMillis() - settings.appChecked > 7 * 24 * 3600_000L) check(context, quiet = true)
  }

  fun later() {
    _state.value = State.Idle()
  }

  fun download(context: Context, update: AppUpdate) {
    val app = context.applicationContext
    cancelled.set(false)
    _state.value = State.Downloading(update, 0)
    job = scope.launch {
      _state.value = try {
        val file = updates.fetch(update, File(app.cacheDir, "update")) { done ->
          if (cancelled.get()) throw CancellationException()
          _state.value = State.Downloading(update, done)
        }
        State.Ready(update, file).also { install(app, it) }
      } catch (e: Exception) {
        if (!cancelled.get()) Log.w("KetabOCR", "app update failed", e)
        State.Offer(update, failed = !cancelled.get())
      }
    }
  }

  fun cancel() = cancelled.set(true)

  /** Android's installer: it asks the user, and checks that the file is signed by whoever signed this app. */
  fun install(context: Context, ready: State.Ready) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", ready.file)
    context.startActivity(
      Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
    )
  }
}
