package io.github.saeidh.ketab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID
import io.github.saeidh.ketab.core.book.Line

/** A line as read, or as the user corrected it, in the page image's pixels. */
data class LineBox(
  val text: String,
  val confidence: Float,
  val left: Int,
  val top: Int,
  val right: Int,
  val bottom: Int,
  /** The user looked at it. */
  val checked: Boolean = false,
) {
  /** The user should look at this line. */
  val unsure get() = !checked && text.isNotEmpty() && confidence < Line.LOW_CONFIDENCE
}

/** What was read on one page: the text as the user may have edited it, and the lines as read. */
data class PageText(
  val text: String,
  val lines: List<LineBox>,
  val confidence: Float,
  val seconds: Double,
  val edited: Boolean = false,
) {
  val left get() = lines.count { it.unsure }

  /** The user looked at line [id]: [correction] is its text, right as it was or corrected. */
  fun correct(id: Int, correction: String): PageText {
    // the text may hold the user's own changes: replace this line only
    val rows = text.split('\n')
    val new = if (rows.size == lines.size) rows.mapIndexed { i, r -> if (i == id) correction else r }.joinToString("\n")
    else text.replaceFirst(lines[id].text, correction)
    return copy(text = new, lines = lines.mapIndexed { i, l -> if (i == id) l.copy(text = correction, checked = true) else l })
  }
}

enum class DocKind { IMAGE, PDF }

data class Document(
  val id: String,
  val kind: DocKind,
  val title: String,
  val created: Long,
  val updated: Long,
  val pages: Int,
  val lastPage: Int,
  /** The start of the text read last, for the Recent list. */
  val snippet: String,
  /** Not kept under Recent (history off): removed the next time the app starts. */
  val temporary: Boolean,
  /** Lines left to check on the page read last. */
  val toCheck: Int = 0,
  /** Copied, shared or saved: no longer among the unfinished. */
  val exported: Boolean = false,
) {
  val finished get() = snippet.isNotEmpty() && (exported || toCheck == 0)
}

/**
 * Opened images and PDFs with what was read on them, in the app's private storage (never shared, never uploaded):
 * documents/<id>/ holds meta.json, the source (image.jpg or doc.pdf), thumb.jpg and text/<page>.json.
 */
class DocumentStore(private val root: File) {
  init {
    root.mkdirs()
  }

  private fun dir(id: String) = File(root, id)
  fun source(doc: Document): File = File(dir(doc.id), if (doc.kind == DocKind.PDF) "doc.pdf" else "image.jpg")
  fun thumbnail(id: String): File = File(dir(id), "thumb.jpg")

  /** Recent documents, newest first (temporary ones left out). */
  fun list(): List<Document> =
    (root.listFiles() ?: emptyArray()).mapNotNull { load(it.name) }.filter { !it.temporary }.sortedByDescending { it.updated }

  fun load(id: String): Document? = try {
    val j = JSONObject(File(dir(id), "meta.json").readText())
    Document(
      id, DocKind.valueOf(j.getString("kind")), j.getString("title"), j.getLong("created"), j.getLong("updated"),
      j.getInt("pages"), j.optInt("lastPage"), j.optString("snippet"), j.optBoolean("temporary"),
      j.optInt("toCheck"), j.optBoolean("exported"),
    )
  } catch (e: Exception) {
    null
  }

  fun save(doc: Document) {
    val j = JSONObject()
      .put("kind", doc.kind.name).put("title", doc.title).put("created", doc.created).put("updated", doc.updated)
      .put("pages", doc.pages).put("lastPage", doc.lastPage).put("snippet", doc.snippet).put("temporary", doc.temporary)
      .put("toCheck", doc.toCheck).put("exported", doc.exported)
    dir(doc.id).mkdirs()
    File(dir(doc.id), "meta.json").writeText(j.toString())
  }

  /** A new image document from an image already scaled for reading (stored as is, so line boxes stay valid). */
  fun createImage(title: String, image: Bitmap, temporary: Boolean): Document {
    val doc = newDoc(DocKind.IMAGE, title, 1, temporary)
    dir(doc.id).mkdirs()
    source(doc).outputStream().use { image.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    writeThumbnail(doc.id, image)
    save(doc)
    return doc
  }

  /** A new PDF document: a copy of the file, so it can be opened again later. */
  fun createPdf(title: String, input: InputStream, temporary: Boolean): Document {
    val doc = newDoc(DocKind.PDF, title, 0, temporary)
    dir(doc.id).mkdirs()
    source(doc).outputStream().use { input.copyTo(it) }
    return doc
  }

  private fun newDoc(kind: DocKind, title: String, pages: Int, temporary: Boolean): Document {
    val now = System.currentTimeMillis()
    return Document(UUID.randomUUID().toString(), kind, title, now, now, pages, 0, "", temporary)
  }

  fun writeThumbnail(id: String, image: Bitmap) {
    val scale = 360f / maxOf(image.width, image.height)
    val thumb = if (scale < 1) Bitmap.createScaledBitmap(image, (image.width * scale).toInt(), (image.height * scale).toInt(), true) else image
    thumbnail(id).outputStream().use { thumb.compress(Bitmap.CompressFormat.JPEG, 85, it) }
  }

  fun loadThumbnail(id: String): Bitmap? = thumbnail(id).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }

  fun loadImage(doc: Document): Bitmap? = BitmapFactory.decodeFile(source(doc).path)

  fun text(id: String, page: Int): PageText? = try {
    val j = JSONObject(File(dir(id), "text/$page.json").readText())
    val lines = j.getJSONArray("lines")
    PageText(
      j.getString("text"),
      List(lines.length()) { i ->
        val l = lines.getJSONObject(i)
        LineBox(l.getString("text"), l.getDouble("confidence").toFloat(), l.getInt("left"), l.getInt("top"), l.getInt("right"), l.getInt("bottom"), l.optBoolean("checked"))
      },
      j.getDouble("confidence").toFloat(), j.getDouble("seconds"), j.optBoolean("edited"),
    )
  } catch (e: Exception) {
    null
  }

  fun saveText(id: String, page: Int, text: PageText) {
    val lines = JSONArray()
    for (l in text.lines) {
      lines.put(
        JSONObject().put("text", l.text).put("confidence", l.confidence.toDouble())
          .put("left", l.left).put("top", l.top).put("right", l.right).put("bottom", l.bottom).put("checked", l.checked),
      )
    }
    val j = JSONObject().put("text", text.text).put("lines", lines).put("confidence", text.confidence.toDouble())
      .put("seconds", text.seconds).put("edited", text.edited)
    File(dir(id), "text").mkdirs()
    File(dir(id), "text/$page.json").writeText(j.toString())
  }

  fun delete(id: String) {
    dir(id).deleteRecursively()
  }

  /** Removes the documents of earlier sessions that were not to be kept. */
  fun deleteTemporary() {
    (root.listFiles() ?: emptyArray()).forEach { f -> if (load(f.name)?.temporary != false) f.deleteRecursively() }
  }

  fun deleteAll() {
    root.deleteRecursively()
    root.mkdirs()
  }

  fun sizeBytes(): Long = root.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
}
