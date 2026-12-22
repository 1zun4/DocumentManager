package net.ccbluex.documentmanager.reader

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.Toc
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.BrightnessMedium
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.FormatSize
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.KeyboardDoubleArrowDown
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Numbers
import androidx.compose.material.icons.outlined.ScreenLockRotation
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.theme.figures

/** @agent claude-opus-5-6 */
@Composable
fun ReaderMenuItems(state: ReaderState, onDismiss: () -> Unit) {
    val isReady = state.document != null
    Entry(R.string.reader_search, Icons.Outlined.Search, onDismiss, isEnabled = isReady) { state.startSearch() }
    Entry(R.string.reader_sign, Icons.Outlined.Draw, onDismiss, isEnabled = isReady) { state.sheet = Sheet.Signature }
    Entry(R.string.reader_options, Icons.Outlined.Tune, onDismiss) { state.sheet = Sheet.Options }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
internal fun ReadingOptions(state: ReaderState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val isReady = state.document != null
    val isDark = state.darkPages ?: isSystemInDarkTheme()
    Entry(R.string.reader_go_to_page, Icons.Outlined.Numbers, onDismiss, isEnabled = isReady) {
        state.sheet = Sheet.GoTo
    }
    Entry(R.string.reader_share_page, Icons.Outlined.Share, onDismiss, isEnabled = isReady) { state.share(context) }
    if (state.outline.isNotEmpty()) {
        Entry(R.string.reader_contents, Icons.AutoMirrored.Outlined.Toc, onDismiss) { state.sheet = Sheet.Contents }
    }
    HorizontalDivider()
    Entry(R.string.reader_text, Icons.AutoMirrored.Outlined.Article, onDismiss, state.isTextMode, isReady) {
        state.toggleText()
    }
    if (state.isTextMode) {
        Entry(R.string.reader_text_style, Icons.Outlined.FormatSize, onDismiss) { state.sheet = Sheet.Style }
    }
    Entry(R.string.reader_dark_pages, Icons.Outlined.DarkMode, onDismiss, isDark) { state.darkPages = !isDark }
    Entry(R.string.reader_two_pages, Icons.AutoMirrored.Outlined.MenuBook, onDismiss, state.isDualPage) {
        state.isDualPage = !state.isDualPage
    }
    Entry(
        R.string.reader_auto_scroll,
        Icons.Outlined.KeyboardDoubleArrowDown,
        onDismiss,
        state.isAutoScrolling,
        isReady,
    ) {
        state.isAutoScrolling = !state.isAutoScrolling
    }
    Entry(R.string.reader_brightness, Icons.Outlined.BrightnessMedium, onDismiss) { state.isAdjustingBrightness = true }
    HorizontalDivider()
    Entry(R.string.reader_lock_rotation, Icons.Outlined.ScreenLockRotation, onDismiss, state.isRotationLocked) {
        state.isRotationLocked = !state.isRotationLocked
    }
    Entry(R.string.reader_keep_screen_on, Icons.Outlined.Lightbulb, onDismiss, state.keepScreenOn) {
        state.keepScreenOn = !state.keepScreenOn
    }
    Entry(R.string.reader_remember_page, Icons.Outlined.BookmarkBorder, onDismiss, state.isRemembering) {
        state.isRemembering = !state.isRemembering
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Entry(
    label: Int,
    icon: ImageVector,
    onDismiss: () -> Unit,
    isChecked: Boolean? = null,
    isEnabled: Boolean = true,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        leadingIcon = { Icon(icon, null) },
        trailingIcon = isChecked?.takeIf { it }?.let { { Icon(Icons.Outlined.Check, null) } },
        enabled = isEnabled,
        onClick = {
            onDismiss()
            onClick()
        },
    )
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderSearchBar(state: ReaderState, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    TopAppBar(
        modifier = modifier,
        navigationIcon = {
            IconButton(onClick = state::closeSearch) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reader_close_search))
            }
        },
        title = {
            TextField(
                state = state.query,
                placeholder = { Text(stringResource(R.string.reader_search_hint)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = { state.next() },
                colors =
                    TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        actions = {
            val count =
                when {
                    state.query.text.isBlank() || state.isFinding -> null
                    state.matches.isEmpty() -> stringResource(R.string.reader_no_matches)
                    else -> stringResource(R.string.reader_matches, state.match + 1, state.matches.size)
                }
            count?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelLarge.figures,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = state::previous, enabled = state.matches.isNotEmpty()) {
                Icon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.reader_previous))
            }
            IconButton(onClick = state::next, enabled = state.matches.isNotEmpty()) {
                Icon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.reader_next))
            }
        },
    )
}
