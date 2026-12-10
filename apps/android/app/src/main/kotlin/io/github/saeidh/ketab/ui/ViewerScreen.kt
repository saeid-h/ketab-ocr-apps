package io.github.saeidh.ketab.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TextSnippet
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.saeidh.ketab.Busy
import io.github.saeidh.ketab.DocKind
import io.github.saeidh.ketab.OcrViewModel
import io.github.saeidh.ketab.PageText
import io.github.saeidh.ketab.R

/** One open image or PDF: the page, what to read, and what was read. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(model: OcrViewModel) {
  val state by model.state.collectAsStateWithLifecycle()
  val doc = state.doc ?: return
  val image = state.image ?: return
  val context = LocalContext.current
  var picked by remember(state.page, state.text?.lines) { mutableStateOf<Int?>(null) }
  var showText by rememberSaveable { mutableStateOf(false) }
  val busy = state.busy != null
  val text = state.text

  BackHandler { model.close() }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text(doc.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            if (doc.kind == DocKind.PDF) {
              Text(
                stringResource(R.string.page_of, state.page + 1, doc.pages),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        },
        navigationIcon = {
          IconButton(onClick = model::close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
        },
        actions = {
          if (text != null && text.text.isNotEmpty()) {
            IconButton(onClick = { copy(context, text.text) }) { Icon(Icons.Filled.ContentCopy, stringResource(R.string.copy)) }
            IconButton(onClick = { share(context, text.text) }) { Icon(Icons.Filled.Share, stringResource(R.string.share)) }
          }
        },
      )
    },
  ) { padding ->
    Column(Modifier.padding(padding).fillMaxSize()) {
      if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))
      Box(
        Modifier
          .weight(1f)
          .fillMaxWidth()
          .background(MaterialTheme.colorScheme.surfaceContainerHighest),
      ) {
        PageView(
          image = image,
          selection = state.selection,
          lines = text?.lines.orEmpty(),
          picked = picked,
          onSelect = model::select,
          onLine = { picked = it },
          modifier = Modifier.fillMaxSize(),
        )
        if (state.selection == null && text == null && !busy) {
          Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f),
            modifier = Modifier.align(Alignment.TopCenter).padding(12.dp),
          ) {
            Text(
              stringResource(R.string.select_hint),
              color = MaterialTheme.colorScheme.inverseOnSurface,
              style = MaterialTheme.typography.bodySmall,
              modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
          }
        }
        picked?.let { i -> text?.lines?.getOrNull(i) }?.let { line ->
          LineCard(line.text, line.confidence, onClose = { picked = null }, modifier = Modifier.align(Alignment.BottomCenter))
        }
      }
      if (doc.kind == DocKind.PDF) PageStrip(model, doc.pages, state.page, enabled = !busy)
      Surface(tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          if (text != null) TextPeek(text, onOpen = { showText = true })
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
              onClick = { model.read() },
              enabled = !busy,
              modifier = Modifier.weight(1f).height(52.dp),
            ) {
              Icon(Icons.Filled.TextSnippet, null)
              Spacer(Modifier.width(8.dp))
              Text(
                when (state.busy) {
                  Busy.LOADING_MODEL -> stringResource(R.string.loading_model)
                  Busy.READING -> stringResource(R.string.reading)
                  else -> stringResource(if (state.selection != null) R.string.read_selection else R.string.read_page)
                },
                maxLines = 1,
              )
            }
            if (state.selection != null) {
              OutlinedButton(onClick = { model.read(wholePage = true) }, enabled = !busy, modifier = Modifier.height(52.dp)) {
                Icon(Icons.Filled.CropFree, null)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.read_all), maxLines = 1)
              }
            }
          }
        }
      }
    }
  }

  if (showText && text != null) {
    TextSheet(text, doc.title, onEdit = model::editText, onDismiss = { showText = false })
  }
}

/** The tapped line, to check or copy it alone. */
@Composable
private fun LineCard(text: String, confidence: Float, onClose: () -> Unit, modifier: Modifier) {
  val context = LocalContext.current
  Card(
    modifier.fillMaxWidth().padding(12.dp),
    elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
  ) {
    Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
      Column(Modifier.weight(1f)) {
        Text(text, style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Rtl))
        Text(
          stringResource(R.string.confidence, (confidence * 100).toInt()),
          style = MaterialTheme.typography.labelSmall,
          color = if (confidence < OcrViewModel.LOW_CONFIDENCE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      IconButton(onClick = { copy(context, text) }) { Icon(Icons.Filled.ContentCopy, stringResource(R.string.copy)) }
      IconButton(onClick = onClose) { Icon(Icons.Filled.Close, stringResource(R.string.close)) }
    }
  }
}

/** The first lines of what was read; opens the full text. */
@Composable
private fun TextPeek(text: PageText, onOpen: () -> Unit) {
  Card(
    onClick = onOpen,
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
  ) {
    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
      Icon(Icons.AutoMirrored.Filled.Notes, null, tint = MaterialTheme.colorScheme.primary)
      Column(Modifier.weight(1f)) {
        if (text.text.isEmpty()) {
          Text(stringResource(R.string.nothing_found), style = MaterialTheme.typography.bodyMedium)
        } else {
          Text(
            text.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Rtl),
          )
          Text(
            stringResource(R.string.text_summary, text.lines.size, (text.confidence * 100).toInt(), text.seconds),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
      Text(stringResource(R.string.open_text), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
    }
  }
}

/** Pages of a PDF as small pictures; the current one outlined. */
@Composable
private fun PageStrip(model: OcrViewModel, pages: Int, current: Int, enabled: Boolean) {
  val list = rememberLazyListState(initialFirstVisibleItemIndex = maxOf(0, current - 2))
  LaunchedEffect(current) { list.animateScrollToItem(maxOf(0, current - 2)) }
  LazyRow(
    state = list,
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer),
  ) {
    itemsIndexed(List(pages) { it }) { _, page ->
      val thumb by produceState<Bitmap?>(null, page) { value = model.pageThumbnail(page) }
      val selected = page == current
      Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
          Modifier
            .size(width = 48.dp, height = 64.dp)
            .clip(RoundedCornerShape(6.dp))
            .border(
              if (selected) BorderStroke(2.5.dp, MaterialTheme.colorScheme.primary)
              else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
              RoundedCornerShape(6.dp),
            )
            .background(androidx.compose.ui.graphics.Color.White)
            .clickable(enabled = enabled) { model.showPage(page) },
        ) {
          thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
        }
        Text(
          "${page + 1}",
          style = MaterialTheme.typography.labelSmall,
          color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/** The page's text, editable, with copy, share and save. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextSheet(text: PageText, title: String, onEdit: (String) -> Unit, onDismiss: () -> Unit) {
  val context = LocalContext.current
  val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
    uri?.let { saveText(context, it, text.text) }
  }
  ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
    Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = {}, label = { Text(stringResource(R.string.confidence, (text.confidence * 100).toInt())) })
        AssistChip(onClick = {}, label = { Text(stringResource(R.string.lines_found, text.lines.size)) })
        AssistChip(onClick = {}, label = { Text(stringResource(R.string.time_taken, text.seconds)) })
      }
      if (text.lines.any { it.confidence < OcrViewModel.LOW_CONFIDENCE }) {
        Text(stringResource(R.string.low_confidence), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
      }
      OutlinedTextField(
        value = text.text,
        onValueChange = onEdit,
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Rtl, lineHeight = 30.sp),
        supportingText = { Text(stringResource(if (text.edited) R.string.text_edited else R.string.text_edit_hint)) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 420.dp),
      )
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { copy(context, text.text) }) {
          Icon(Icons.Filled.ContentCopy, null)
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.copy))
        }
        OutlinedButton(onClick = { share(context, text.text) }) {
          Icon(Icons.Filled.Share, null)
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.share))
        }
        TextButton(onClick = { save.launch("$title.txt") }) {
          Icon(Icons.Filled.Save, null)
          Spacer(Modifier.width(6.dp))
          Text(stringResource(R.string.save))
        }
      }
    }
  }
}

fun copy(context: Context, text: String) {
  val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
  clipboard.setPrimaryClip(ClipData.newPlainText("Ketab OCR", text))
  Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
}

fun share(context: Context, text: String) {
  val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
  context.startActivity(Intent.createChooser(send, null))
}

private fun saveText(context: Context, uri: Uri, text: String) {
  try {
    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
    Toast.makeText(context, context.getString(R.string.saved), Toast.LENGTH_SHORT).show()
  } catch (e: Exception) {
    Toast.makeText(context, context.getString(R.string.save_failed), Toast.LENGTH_SHORT).show()
  }
}
