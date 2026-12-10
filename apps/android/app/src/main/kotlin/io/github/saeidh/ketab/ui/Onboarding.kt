package io.github.saeidh.ketab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.saeidh.ketab.R
import kotlinx.coroutines.launch

private data class Slide(val icon: ImageVector, val title: Int, val body: Int)

private val slides = listOf(
  Slide(Icons.Outlined.DocumentScanner, R.string.intro_1_title, R.string.intro_1),
  Slide(Icons.Outlined.TouchApp, R.string.intro_2_title, R.string.intro_2),
  Slide(Icons.Outlined.Lock, R.string.intro_3_title, R.string.intro_3),
)

/** Three short pages on first start: what the app does, how to select, and privacy. */
@Composable
fun Onboarding(onDone: () -> Unit) {
  val pager = rememberPagerState { slides.size }
  val scope = rememberCoroutineScope()
  Surface(Modifier.fillMaxSize()) {
    Column(Modifier.safeDrawingPadding().padding(24.dp)) {
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        if (pager.currentPage < slides.size - 1) TextButton(onClick = onDone) { Text(stringResource(R.string.skip)) }
      }
      HorizontalPager(pager, Modifier.weight(1f)) { i ->
        val slide = slides[i]
        Column(
          Modifier.fillMaxSize(),
          verticalArrangement = Arrangement.Center,
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Box(
            Modifier.size(140.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
          ) {
            Icon(slide.icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(72.dp))
          }
          Spacer(Modifier.height(32.dp))
          Text(stringResource(slide.title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
          Spacer(Modifier.height(12.dp))
          Text(
            stringResource(slide.body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
          )
        }
      }
      Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalArrangement = Arrangement.Center) {
        repeat(slides.size) { i ->
          Box(
            Modifier
              .padding(4.dp)
              .size(if (i == pager.currentPage) 10.dp else 8.dp)
              .clip(CircleShape)
              .background(if (i == pager.currentPage) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
          )
        }
      }
      val last = pager.currentPage == slides.size - 1
      Button(
        onClick = { if (last) onDone() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } },
        modifier = Modifier.fillMaxWidth().height(52.dp),
      ) { Text(stringResource(if (last) R.string.get_started else R.string.next)) }
    }
  }
}
