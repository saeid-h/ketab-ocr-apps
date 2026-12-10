package io.github.saeidh.ketab.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.saeidh.ketab.Busy
import io.github.saeidh.ketab.DocKind
import io.github.saeidh.ketab.Document
import io.github.saeidh.ketab.OcrViewModel
import io.github.saeidh.ketab.R
import io.github.saeidh.ketab.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class Tab { READ, BOOKS, SETTINGS }

enum class Info { HELP, ABOUT }

@Composable
fun KetabApp(model: OcrViewModel) {
  val context = LocalContext.current
  val settings = remember { Settings.get(context) }
  val onboarded by settings.onboarded.collectAsStateWithLifecycle()
  val state by model.state.collectAsStateWithLifecycle()

  when {
    !onboarded -> Onboarding(onDone = settings::setOnboarded)
    state.doc != null -> ViewerScreen(model)
    else -> Home(model)
  }

  state.error?.let { error ->
    AlertDialog(
      onDismissRequest = model::dismissError,
      confirmButton = { TextButton(onClick = model::dismissError) { Text(stringResource(R.string.ok)) } },
      text = { Text(stringResource(error)) },
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Home(model: OcrViewModel) {
  var tab by rememberSaveable { mutableStateOf(Tab.READ) }
  var info by rememberSaveable { mutableStateOf<Info?>(null) }

  BackHandler(enabled = info != null || tab != Tab.READ) {
    if (info != null) info = null else tab = Tab.READ
  }

  info?.let { current ->
    Scaffold(
      topBar = {
        TopAppBar(
          title = { Text(stringResource(if (current == Info.HELP) R.string.help else R.string.about)) },
          navigationIcon = {
            IconButton(onClick = { info = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
          },
        )
      },
    ) { padding ->
      val modifier = Modifier.padding(padding).fillMaxSize()
      if (current == Info.HELP) HelpScreen(modifier) else AboutScreen(modifier)
    }
    return
  }

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Text(
            stringResource(
              when (tab) {
                Tab.READ -> R.string.app_name
                Tab.BOOKS -> R.string.book_title
                Tab.SETTINGS -> R.string.settings
              },
            ),
          )
        },
        actions = {
          IconButton(onClick = { info = Info.HELP }) {
            Icon(Icons.AutoMirrored.Filled.HelpOutline, stringResource(R.string.help))
          }
        },
      )
    },
    bottomBar = {
      NavigationBar {
        TabItem(tab == Tab.READ, Icons.Filled.DocumentScanner, Icons.Outlined.DocumentScanner, R.string.tab_read) { tab = Tab.READ }
        TabItem(tab == Tab.BOOKS, Icons.AutoMirrored.Filled.MenuBook, Icons.Outlined.MenuBook, R.string.tab_books) { tab = Tab.BOOKS }
        TabItem(tab == Tab.SETTINGS, Icons.Filled.Settings, Icons.Outlined.Settings, R.string.settings) { tab = Tab.SETTINGS }
      }
    },
  ) { padding ->
    val modifier = Modifier.padding(padding).fillMaxSize()
    when (tab) {
      Tab.READ -> ReadTab(model, modifier)
      Tab.BOOKS -> BookScreen(modifier)
      Tab.SETTINGS -> SettingsScreen(model, modifier, onInfo = { info = it })
    }
  }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.TabItem(
  selected: Boolean,
  icon: ImageVector,
  outlined: ImageVector,
  label: Int,
  onClick: () -> Unit,
) {
  NavigationBarItem(
    selected = selected,
    onClick = onClick,
    icon = { Icon(if (selected) icon else outlined, null) },
    label = { Text(stringResource(label)) },
  )
}

/** New: camera, image or PDF; then the documents opened before. */
@Composable
private fun ReadTab(model: OcrViewModel, modifier: Modifier) {
  val context = LocalContext.current
  val state by model.state.collectAsStateWithLifecycle()
  val recent by model.recent.collectAsStateWithLifecycle()
  var photoUri by rememberSaveable { mutableStateOf<Uri?>(null) }

  val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { model.open(it) } }
  val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
    if (saved) photoUri?.let(model::openPhoto)
  }
  val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { model.open(it) } }

  Column(modifier) {
    if (state.busy == Busy.OPENING) LinearProgressIndicator(Modifier.fillMaxWidth())
    LazyColumn(
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
      modifier = Modifier.fillMaxSize(),
    ) {
      item {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          ActionTile(Icons.Filled.PhotoCamera, R.string.take_photo, primary = true, Modifier.weight(1f)) {
            val uri = newPhotoUri(context)
            photoUri = uri
            camera.launch(uri)
          }
          ActionTile(Icons.Filled.Image, R.string.choose_image, primary = false, Modifier.weight(1f)) {
            pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
          }
          ActionTile(Icons.Filled.PictureAsPdf, R.string.open_pdf, primary = false, Modifier.weight(1f)) {
            pickPdf.launch(arrayOf("application/pdf"))
          }
        }
      }
      if (recent.isEmpty()) {
        item { EmptyRecent() }
      } else {
        item {
          Text(
            stringResource(R.string.recent),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
          )
        }
        items(recent, key = { it.id }) { doc -> RecentRow(model, doc) }
      }
    }
  }
}

