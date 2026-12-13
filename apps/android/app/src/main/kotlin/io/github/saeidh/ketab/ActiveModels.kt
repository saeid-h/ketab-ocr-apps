package io.github.saeidh.ketab

import android.content.Context
import android.util.Log
import io.github.saeidh.ketab.book.BookModels
import io.github.saeidh.ketab.core.KetabOcr
import io.github.saeidh.ketab.core.ModelCheck
import io.github.saeidh.ketab.core.ModelSet
import io.github.saeidh.ketab.core.ModelUpdates
import io.github.saeidh.ketab.core.SelfTestFailed
import io.github.saeidh.ketab.core.selfTestCer
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * The models the app reads with: the ones it came with, or a model update's (docs/models.md, ADR 0011). Checking and
 * installing run here, outside any screen, so the weekly check and Help share one set of dialogs ([prompt]).
 */
object ActiveModels {
  /** What the dialogs show. */
  sealed interface Prompt {
    data class Offer(val offer: ModelCheck.Offer) : Prompt
    data class Installing(val done: Long, val total: Long) : Prompt  // total < 0: testing
    data class Done(val set: ModelSet) : Prompt
    data class Failed(val message: String) : Prompt
  }

  /** The answer to a check from Help, as a string resource (0: none yet). */
  private val _status = MutableStateFlow(0)
  val status: StateFlow<Int> = _status.asStateFlow()

  private val _prompt = MutableStateFlow<Prompt?>(null)
  val prompt: StateFlow<Prompt?> = _prompt.asStateFlow()

  /** Changes when the active set changes: the next read loads the reader again. */
  private val _generation = MutableStateFlow(0)
  val generation: StateFlow<Int> = _generation.asStateFlow()

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var job: Job? = null
  private val cancelled = AtomicBoolean(false)

  @Volatile private var instance: ModelUpdates? = null

  fun updates(context: Context): ModelUpdates = instance ?: synchronized(this) {
    instance ?: create(context.applicationContext).also { instance = it }
  }

  private fun create(context: Context): ModelUpdates {
    CrashLog.start(context)
    val assets = context.assets
    val lock = JSONObject(assets.open("models.lock.json").use { it.readBytes() }.decodeToString())
    return ModelUpdates(
      File(context.filesDir, "models"), ModelSet.fromLock(lock), { name -> assets.open(name).use { it.readBytes() } },
      "android", BuildConfig.VERSION_NAME, ::selfTestCer,
    ).also { it.checkCrashes(CrashLog.lastRunCrashed) }
  }

  /** The reader with its line finder. An update that does not load is given up for the built-in models. */
  fun reader(context: Context): KetabOcr {
    val u = updates(context)
    return try {
      KetabOcr(u.bytes(u.active.readerFile), u.bytes(ModelSet.LINES))
    } catch (e: Exception) {
      if (!u.updated) throw e
      u.useBuiltIn("the updated reader did not load: ${e.message}")
      CrashLog.record("Back to the built-in models", e.stackTraceToString())
      _generation.value++
      KetabOcr(u.bytes(u.active.readerFile), u.bytes(ModelSet.LINES))
    }
  }

  /** A book model: the update's if it changed it, else the downloaded pack's. */
  fun bookFile(context: Context, name: String): File = updates(context).updated(name) ?: BookModels.get(context).file(name)

  /** Asked from Help ([fromHelp]: the answer is shown there) or by the weekly check (only an offer is shown). */
  fun check(context: Context, fromHelp: Boolean) {
    if (job?.isActive == true) return
    val app = context.applicationContext
    if (fromHelp) _status.value = R.string.models_checking
    job = scope.launch {
      val result = try {
        updates(app).check(BookModels.get(app).state.value == BookModels.State.Ready)
      } catch (e: Exception) {
        Log.w("KetabOCR", "model check failed", e)
        null
      }
      Settings.get(app).setModelsChecked(System.currentTimeMillis())
      if (result is ModelCheck.Offer) {
        _status.value = 0
        _prompt.value = Prompt.Offer(result)
      } else if (fromHelp) {
        _status.value = when (result) {
          ModelCheck.Current -> R.string.models_current
          ModelCheck.AppTooOld -> R.string.models_app
          ModelCheck.Untestable -> R.string.models_untestable
          else -> R.string.models_no_network
        }
      }
    }
  }

  /** At start, if the user turned the weekly check on and a week has passed. */
  fun weeklyCheck(context: Context) {
    val settings = Settings.get(context)
    if (settings.modelsWeekly.value && System.currentTimeMillis() - settings.modelsChecked > 7 * 24 * 3600_000L) check(context, false)
  }

  fun install(context: Context, offer: ModelCheck.Offer) {
    val app = context.applicationContext
    cancelled.set(false)
    _prompt.value = Prompt.Installing(0, offer.size)
    job = scope.launch {
      _prompt.value = try {
        val u = updates(app)
        u.install(offer, { done, total -> _prompt.value = Prompt.Installing(done, total) }, cancelled::get)
        _generation.value++
        Prompt.Done(u.active)
      } catch (e: Exception) {
        Log.w("KetabOCR", "model update failed", e)
        when {
          cancelled.get() -> null
          e is SelfTestFailed -> Prompt.Failed(app.getString(R.string.models_selftest_failed, "%.1f".format(100 * e.cer)))
          e is IOException && e !is io.github.saeidh.ketab.core.BadModelFile -> Prompt.Failed(app.getString(R.string.models_no_network))
          else -> Prompt.Failed(e.message ?: e.toString())
        }
      }
    }
  }

  fun cancel() {
    cancelled.set(true)
    _prompt.value = null
  }

  fun dismiss() {
    _prompt.value = null
  }

  fun useBuiltIn(context: Context) {
    updates(context).useBuiltIn()
    _generation.value++
  }
}
