// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/layout/analyze.py, layout/assets.py, lines/detect.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Kotlin. See NOTICE in the repository root.
package io.github.saeidh.ketab.core.book

import io.github.saeidh.ketab.core.KetabOcr
import io.github.saeidh.ketab.core.histogram
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** The models book mode runs on every page. */
class BookModels(
  val reader: KetabOcr,  // with the line finder
  val layout: LayoutDetector,
  val couplets: CoupletModel,
  val english: EnglishReader? = null,
  val tables: TableModel? = null,
) : AutoCloseable {
  override fun close() {
    reader.close()
    layout.close()
    couplets.close()
    english?.close()
    tables?.close()
  }
}

/** One analysed page and the boxes (page pixels, with margin) of its asset crops by file name. */
class AnalyzedPage(val page: Page, val crops: Map<String, IntArray>)

/**
 * Page image in, structured page out:
 * 1. lines: the line finder boxes every text line;
 * 2. regions: the layout detector finds pictures, tables, formulas, ornaments and text regions;
 * 3. text: Ketab OCR reads every line; lines it reads as English go to the English reader too;
 * 4. layout: rules + the detector's regions give roles, reading order and paragraph starts; the footnote separator
 *    rule and the watermark test adjust roles; the couplet model pairs the halves of verse lines;
 * 5. assets: picture/table crops, table cells, captions linked to their picture.
 */
object Analyze {
  private val ASSET_LABELS = setOf("picture", "table", "formula", "ornament")
  private const val ASSET_MIN_SCORE = 0.5
  private val FIGURE_LABELS = setOf("picture")
  private const val CODE_CHARS = "[\\x20-\\x7e“”’‘]"
  private val CODE_LINE = Regex("^$CODE_CHARS*[=()\\[\\]{}:;#\"']$CODE_CHARS*$")
  private val STATEMENT = Regex(
    "^$CODE_CHARS*($W\\s*[-+*/%]?=\\s*\\S|^\\s*(import|from|def|class|return|#include|public|private)\\b|;\\s*$)$CODE_CHARS*$",
  )
  private val NEVER_VERSE = setOf(Role.CODE, Role.TABLE, Role.FIGURE_TEXT, Role.PAGE_NUMBER)
  private val REGION_ROLE = mapOf(
    "text" to Role.BODY, "list_item" to Role.BODY, "formula" to Role.BODY, "code" to Role.CODE,
    "section_header" to Role.HEADING, "title" to Role.HEADING, "page_header" to Role.HEADER,
    "page_footer" to Role.PAGE_NUMBER, "footnote" to Role.FOOTNOTE, "caption" to Role.CAPTION,
    "table" to Role.TABLE, "picture" to Role.FIGURE_TEXT,
  )
  private const val WATERMARK_LO = 205  // faint grey print: no real line falls in this band
  private const val WATERMARK_HI = 235
  private const val TEXT_PICTURE_LINES = 8
  private const val TEXT_PICTURE_SHARE = 0.6
  private const val SNIPPET_LINES = 8
  private const val FEW_LINES = 2
  private const val TEXT_COVER = 0.5
  private const val TEXT_INK = 0.85
  private const val WHOLE_PAGE = 0.85
  private val WORD = Regex("[ء-يٱ-ۓۺ-ۼ]{2,}")
  private val LETTERS = Regex("[\\p{L}\\p{Nl}\\p{No}]{2,}")
  private const val DIGITS = "[0-9۰-۹٠-٩]+"
  private val PAGE_OF = Regex(
    "^[\\s\\-–—]*(?:(?:صفحه|page)\\s*$DIGITS(?:\\s*(?:از|of|/)\\s*$DIGITS)?|$DIGITS\\s*(?:از|of)\\s*$DIGITS)[\\s\\-–—]*$",
    RegexOption.IGNORE_CASE,
  )
  private val BARE_NUMBER = Regex("^[\\s\\-–—]*$DIGITS[\\s\\-–—]*$")

  /** What the models see on a page, before any layout decision. */
  class Detections(
    val boxes: List<Box>,
    val texts: List<String>,  // logical order
    val visuals: List<String>,  // visual order, as the reader saw the line
    val confidences: List<Float>,  // how sure the reader was of each line
    val english: Set<Int>,  // lines read by the English reader
    val regions: List<Region>,
  )

