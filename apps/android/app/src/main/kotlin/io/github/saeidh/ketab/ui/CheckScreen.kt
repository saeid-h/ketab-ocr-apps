package io.github.saeidh.ketab.ui

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import io.github.saeidh.ketab.LineBox
import io.github.saeidh.ketab.OcrViewModel
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.book.BookJobs
import io.github.saeidh.ketab.core.book.BookJob
import io.github.saeidh.ketab.core.book.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** What the Check step works on: an open page, or a book. */
interface Checkable {
  /** The pages read so far (0-based) with the lines left to check on each, in order. */
  @Composable fun left(): Map<Int, Int>

  /** More lines may still come. */
  @Composable fun reading(): Boolean

  /** The page's lines in reading order; the numbers are what [correct] takes. */
  suspend fun lines(page: Int): List<Pair<Int, LineBox>>
  suspend fun image(page: Int): Bitmap?
  suspend fun correct(page: Int, id: Int, text: String)
}

class DocumentCheck(private val model: OcrViewModel) : Checkable {
  @Composable override fun left(): Map<Int, Int> {
    val state by model.state.collectAsState()
    return mapOf(state.page to (state.text?.left ?: 0))
  }

  @Composable override fun reading() = false
  override suspend fun lines(page: Int) = model.state.value.text?.lines.orEmpty().mapIndexed { i, l -> i to l }
  override suspend fun image(page: Int) = model.state.value.image
  override suspend fun correct(page: Int, id: Int, text: String) = model.correct(id, text)
}

class BookCheck(private val books: BookJobs, private val id: String) : Checkable {
  @Composable override fun left(): Map<Int, Int> {
    val all by books.left.collectAsState()
    return all[id].orEmpty().toSortedMap()
  }

  @Composable override fun reading(): Boolean {
    val jobs by books.jobs.collectAsState()
    return jobs.firstOrNull { it.id == id }?.state != BookJobs.State.DONE
  }

  override suspend fun lines(page: Int) = withContext(Dispatchers.IO) {
    val p = BookJob(books.dir(id)).load(page)
    p.order.filter { p.lines[it].role !in Role.OUT_OF_FLOW }.map { i ->
      val l = p.lines[i]
      i to LineBox(l.text, (l.confidence ?: 1.0).toFloat(), l.box[0], l.box[1], l.box[2], l.box[3], l.checked)
    }
  }

  override suspend fun image(page: Int): Bitmap? = withContext(Dispatchers.IO) {
    runCatching {
      val job = BookJob(books.dir(id)).also { it.readPageSizes(books.source(id)) }
      PdfRenderer(ParcelFileDescriptor.open(books.source(id), ParcelFileDescriptor.MODE_READ_ONLY)).use { job.image(it, page) }
    }.getOrNull()
  }

  override suspend fun correct(page: Int, id: Int, text: String) = books.correct(this.id, page, id, text)
}

/**
 * The Check step, the same for a page and a book: one unsure line after another, its print above, the text below,
 * right or corrected. Any other line can be picked on the page.
 */
