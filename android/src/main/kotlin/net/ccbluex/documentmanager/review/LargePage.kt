package net.ccbluex.documentmanager.review

import android.graphics.Bitmap
import android.util.SizeF
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.scan.upright
import net.ccbluex.documentmanager.tools.BoxedPage
import net.ccbluex.documentmanager.tools.Boxes
import net.ccbluex.documentmanager.tools.PagePicture
import net.ccbluex.documentmanager.tools.PageSwitcher

/** @agent claude-opus-5-6 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LargePage(title: String, pages: List<File>, first: Int, onClose: () -> Unit) {
    var page by rememberSaveable { mutableIntStateOf(first) }
    val description = stringResource(R.string.tools_page_of, page + 1, pages.size)
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.back))
                        }
                    },
                )
            }
        ) { padding ->
            Column(Modifier.padding(padding)) {
                PageSwitcher(page, pages.size) { page = it }
                val picture = picture(pages[page], description)
                if (picture != null) key(page) { BoxedPage(picture, Boxes.Done, Modifier.fillMaxSize()) }
            }
        }
    }
}

/** @agent claude-opus-5-6 */
@Composable
private fun picture(page: File, description: String): PagePicture? {
    val image by
        produceState<Bitmap?>(null, page) {
            value = null
            value =
                try {
                    withContext(Dispatchers.IO) { upright(page, longest = 3000) }
                } catch (_: IOException) {
                    null
                }
        }
    return image?.let {
        PagePicture(it.asImageBitmap(), SizeF(it.width.toFloat(), it.height.toFloat()), emptyList(), description)
    }
}