  /** [gray]: the page as an 8-bit Mat. */
  fun analyzePage(models: BookModels, name: String, gray: Mat, source: Source? = null): AnalyzedPage {
    val g = toGray(gray)
    return buildPage(name, gray, g, detect(models, gray, g), models.couplets, source, models.tables)
  }

  fun toGray(mat: Mat): Gray = Gray(mat.cols(), mat.rows(), ByteArray(mat.cols() * mat.rows()).also { mat.get(0, 0, it) })

  fun detect(models: BookModels, gray: Mat, g: Gray): Detections {
    var boxes = Boxes.partOverlaps(models.reader.detectLines(gray).map { box(it.x0, it.y0, it.x1, it.y1) }, gray)
    val regions = models.layout.detect(g)
    var read = read(models, gray, boxes)
    val joined = Boxes.verseRows(boxes, read.texts)
    if (joined !== boxes) {  // a page of couplets with half-lines in pieces: read the joined lines
      boxes = joined
      read = read(models, gray, boxes)
    }
    return Detections(boxes, read.texts, read.visuals, read.confidences, read.english, regions)
  }

  private class Read(val texts: List<String>, val visuals: List<String>, val confidences: List<Float>, val english: Set<Int>)

  private fun read(models: BookModels, gray: Mat, boxes: List<Box>): Read {
    val crops = boxes.map { lineCrop(gray, it) }
    val reads = if (crops.isEmpty()) emptyList() else models.reader.recognize(crops, crop = true, split = false)
    val texts = reads.map { it.text }.toMutableList()
    val visuals = reads.map { it.visual }.toMutableList()
    val confidences = reads.map { it.confidence }.toMutableList()
    val english = mutableSetOf<Int>()
    models.english?.let { reader ->
      for ((i, r) in reads.withIndex()) {
        if (EnglishReader.looksEnglish(r.visual)) {
          val (text, confidence) = reader.read(crops[i])
          if (text.isNotEmpty() && confidence > r.confidence) {
            texts[i] = text
            visuals[i] = text
            confidences[i] = confidence.toFloat()
            english.add(i)
          }
        }
      }
    }
    crops.forEach { it.release() }
    return Read(texts, visuals, confidences, english)
  }

  /** The line with a margin: 0.3 line heights left and right, 0.1 above and below; past the image's edge the margin
   *  is paper, as the reader saw in training. */
  fun lineCrop(gray: Mat, b: Box): Mat {
    val height = gray.rows()
    val width = gray.cols()
    val h = max(4.0, b[3] - b[1])
    val want = intArrayOf(pyRoundInt(b[0] - 0.3 * h), pyRoundInt(b[1] - 0.1 * h), pyRoundInt(b[2] + 0.3 * h), pyRoundInt(b[3] + 0.1 * h))
    val x0 = max(0, want[0])
    val y0 = max(0, want[1])
    val x1 = min(width, want[2])
    val y1 = min(height, want[3])
    val crop = gray.submat(y0, max(y0, y1), x0, max(x0, x1)).clone()
    val pad = intArrayOf(y0 - want[1], want[3] - y1, x0 - want[0], want[2] - x1)  // top, bottom, left, right
    if (crop.total() > 0 && pad.any { it > 0 }) {
      val pixels = ByteArray(crop.total().toInt()).also { crop.get(0, 0, it) }
      val paper = io.github.saeidh.ketab.core.percentile(histogram(pixels), pixels.size, 90.0).toInt()
      val out = Mat()
      Core.copyMakeBorder(crop, out, max(0, pad[0]), max(0, pad[1]), max(0, pad[2]), max(0, pad[3]), Core.BORDER_CONSTANT, Scalar(paper.toDouble()))
      crop.release()
      return out
    }
    return crop
  }

