package io.github.saeidh.ketab.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.saeidh.ketab.Busy
import io.github.saeidh.ketab.OcrResult
import io.github.saeidh.ketab.OcrViewModel
import io.github.saeidh.ketab.PdfPage
import io.github.saeidh.ketab.R
import java.io.File
import kotlin.math.roundToInt

enum class Screen { HOME, HELP, ABOUT, BOOK }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KetabApp(model: OcrViewModel) {
  val state by model.state.collectAsStateWithLifecycle()
  var screen by rememberSaveable { mutableStateOf(Screen.HOME) }

  BackHandler(enabled = screen != Screen.HOME || state.image != null) {
    if (screen != Screen.HOME) screen = Screen.HOME else model.clear()
  }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Text(
            when (screen) {
              Screen.HOME -> stringResource(R.string.app_name)
              Screen.HELP -> stringResource(R.string.help)
              Screen.ABOUT -> stringResource(R.string.about)
              Screen.BOOK -> stringResource(R.string.book_title)
            },
          )
        },
        navigationIcon = {
          if (screen != Screen.HOME) {
            IconButton(onClick = { screen = Screen.HOME }) {
              Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
            }
          }
        },
        actions = {
          IconButton(onClick = ::toggleLanguage) { Icon(Icons.Filled.Translate, stringResource(R.string.language)) }
          IconButton(onClick = { screen = Screen.HELP }) {
            Icon(Icons.AutoMirrored.Filled.HelpOutline, stringResource(R.string.help))
          }
          IconButton(onClick = { screen = Screen.ABOUT }) { Icon(Icons.Filled.Info, stringResource(R.string.about)) }
        },
      )
    },
  ) { padding ->
    val modifier = Modifier.padding(padding).fillMaxSize()
    when (screen) {
      Screen.HOME -> HomeScreen(model, modifier, onBook = { screen = Screen.BOOK })
      Screen.HELP -> HelpScreen(modifier)
      Screen.ABOUT -> AboutScreen(modifier)
      Screen.BOOK -> BookScreen(modifier)
    }
  }

  state.error?.let { error ->
    AlertDialog(
      onDismissRequest = model::dismissError,
      confirmButton = { TextButton(onClick = model::dismissError) { Text("OK") } },
      text = { Text(stringResource(error)) },
    )
  }
}

/** Switch between English and Persian (the app follows the phone's language until this is used). */
private fun toggleLanguage() {
  val current = AppCompatDelegate.getApplicationLocales().toLanguageTags()
  val persian = current.startsWith("fa") ||
    (current.isEmpty() && java.util.Locale.getDefault().language == "fa")
  AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(if (persian) "en" else "fa"))
}

@Composable
private fun HomeScreen(model: OcrViewModel, modifier: Modifier, onBook: () -> Unit) {
  val state by model.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  var photoUri by rememberSaveable { mutableStateOf<Uri?>(null) }

  val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
    uri?.let(model::open)
  }
  val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
    if (saved) photoUri?.let(model::open)
  }
  val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    uri?.let(model::openPdf)
  }
  val choose = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
  val choosePdf = { pickPdf.launch(arrayOf("application/pdf")) }
  val shoot = {
    val uri = newPhotoUri(context)
    photoUri = uri
    camera.launch(uri)
  }

  // a new result is below the image: scroll down to it
  val scroll = rememberScrollState()
  LaunchedEffect(state.result) {
    if (state.result != null) scroll.animateScrollTo(scroll.maxValue)
  }

  Column(
    modifier = modifier.verticalScroll(scroll).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    val image = state.image
    if (image == null) {
      Spacer(Modifier.height(24.dp))
      Text(
        stringResource(R.string.tagline),
        style = MaterialTheme.typography.titleMedium,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
      )
      Spacer(Modifier.height(8.dp))
      Button(onClick = choose, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        Icon(Icons.Filled.AddPhotoAlternate, null)
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.choose_image))
      }
      FilledTonalButton(onClick = shoot, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        Icon(Icons.Filled.PhotoCamera, null)
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.take_photo))
      }
      OutlinedButton(onClick = choosePdf, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        Icon(Icons.Filled.PictureAsPdf, null)
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.open_pdf))
      }
      OutlinedButton(onClick = onBook, modifier = Modifier.fillMaxWidth().height(56.dp)) {
        Icon(Icons.AutoMirrored.Filled.MenuBook, null)
        Spacer(Modifier.size(8.dp))
        Text(stringResource(R.string.book_title))
      }
      Text(
        stringResource(R.string.share_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
      )
    } else {
      Text(stringResource(R.string.select_hint), style = MaterialTheme.typography.bodyMedium)
      state.pdf?.let { PageBar(it, enabled = state.busy == null, onPage = model::showPage) }
      ImageSelector(image, state.selection, model::select)
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(onClick = { model.read() }, enabled = state.busy == null, modifier = Modifier.weight(1f)) {
          Text(stringResource(R.string.read))
        }
        OutlinedButton(onClick = { model.read(wholeImage = true) }, enabled = state.busy == null, modifier = Modifier.weight(1f)) {
          Text(stringResource(R.string.read_all))
        }
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        TextButton(onClick = choose) { Text(stringResource(R.string.new_image)) }
        TextButton(onClick = shoot) { Text(stringResource(R.string.take_photo)) }
        TextButton(onClick = choosePdf) { Text(stringResource(R.string.open_pdf)) }
      }
      state.busy?.let { busy ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
          CircularProgressIndicator(Modifier.size(24.dp))
          Text(stringResource(if (busy == Busy.LOADING_MODEL) R.string.loading_model else R.string.reading))
        }
      }
      state.result?.let { ResultCard(it) }
    }
  }
}