@Composable
fun CheckScreen(item: Checkable, onDone: () -> Unit) {
  val left = item.left()
  val reading = item.reading()
  val scope = rememberCoroutineScope()
  val focus = LocalFocusManager.current
  var page by rememberSaveable(item) { mutableStateOf(left.entries.firstOrNull { it.value > 0 }?.key ?: left.keys.firstOrNull()) }
  var current by remember(item) { mutableStateOf<Int?>(null) }  // the line looked at
  var lines by remember(item) { mutableStateOf<List<Pair<Int, LineBox>>>(emptyList()) }
  var answered by rememberSaveable(item) { mutableIntStateOf(0) }
  var text by remember(item) { mutableStateOf(TextFieldValue()) }
  val image by produceState<Bitmap?>(null, item, page) {
    value = null
    value = page?.let { item.image(it) }
  }
  val line = lines.firstOrNull { it.first == current }?.second

  fun look(id: Int?) {
    current = id
    val t = lines.firstOrNull { it.first == id }?.second?.text.orEmpty()
    text = TextFieldValue(t, TextRange(t.length))
  }

  suspend fun open(p: Int, last: Boolean = false) {
    page = p
    lines = item.lines(p)
    val unsure = lines.filter { it.second.unsure }
    look((if (last) unsure.lastOrNull() else unsure.firstOrNull())?.first)
  }

  /** The next unsure line after this one, on this page or a later one, then from the start. */
  suspend fun next() {
    val at = lines.indexOfFirst { it.first == current }
    lines.drop(at + 1).firstOrNull { at >= 0 && it.second.unsure }?.let { look(it.first); return }
    val here = lines.count { it.second.unsure }
    val pages = left.keys.toList()
    val start = pages.indexOf(page)
    for (k in 1..pages.size) {
      val p = pages[(start + k) % pages.size]
      if ((if (p == page) here else left[p] ?: 0) > 0) return open(p)
    }
    look(null)
  }

  suspend fun previous() {
    val at = lines.indexOfFirst { it.first == current }.let { if (it < 0) lines.size else it }
    lines.take(at).lastOrNull { it.second.unsure }?.let { look(it.first); return }
    left.keys.takeWhile { it != page }.lastOrNull { (left[it] ?: 0) > 0 }?.let { open(it, last = true) }
  }

  LaunchedEffect(item) { page?.let { open(it) } }

  val view: @Composable (Modifier) -> Unit = { modifier ->
    BoxWithConstraints(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
      image?.takeIf { maxHeight > 100.dp }?.let { shown ->  // with the keyboard up there is no room for the page
        PageView(
          shown, selection = null, lines = lines.map { it.second }, picked = lines.indexOfFirst { it.first == current }.takeIf { it >= 0 },
          onSelect = null, onLine = { look(lines[it].first) }, modifier = Modifier.fillMaxSize().padding(8.dp),
        )
      }
    }
  }
  val pane: @Composable () -> Unit = {
    if (line == null) {
      val total = left.values.sum()
      Text(stringResource(if (answered > 0 || reading) R.string.check_done else R.string.check_none), style = MaterialTheme.typography.titleMedium)
      if (reading || answered == 0) Note(stringResource(if (reading) R.string.check_waiting else R.string.check_none_text))
      MainButton(stringResource(if (total > 0) R.string.check_next else R.string.to_export), Modifier.fillMaxWidth()) {
        if (total > 0) scope.launch { next() } else onDone()
      }
    } else {
      LinePane(
        image, line, text, { text = it },
        count = if (line.unsure) stringResource(R.string.check_count, answered + 1, answered + left.values.sum()) else "",
        previous = { scope.launch { previous() } }, next = { scope.launch { next() } }, skip = onDone,
      ) {
        val p = page ?: return@LinePane
        val id = current ?: return@LinePane
        val value = text.text.trim()
        if (value.isEmpty()) return@LinePane
        focus.clearFocus()
        scope.launch {
          item.correct(p, id, value)
          if (line.unsure) answered++
          lines = item.lines(p)
          next()
        }
      }
    }
  }
  val strip: @Composable () -> Unit = {
    if (left.size > 1 || reading) PageStrip(left, page) { p -> scope.launch { open(p) } }
  }
  BoxWithConstraints {
    if (maxWidth > 700.dp) {
      Row {
        Column(Modifier.weight(1f)) {
          strip()
          view(Modifier.weight(1f).fillMaxWidth())
        }
        Column(
          Modifier.width(380.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { pane() }
      }
    } else {
      Column {
        strip()
        view(Modifier.weight(1f).fillMaxWidth())
        Column(
          Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { pane() }
      }
    }
  }
}

/** One line: its print, its text, and the answer. */
@Composable
private fun LinePane(
  image: Bitmap?,
  line: LineBox,
  text: TextFieldValue,
  onText: (TextFieldValue) -> Unit,
  count: String,
  previous: () -> Unit,
  next: () -> Unit,
  skip: () -> Unit,
  accept: () -> Unit,
) {
  val field = remember { FocusRequester() }
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(R.string.check_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
    Note(count)
    IconButton(previous) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.check_previous)) }
    IconButton(next) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.check_next)) }
  }
  val print = remember(image, line) { image?.let { crop(it, line) } }
  if (print != null) {
    Surface(color = Color.White, shape = Corner, modifier = Modifier.fillMaxWidth()) {
      Image(
        print.asImageBitmap(), stringResource(R.string.check_title), contentScale = ContentScale.Fit,
        modifier = Modifier.then(if (line.unsure) Modifier.border(1.5.dp, CheckInk, Corner) else Modifier).padding(8.dp).heightIn(max = 64.dp).fillMaxWidth(),
      )
    }
  }
  OutlinedTextField(
    text, onText, Modifier.fillMaxWidth().focusRequester(field), shape = Corner, maxLines = 3,
    textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
  )
  Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
    MainButton(stringResource(if (text.text == line.text) R.string.check_right else R.string.check_save), Modifier.weight(1f), onClick = accept)
    if (text.text == line.text) SideButton(stringResource(R.string.check_fix)) { field.requestFocus() }
    TextButton(skip) { Text(stringResource(R.string.check_skip)) }
  }
}

/** The line as it is printed, with a little of the page around it. */
private fun crop(image: Bitmap, line: LineBox): Bitmap? {
  val pad = (line.bottom - line.top) / 4
  val x = max(0, line.left - pad)
  val y = max(0, line.top - pad)
  val w = min(image.width, line.right + pad) - x
  val h = min(image.height, line.bottom + pad) - y
  return if (w > 0 && h > 0) Bitmap.createBitmap(image, x, y, w, h) else null
}

/** The book's pages read so far; yellow: lines to check. */
@Composable
private fun PageStrip(left: Map<Int, Int>, current: Int?, open: (Int) -> Unit) {
  val pages = left.keys.toList()
  val list = rememberLazyListState()
  LaunchedEffect(current) { list.animateScrollToItem(max(0, pages.indexOf(current) - 3)) }
  LazyRow(
    state = list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer),
  ) {
    items(pages, key = { it }) { p ->
      PageTile(p + 1, if ((left[p] ?: 0) > 0) Tile.CHECK else Tile.READ, p == current) { open(p) }
    }
  }
}

enum class Tile { WAITING, READING, READ, CHECK }

/** A page of a book as a numbered tile. */
@Composable
fun PageTile(number: Int, tile: Tile, current: Boolean = false, onClick: (() -> Unit)? = null) {
  val colors = MaterialTheme.colorScheme
  val strong = current || tile == Tile.READING
  Surface(
    onClick = onClick ?: {}, enabled = onClick != null, shape = Corner,
    color = when (tile) {
      Tile.CHECK -> CheckFill
      Tile.WAITING -> colors.surfaceContainerLow
      else -> colors.primaryContainer
    },
    border = androidx.compose.foundation.BorderStroke(
      if (strong) 2.dp else 1.dp, if (strong) colors.primary else if (tile == Tile.CHECK) CheckInk else colors.outlineVariant,
    ),
  ) {
    Box(Modifier.size(width = 46.dp, height = 36.dp).clip(Corner), contentAlignment = Alignment.Center) {
      Text(
        number(number), textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
        color = when (tile) {
          Tile.CHECK -> Color(0xFF13182A)
          Tile.WAITING -> colors.onSurfaceVariant
          else -> colors.onPrimaryContainer
        },
      )
    }
  }
}