  fun buildPage(
    name: String, mat: Mat, gray: Gray, det: Detections, couplets: CoupletModel, source: Source?, tables: TableModel?,
  ): AnalyzedPage {
    val width = gray.width
    val height = gray.height
    val texty = textPictures(det.regions, det.boxes, det.texts, width.toDouble() * height)
    val tabular = tablesSeenAsPictures(det.regions, det.boxes, det.texts) + coveredByText(det.regions, det.boxes, det.texts, mat, gray)
    var regions = det.regions.filter { r ->
      !(r in texty && area(r.box) >= WHOLE_PAGE * width * height) && r !in tabular
    }
    val layout: Structure
    val roles: List<Role>
    if (fewLines(det.boxes, height)) {
      regions = emptyList()
      layout = plain(det.boxes)
      roles = layout.roles
    } else {
      layout = structure(det.boxes, det.texts, regions, gray, couplets)
      roles = layout.roles.mapIndexed { i, r -> if (PAGE_OF.matches(det.texts[i])) Role.PAGE_NUMBER else r }
    }
    val lines = det.boxes.indices.map { i ->
      Line(
        box = IntArray(4) { pyRoundInt(det.boxes[i][it]) },
        text = det.texts[i],
        visual = det.visuals[i],
        role = roles[i],
        start = i in layout.starts,
        reader = if (i in det.english) "english" else "ketab",
        confidence = det.confidences[i].toDouble(),
      )
    }
    val (assets, crops) = assets(name, mat, width, height, regions, det.boxes, det.texts, texty, tables)
    linkCaptions(assets, lines, height)
    val page = Page(
      name = name, width = width, height = height, lines = lines, order = layout.order, pairs = layout.pairs,
      entries = layout.entries, assets = assets, source = source,
    )
    return AnalyzedPage(page, crops)
  }

  class Structure(
    val roles: List<Role>,
    val order: List<Int>,
    val starts: Set<Int>,
    val pairs: List<Pair<Int, Int>>,
    val entries: List<Pair<Int, Int>>,
  )

  /** Roles, reading order, paragraph starts and couplets from the lines, their text and the detector's regions. */
  fun structure(boxes: List<Box>, texts: List<String>, regions: List<Region>, gray: Gray, couplets: CoupletModel): Structure {
    val width = gray.width.toDouble()
    val height = gray.height.toDouble()
    val hints = boxes.indices.associateWith { hint(boxes[it], regions) }
    val figures = regions.filter { it.label in FIGURE_LABELS && it.score >= ASSET_MIN_SCORE }.map { it.box }
    val base = Rules.layout(boxes, texts, width, height, hints, figures)
    val roles = MutableList(boxes.size) { base.roles[it] ?: Role.BODY }
    if (boxes.isNotEmpty()) {
      val assets = regions.filter { (it.label == "table" || it.label == "picture") && it.score >= ASSET_MIN_SCORE }.map { it.box }
      val rules = Footnotes.separatorRules(gray)
      val spread = Rules.splitSpread(boxes, width, height)
      for (ids in spread?.toList() ?: listOf(boxes.indices.toList())) {  // each page on its own
        val found = Footnotes.applySeparatorRule(
          ids.withIndex().associate { (k, i) -> k to roles[i] }, ids.map { boxes[it] }, gray, rules, assets,
        )
        for ((k, i) in ids.withIndex()) roles[i] = found.getValue(k)
      }
      dropWatermarks(roles, boxes, gray)
      extendCode(roles, boxes, texts)
    }
    val pairs = couplets(couplets.pairs(boxes, texts, width, height, regions, base), roles, base, texts)
    for ((a, b) in pairs) {
      roles[a] = Role.POETRY
      roles[b] = Role.POETRY
    }
    val order = pairsInOrder(base.order, pairs.filter { (a, b) -> rtl(texts[a]) && rtl(texts[b]) })
    return Structure(roles, order, base.starts, pairs, base.entries)
  }

  /** An image of at most FEW_LINES lines stacked one above the other (a screenshot crop, a button, a lone number), no
   *  taller than SNIPPET_LINES line heights. Book rules (page numbers, list marks, blocks, pictures) misread such
   *  crops. Two lines side by side (a couplet) are not. */
  private fun fewLines(boxes: List<Box>, height: Int): Boolean {
    if (boxes.isEmpty() || boxes.size > FEW_LINES || height > SNIPPET_LINES * lineHeight(boxes)) return false
    if (boxes.size == 2) {
      val (a, b) = boxes.sortedBy { it[1] }
      if (b[1] < a[3] - 0.3 * (a[3] - a[1])) return false
    }
    return true
  }

  /** Lines top to bottom, all body text, one paragraph. */
  private fun plain(boxes: List<Box>): Structure {
    val order = boxes.indices.sortedBy { boxes[it][1] }
    return Structure(List(boxes.size) { Role.BODY }, order, setOf(order[0]), emptyList(), emptyList())
  }