/** Previous / next page, "page 3 of 120", and a slider for long documents. */
@Composable
private fun PageBar(pdf: PdfPage, enabled: Boolean, onPage: (Int) -> Unit) {
  Column {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
      IconButton(onClick = { onPage(pdf.page - 1) }, enabled = enabled && pdf.page > 0) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.previous_page))
      }
      Text(
        stringResource(R.string.page_of, pdf.page + 1, pdf.pages),
        textAlign = TextAlign.Center,
        modifier = Modifier.weight(1f),
      )
      IconButton(onClick = { onPage(pdf.page + 1) }, enabled = enabled && pdf.page < pdf.pages - 1) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.next_page))
      }
    }
    if (pdf.pages > 2) {
      // the slider moves freely; the page is drawn when the finger lifts
      var position by remember(pdf.page) { mutableFloatStateOf(pdf.page.toFloat()) }
      Slider(
        value = position,
        onValueChange = { position = it },
        onValueChangeFinished = { onPage(position.roundToInt()) },
        valueRange = 0f..(pdf.pages - 1).toFloat(),
        enabled = enabled,
      )
    }
  }
}

private fun newPhotoUri(context: Context): Uri {
  val dir = File(context.cacheDir, "photos").apply { mkdirs() }
  val file = File(dir, "photo.jpg")
  return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

@Composable
private fun ResultCard(result: OcrResult) {
  val context = LocalContext.current
  Card(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (result.text.isEmpty()) {
        Text(stringResource(R.string.nothing_found))
        return@Column
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AssistChip(onClick = {}, label = { Text(stringResource(R.string.confidence, (result.confidence * 100).toInt())) })
        AssistChip(onClick = {}, label = { Text(stringResource(R.string.lines_found, result.lines)) })
        AssistChip(onClick = {}, label = { Text(stringResource(R.string.time_taken, result.seconds)) })
      }
      if (result.confidence < OcrViewModel.LOW_CONFIDENCE) {
        Text(
          stringResource(R.string.low_confidence),
          color = MaterialTheme.colorScheme.error,
          style = MaterialTheme.typography.bodySmall,
        )
      }
      SelectionContainer {
        Text(
          result.text,
          style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Rtl, lineHeight = 30.sp),
          modifier = Modifier.fillMaxWidth(),
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { copy(context, result.text) }) {
          Icon(Icons.Filled.ContentCopy, null)
          Spacer(Modifier.size(8.dp))
          Text(stringResource(R.string.copy))
        }
        OutlinedButton(onClick = { share(context, result.text) }) {
          Icon(Icons.Filled.Share, null)
          Spacer(Modifier.size(8.dp))
          Text(stringResource(R.string.share))
        }
      }
    }
  }
}

private fun copy(context: Context, text: String) {
  val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
  clipboard.setPrimaryClip(ClipData.newPlainText("Ketab OCR", text))
  Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
}

private fun share(context: Context, text: String) {
  val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
  context.startActivity(Intent.createChooser(send, null))
}

fun openUrl(context: Context, url: String) {
  context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}
