package io.github.saeidh.ketab.core

import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AppUpdatesTest {
  private val apk = "an apk".toByteArray()

  private fun list(version: String, name: String = "app-$version.apk", schema: Int = 1) = """
    {"schema": $schema, "release": "release-2027.01.01", "news": {"en": "New", "fa": "تازه"},
     "apps": {"android": {"version": "$version",
      "files": {"arm64-v8a": {"name": "$name", "size": ${apk.size}, "sha256": "${ModelUpdates.sha256(apk)}"}}}}}"""

  private fun updates(json: String, kinds: List<String> = listOf("arm64-v8a", "armeabi-v7a")) =
    AppUpdates("android", kinds, "0.3.0").apply { get = { json.toByteArray() } }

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