  /** More Persian or Arabic letters than Latin ones: a line read right to left. */
  private fun rtl(text: String?): Boolean {
    val t = text ?: ""
    return t.count { it in '\u0600'..'\u06FF' } > t.count { it in 'A'..'Z' || it in 'a'..'z' }
  }

  /** The reading order with each couplet as right half then left half, where the first of the two stood. The rules
   *  may have missed a couplet the model found, ordering its halves as two separate lines. Only right-to-left pairs
   *  are passed in: Latin side-by-side lines (answer options) keep the rules' order. */
  private fun pairsInOrder(order: List<Int>, pairs: List<Pair<Int, Int>>): List<Int> {
    var out = order.toMutableList()
    for ((right, left) in pairs) {
      if (right !in out || left !in out) continue
      val at = min(out.indexOf(right), out.indexOf(left))
      out = out.filter { it != right && it != left }.toMutableList()
      out.addAll(at, listOf(right, left))
    }
    return out
  }

  /** Code the detector missed: stacked statements are a code block, and program-like lines next to code are code. */
  private fun extendCode(roles: MutableList<Role>, boxes: List<Box>, texts: List<String>) {
    val h = lineHeight(boxes)
    fun stacked(i: Int, j: Int): Boolean {
      val b = boxes[i]
      val c = boxes[j]
      return min(b[2], c[2]) - max(b[0], c[0]) > 0 && max(b[1] - c[3], c[1] - b[3]) < 0.8 * h
    }
    val statements = roles.indices.filter {
      roles[it] in setOf(Role.BODY, Role.FOOTNOTE, Role.CAPTION) && STATEMENT.matches(texts[it])
    }
    for (i in statements) if (statements.any { j -> j != i && stacked(i, j) }) roles[i] = Role.CODE
    var grew = true
    while (grew) {
      grew = false
      val code = roles.indices.filter { roles[it] == Role.CODE }
      for (i in roles.indices) {
        if (roles[i] in setOf(Role.CODE, Role.HEADING, Role.PAGE_NUMBER, Role.HEADER) || !CODE_LINE.matches(texts[i])) continue
        if (code.any { stacked(i, it) }) {
          roles[i] = Role.CODE
          grew = true
        }
      }
    }
  }

  /** The model's couplets, minus lines that can't be verse, and none when the paired rows don't rhyme. */
  private fun couplets(found: List<Pair<Int, Int>>, roles: List<Role>, base: Rules.Layout, texts: List<String>): List<Pair<Int, Int>> {
    val inEntry = base.entries.flatMap { listOf(it.first, it.second) }.toSet()
    val pairs = found.filter { (a, b) -> listOf(a, b).none { roles[it] in NEVER_VERSE || it in inEntry } }
    return if (Rules.isVerse(pairs, texts) == false) emptyList() else pairs
  }

  private fun hint(box: Box, regions: List<Region>): Role {
    val hits = regions.filter { containsCenter(it.box, box) }
    if (hits.isEmpty()) return Role.BODY
    return REGION_ROLE[hits.minBy { area(it.box) }.label] ?: Role.OTHER
  }

  /** Faint repeated watermark text (light grey) on a page that also has dark text is not part of the book. */
  private fun dropWatermarks(roles: MutableList<Role>, boxes: List<Box>, gray: Gray) {
    val ink = boxes.map { b ->
      val x0 = max(0, b[0].toInt())
      val y0 = max(0, b[1].toInt())
      val x1 = min(gray.width, b[2].toInt())
      val y1 = min(gray.height, b[3].toInt())
      if (b[3] > b[1] && b[2] > b[0] && x1 > x0 && y1 > y0) {
        val hist = IntArray(256)
        for (y in y0 until y1) for (x in x0 until x1) hist[gray[x, y]]++
        io.github.saeidh.ketab.core.percentile(hist, (x1 - x0) * (y1 - y0), 3.0)
      } else 255.0
    }
    if (ink.min() >= 150) return
    for (i in roles.indices) if (WATERMARK_LO < ink[i] && ink[i] < WATERMARK_HI) roles[i] = Role.OTHER
  }

  private fun wordyLines(r: Region, boxes: List<Box>, texts: List<String>): Pair<Int, Int> {
    val inside = boxes.indices.filter { containsCenter(r.box, boxes[it]) }
    return inside.count { WORD.findAll(texts[it]).count() >= 2 } to inside.size
  }

