package io.github.saeidh.ketab.core

import java.io.File
import java.io.IOException
import org.json.JSONObject

/** A newer version of this app: its file in our latest release, and what is new (English and Farsi). */
data class AppUpdate(
  val version: String,
  val release: String,
  val file: String,
  val size: Long,
  val sha256: String,
  val news: Map<String, String>,
) {
  /** The file in that release (never one the list could point elsewhere). */
  val url get() = "${AppUpdates.RELEASES}download/$release/$file"
  val page get() = "${AppUpdates.RELEASES}tag/$release"
}

/**
 * The app's own updates (ADR 0013), the same in every app: `apps.json` of our latest release says which version it
 * carries. Only looked at when the user asks, or weekly if they turned that on; nothing about the user is sent.
 *
 * @param kinds this device's kinds of file, best first (Android: its ABIs)
 */
class AppUpdates(private val platform: String, private val kinds: List<String>, private val appVersion: String) {
  /** Fetches a URL. Replaced in tests. */
  var get: (String) -> ByteArray = ModelUpdates.Companion::defaultGet

  /** Downloads a URL into a file, reporting bytes done. Replaced in tests. */
  var download: (String, File, (Long) -> Unit) -> Unit = ModelUpdates.Companion::defaultDownload

  /** The newer version, or null when this is the newest. Throws when the list can't be read. */
  fun check(): AppUpdate? {
    val list = JSONObject(get(ModelUpdates.LIST_URL + "apps.json").decodeToString())
    if (list.getInt("schema") != 1) throw IOException("unknown app list")
    val app = list.getJSONObject("apps").getJSONObject(platform)
    val version = app.getString("version")
    if (ModelUpdates.compareVersions(version, appVersion) <= 0) return null
    val files = app.getJSONObject("files")
    val file = files.getJSONObject(kinds.firstOrNull(files::has) ?: return null)
    val release = list.getString("release")
    val name = file.getString("name")
    if (!SAFE.matches(release) || !SAFE.matches(name)) throw IOException("unexpected name in the app list")
    val news = list.getJSONObject("news").let { n -> n.keys().asSequence().associateWith(n::getString) }
    return AppUpdate(version, release, name, file.getLong("size"), file.getString("sha256"), news)
  }

  /** Downloads [update] into [dir] (emptied first) and checks its sha256. */
  fun fetch(update: AppUpdate, dir: File, progress: (Long) -> Unit): File {
    dir.deleteRecursively()
    dir.mkdirs()
    val target = File(dir, update.file)
    try {
      download(update.url, target, progress)
      if (ModelUpdates.sha256(target) != update.sha256) throw BadModelFile(update.file)
    } catch (e: Exception) {
      target.delete()
      throw e
    }
    return target
  }

  companion object {
    const val RELEASES = "https://github.com/saeid-h/ketab-ocr-apps/releases/"
    private val SAFE = Regex("[A-Za-z0-9_][A-Za-z0-9._-]*")
  }
}
