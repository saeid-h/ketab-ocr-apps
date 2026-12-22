package io.github.saeidh.ketab.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.Signature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppUpdatesTest {
  private val apk = "an apk".toByteArray()
  private val keys = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()

  private fun sign(data: ByteArray) = Signature.getInstance("SHA256withECDSA").run {
    initSign(keys.private)
    update(data)
    sign()
  }

  private fun list(version: String, name: String = "app-$version.apk", schema: Int = 1) = """
    {"schema": $schema, "release": "release-2027.01.01", "news": {"en": "New", "fa": "تازه"},
     "apps": {"android": {"version": "$version",
      "files": {"arm64-v8a": {"name": "$name", "size": ${apk.size}, "sha256": "${ModelUpdates.sha256(apk)}"}}}}}"""

  private fun updates(json: String, kinds: List<String> = listOf("arm64-v8a", "armeabi-v7a")) =
    AppUpdates("android", kinds, "0.3.0").apply {
      key = keys.public
      get = { url -> json.toByteArray().let { if (url.endsWith(".sig")) sign(it) else it } }
    }

  @Test
  fun aNewerVersionIsOffered() {
    val u = updates(list("0.10.0")).check()!!
    assertEquals("0.10.0", u.version)
    assertEquals("https://github.com/saeid-h/ketab-ocr-apps/releases/download/release-2027.01.01/app-0.10.0.apk", u.url)
    assertEquals("تازه", u.news["fa"])
  }

  @Test
  fun theSameAnOlderOrAnUnfitVersionIsNot() {
    assertNull(updates(list("0.3.0")).check())
    assertNull(updates(list("0.2.9")).check())
    assertNull(updates(list("0.4.0"), kinds = listOf("riscv64")).check())
  }

  @Test
  fun offlineOrAnUnreadableListIsAnError() {
    assertThrows(IOException::class.java) { updates("").apply { get = { throw IOException("offline") } }.check() }
    assertThrows(IOException::class.java) { updates(list("0.4.0", schema = 2)).check() }
    assertThrows(IOException::class.java) { updates(list("0.4.0", name = "../../evil")).check() }
  }

  @Test
  fun aListWithoutOurSignatureIsRefused() {
    val json = list("0.4.0").toByteArray()
    for (signature in listOf(sign("another list".toByteArray()), ByteArray(0), "not a signature".toByteArray())) {
      val u = updates("").apply { get = { url -> if (url.endsWith(".sig")) signature else json } }
      assertThrows(IOException::class.java) { u.check() }
    }
  }

  /** samples/app-update is signed with the real key, whose public half is in the app. */
  @Test
  fun theRealKeyIsInTheApp() {
    val dir = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "samples/app-update") }.first { it.exists() }
    val read = { url: String -> File(dir, url.substringAfterLast('/')).readBytes() }
    val u = AppUpdates("android", listOf("arm64-v8a"), "0.3.0")
    u.get = read
    assertNull(u.check())
    u.get = { url -> if (url.endsWith(".sig")) read(url) else read(url) + ' '.code.toByte() }
    assertThrows(IOException::class.java) { u.check() }
  }

  @Test
  fun aDownloadIsCheckedAndDeletedWhenItDiffers() {
    val dir = Files.createTempDirectory("app-update").toFile()
    val u = updates(list("0.4.0"))
    val offer = u.check()!!
    u.download = { _, target, _ -> target.writeBytes(apk) }
    assertEquals("an apk", u.fetch(offer, dir) {}.readText())
    u.download = { _, target, _ -> target.writeText("something else") }
    assertThrows(BadModelFile::class.java) { u.fetch(offer, dir) {} }
    assertFalse(File(dir, offer.file).exists())
    dir.deleteRecursively()
  }
}