  /** The picture regions that are made of text lines (an org chart, scanned text). A picture covering the whole
   *  image (WHOLE_PAGE of pageArea: a screenshot crop the detector took for a picture) needs only one line with a
   *  Persian/Arabic word, as long as such lines are most of its lines. */
  private fun textPictures(regions: List<Region>, boxes: List<Box>, texts: List<String>, pageArea: Double = 0.0): Set<Region> =
    regions.filter { r ->
      if (r.label != "picture" || r.score < ASSET_MIN_SCORE) return@filter false
      val (wordy, inside) = wordyLines(r, boxes, texts)
      if (wordy >= TEXT_PICTURE_LINES && wordy >= TEXT_PICTURE_SHARE * inside) return@filter true
      if (pageArea == 0.0 || area(r.box) < WHOLE_PAGE * pageArea) return@filter false
      val worded = boxes.indices.count { containsCenter(r.box, boxes[it]) && WORD.containsMatchIn(texts[it]) }
      worded > 0 && worded >= TEXT_PICTURE_SHARE * inside
    }.toSet()

  /** Picture regions also found as a table that hold enough lines of words: the table is kept. */
  private fun tablesSeenAsPictures(regions: List<Region>, boxes: List<Box>, texts: List<String>): Set<Region> {
    val tables = regions.filter { it.label == "table" && it.score >= ASSET_MIN_SCORE }
    return regions.filter { r ->
      r.label == "picture" && tables.any { iou(r.box, it.box) > 0.6 } && wordyLines(r, boxes, texts).first >= TEXT_PICTURE_LINES
    }.toSet()
  }

