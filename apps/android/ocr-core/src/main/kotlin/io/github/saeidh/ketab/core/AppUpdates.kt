package io.github.saeidh.ketab.core

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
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
 * carries. The list counts only with our signature (`apps.json.sig`), made with a key that is not on GitHub. Only
 * looked at when the user asks, or weekly if they turned that on; nothing about the user is sent.
 *
 * @param kinds this device's kinds of file, best first (Android: its ABIs)
 */
class AppUpdates(private val platform: String, private val kinds: List<String>, private val appVersion: String) {
  /** Fetches a URL. Replaced in tests. */
  var get: (String) -> ByteArray = ModelUpdates.Companion::defaultGet

  /** Downloads a URL into a file, reporting bytes done. Replaced in tests. */
  var download: (String, File, (Long) -> Unit) -> Unit = ModelUpdates.Companion::defaultDownload

  /** Whose signature the list must have. Replaced in tests. */
  var key: PublicKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(KEY)))

  /** The newer version, or null when this is the newest. Throws when the list can't be read or isn't signed by us. */
  fun check(): AppUpdate? {
    val data = get(ModelUpdates.LIST_URL + "apps.json")
    if (!signed(data, get(ModelUpdates.LIST_URL + "apps.json.sig"))) throw IOException("the app list is not signed by us")
    val list = JSONObject(data.decodeToString())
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

  private fun signed(data: ByteArray, signature: ByteArray) = try {
    Signature.getInstance("SHA256withECDSA").run {
      initVerify(key)
      update(data)
      verify(signature)
    }
  } catch (e: GeneralSecurityException) {
    false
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

    /** The public half of the update key (ECDSA P-256), the same in every app; see docs/releasing.md. */
    private const val KEY = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEY45S2sWhU4ALJRyHGqo/IpRclnkv" +
      "KzobcV/NFSG7IotidXfcUPn5X9Xv56ZQFrc6iWrZB8kNnIADJQyOBBfSVQ=="
    private val SAFE = Regex("[A-Za-z0-9_][A-Za-z0-9._-]*")
  }
}