@Composable
private fun ActionTile(icon: ImageVector, label: Int, primary: Boolean, modifier: Modifier, onClick: () -> Unit) {
  val colors = MaterialTheme.colorScheme
  Card(
    onClick = onClick,
    modifier = modifier.height(104.dp),
    colors = CardDefaults.cardColors(
      containerColor = if (primary) colors.primaryContainer else colors.secondaryContainer,
      contentColor = if (primary) colors.onPrimaryContainer else colors.onSecondaryContainer,
    ),
  ) {
    Column(
      Modifier.fillMaxSize().padding(10.dp),
      verticalArrangement = Arrangement.Center,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Icon(icon, null, modifier = Modifier.size(30.dp))
      Spacer(Modifier.height(8.dp))
      Text(stringResource(label), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2)
    }
  }
}

@Composable
private fun EmptyRecent() {
  Column(
    Modifier.fillMaxWidth().padding(top = 40.dp, start = 24.dp, end = 24.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Box(
      Modifier.size(96.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
      contentAlignment = Alignment.Center,
    ) {
      Icon(Icons.Outlined.DocumentScanner, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(48.dp))
    }
    Text(stringResource(R.string.tagline), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    Text(
      stringResource(R.string.empty_recent),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun RecentRow(model: OcrViewModel, doc: Document) {
  val thumb by produceState<Bitmap?>(null, doc.id, doc.updated) { value = withContext(Dispatchers.IO) { model.thumbnail(doc) } }
  var menu by remember { mutableStateOf(false) }
  var confirm by remember { mutableStateOf(false) }
  Card(
    onClick = { model.openDocument(doc) },
    modifier = Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
  ) {
    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
      Surface(shape = RoundedCornerShape(6.dp), color = Color.White, modifier = Modifier.size(width = 52.dp, height = 68.dp)) {
        thumb?.let { Image(it.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
      }
      Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(doc.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
          buildString {
            append(
              if (System.currentTimeMillis() - doc.updated < DateUtils.MINUTE_IN_MILLIS) stringResource(R.string.just_now)
              else DateUtils.getRelativeTimeSpanString(doc.updated).toString(),
            )
            if (doc.kind == DocKind.PDF) append(" · ").append(pluralStringResource(R.plurals.pages_count, doc.pages, doc.pages))
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (doc.snippet.isNotEmpty()) {
          Text(
            doc.snippet,
            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
      Box {
        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more)) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
          DropdownMenuItem(
            text = { Text(stringResource(R.string.delete)) },
            leadingIcon = { Icon(Icons.Filled.DeleteOutline, null) },
            onClick = { menu = false; confirm = true },
          )
        }
      }
    }
  }
  if (confirm) {
    AlertDialog(
      onDismissRequest = { confirm = false },
      text = { Text(stringResource(R.string.delete_document, doc.title)) },
      confirmButton = { TextButton(onClick = { confirm = false; model.delete(doc) }) { Text(stringResource(R.string.delete)) } },
      dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) } },
    )
  }
}


private fun newPhotoUri(context: Context): Uri {
  val dir = File(context.cacheDir, "photos").apply { mkdirs() }
  val file = File(dir, "photo.jpg")
  return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

fun openUrl(context: Context, url: String) {
  context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
}