  /** In an image of a few lines (a cut-out paragraph): the picture and ornament regions that are really text, and
   *  pictures too unsure to be kept as an image (their lines must not vanish either). */
  private fun coveredByText(regions: List<Region>, boxes: List<Box>, texts: List<String>, mat: Mat, gray: Gray): Set<Region> {
    val height = gray.height
    val width = gray.width
    val pictures = regions.filter { it.label == "picture" || it.label == "ornament" }
    if (boxes.isEmpty() || pictures.isEmpty() || height > SNIPPET_LINES * lineHeight(boxes)) return emptySet()
    val threshold = Imgproc.threshold(mat, Mat(), 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
    val ink = BooleanArray(width * height) { gray.data[it].toInt() and 0xff <= threshold }
    val inLines = BooleanArray(width * height)
    for (b in boxes) {
      for (y in max(0.0, b[1]).toInt() until min(height, ceil(b[3]).toInt())) {
        for (x in max(0.0, b[0]).toInt() until min(width, ceil(b[2]).toInt())) inLines[y * width + x] = true
      }
    }
    fun bounds(r: Region) = intArrayOf(
      max(0.0, r.box[0]).toInt(), max(0.0, r.box[1]).toInt(), min(width, ceil(r.box[2]).toInt()), min(height, ceil(r.box[3]).toInt()),
    )
    fun share(r: Region): Double {
      val (x0, y0, x1, y1) = bounds(r)
      var total = 0
      var inside = 0
      for (y in y0 until y1) for (x in x0 until x1) {
        if (ink[y * width + x]) {
          total++
          if (inLines[y * width + x]) inside++
        }
      }
      return if (total > 0) inside.toDouble() / total else 0.0
    }
    fun cover(r: Region): Double {
      val (x0, y0, x1, y1) = bounds(r)
      if (y1 <= y0 || x1 <= x0) return 0.0
      var n = 0
      for (y in y0 until y1) for (x in x0 until x1) if (inLines[y * width + x]) n++
      return n.toDouble() / ((y1 - y0) * (x1 - x0))
    }
    fun wordy(r: Region): Boolean {
      val inside = boxes.indices.filter { containsCenter(r.box, boxes[it]) }
      val n = inside.count { LETTERS.containsMatchIn(texts[it]) }
      return inside.isNotEmpty() && n >= TEXT_PICTURE_SHARE * inside.size
    }
    val weak = pictures.filter { it.score < ASSET_MIN_SCORE }.toSet()
    val text = pictures.filter { (share(it) >= TEXT_INK || cover(it) >= TEXT_COVER) && wordy(it) }
    if (text.isEmpty()) return weak
    return weak + pictures.filter { r -> r in text || (share(r) >= TEXT_INK && text.any { inside(r, it) }) }
  }

  private fun inside(a: Region, b: Region) =
    a.box[0] >= b.box[0] - 2 && a.box[1] >= b.box[1] - 2 && a.box[2] <= b.box[2] + 2 && a.box[3] <= b.box[3] + 2

  /** Pictures, tables, formulas and ornaments (a region found twice is kept once, under its surer label). */
  private fun assets(
    name: String, mat: Mat, width: Int, height: Int, regions: List<Region>, boxes: List<Box>, texts: List<String>,
    texty: Set<Region>, tableModel: TableModel?,
  ): Pair<List<Asset>, Map<String, IntArray>> {
    val kept = mutableListOf<Region>()
    for (r in regions.filter { it.label in ASSET_LABELS && it.score >= ASSET_MIN_SCORE }.sortedBy { -it.score }) {
      if (kept.none { iou(it.box, r.box) > 0.6 }) kept.add(r)
    }
    val assets = mutableListOf<Asset>()
    val crops = mutableMapOf<String, IntArray>()
    for (r in kept.sortedBy { it.box[1] }) {
      val b = IntArray(4) { r.box[it].toInt() }
      val file = "${name}_%02d_${r.label}.png".format(assets.size)
      crops[file] = assetCropBox(b, width, height)
      val asset = Asset(r.label, b, file, Math.round(r.score * 1000) / 1000.0, text = r in texty)
      if (r.label == "table") {
        val inside = boxes.indices.filter { containsCenter(b.d(), boxes[it]) }
        val found = tableModel?.let { TableModel.gridTable(it.cells(mat, b), inside.map { i -> boxes[i] }, inside.map { i -> texts[i] }) }
        if (found != null) {
          asset.cells = found.rows
          asset.spans = found.spans
        } else asset.cells = TableModel.cellsFromText(inside.map { boxes[it] }, inside.map { texts[it] })
      }
      assets.add(asset)
    }
    return assets to crops
  }

  /** An asset's box with a 4-pixel margin, inside the page. */
  fun assetCropBox(b: IntArray, width: Int, height: Int) =
    intArrayOf(max(0, b[0] - 4), max(0, b[1] - 4), min(width, b[2] + 4), min(height, b[3] + 4))

  /** Each caption line goes to an asset just above or below it that overlaps it horizontally; with two or more
   *  assets of a kind, the side that gives more captions an asset wins. */
  private fun linkCaptions(assets: List<Asset>, lines: List<Line>, height: Int) {
    var captions = lines.indices.filter { lines[it].role == Role.CAPTION && !BARE_NUMBER.matches(lines[it].text) }
    for (label in assets.map { it.label }.toSortedSet() - "ornament") {
      val targets = assets.indices.filter { assets[it].label == label }
      var links = captionLinks(captions, targets, assets, lines, height, "near")
      if (targets.size >= 2) {
        val below = captionLinks(captions, targets, assets, lines, height, "below")
        val above = captionLinks(captions, targets, assets, lines, height, "above")
        if (below.size != above.size) links = if (above.size > below.size) above else below
      }
      for ((i, k) in links) assets[k].captionLines.add(i)
      captions = captions.filter { it !in links }
    }
    for (a in assets) a.captionLines.sortBy { lines[it].box[1] }
  }

  private fun captionLinks(
    captions: List<Int>, targets: List<Int>, assets: List<Asset>, lines: List<Line>, height: Int, side: String,
  ): Map<Int, Int> {
    val out = linkedMapOf<Int, Int>()
    val slack = 0.01 * height  // a caption box may touch the asset's edge
    for (i in captions) {
      val b = lines[i].box
      var best: Pair<Int, Int>? = null
      for (k in targets) {
        val a = assets[k].box
        val under = b[1] - a[3]
        val over = a[1] - b[3]
        val gap = when (side) {
          "below" -> under
          "above" -> over
          else -> min(kotlin.math.abs(under), kotlin.math.abs(over))
        }
        val overlap = min(b[2], a[2]) - max(b[0], a[0])
        if (overlap > 0 && -slack < gap && gap < 0.12 * height && (best == null || gap < best.first)) best = gap to k
      }
      best?.let { out[i] = it.second }
    }
    return out
  }
}
