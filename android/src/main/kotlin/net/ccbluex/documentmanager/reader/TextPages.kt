package net.ccbluex.documentmanager.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.theme.figures

/** @agent claude-opus-5-5 */
@Composable
internal fun TextPages(state: ReaderState, modifier: Modifier) {
    val texts = state.texts
    val reflow = state.reflow
    val (background, ink) = (reflow.paper ?: if (isSystemInDarkTheme()) Paper.DARK else Paper.LIGHT).colors
    Box(
        modifier.background(background).pointerInput(state) {
            detectTapGestures(onTap = { state.isFullScreen = !state.isFullScreen })
        }
    ) {
        if (texts == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center), color = ink)
        } else {
            Reflowed(state, texts, reflow, ink)
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Reflowed(state: ReaderState, texts: List<PageText>, reflow: Reflow, ink: Color) {
    val list = rememberLazyListState()
    val starts = remember(texts) { texts.runningFold(0) { index, page -> index + 1 + maxOf(page.paragraphs.size, 1) } }
    val width = with(LocalDensity.current) { (reflow.size * reflow.width * 0.5f).sp.toDp() }
    val style =
        TextStyle(
            fontFamily = reflow.font.family,
            fontSize = reflow.size.sp,
            lineHeight = (reflow.size * 1.55f).sp,
            color = ink,
            textAlign = TextAlign.Justify,
            hyphens = Hyphens.Auto,
            lineBreak = LineBreak.Paragraph,
        )
    LaunchedEffect(starts) {
        list.scrollToItem(starts.getOrElse(state.page) { 0 })
        snapshotFlow { list.firstVisibleItemIndex }
            .collect { index -> state.settle(starts.indexOfLast { it <= index }.coerceIn(0, texts.lastIndex)) }
    }
    LaunchedEffect(starts) { state.jumps.collect { list.scrollToItem(starts.getOrElse(it) { 0 }) } }
    AutoScroll(state, isRunning = true) { pixels ->
        list.dispatchRawDelta(pixels.toFloat())
        list.canScrollForward
    }
    val paragraph =
        Modifier.widthIn(max = width).fillMaxWidth().padding(horizontal = 24.dp, vertical = (reflow.size * 0.4f).dp)
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = PaddingValues(top = 24.dp, bottom = 72.dp),
    ) {
        texts.forEach { page ->
            item(key = "page-${page.page}") {
                Text(
                    stringResource(R.string.reader_page, page.page + 1),
                    style = MaterialTheme.typography.labelSmall.figures,
                    color = ink.copy(alpha = 0.55f),
                    modifier = Modifier.padding(top = if (page.page == 0) 0.dp else 24.dp, bottom = 8.dp),
                )
            }
            if (page.paragraphs.isEmpty()) {
                item(key = "empty-${page.page}") {
                    Text(
                        stringResource(R.string.reader_no_text),
                        style = style.copy(color = ink.copy(alpha = 0.6f)),
                        modifier = paragraph,
                    )
                }
            } else {
                items(page.paragraphs.size, key = { "${page.page}-$it" }) {
                    Text(page.paragraphs[it], style = style, modifier = paragraph)
                }
            }
        }
    }
}

/** @agent claude-opus-5-5 */
internal val Font.family: FontFamily
    get() =
        when (this) {
            Font.SERIF -> FontFamily.Serif
            Font.SANS -> FontFamily.SansSerif
            Font.MONO -> FontFamily.Monospace
        }

/** @agent claude-opus-5-5 */
private val Paper.colors: Pair<Color, Color>
    get() =
        when (this) {
            Paper.LIGHT -> Color(0xFFFAF9F6) to Color(0xFF1B1C1A)
            Paper.SEPIA -> Color(0xFFF4ECD8) to Color(0xFF5B4636)
            Paper.DARK -> Color(0xFF161715) to Color(0xFFECECE7)
        }
