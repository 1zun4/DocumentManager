package net.ccbluex.documentmanager.reader

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.provider.Settings
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.pdf.view.PdfView
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.theme.figures

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
fun Reader(
    version: Any,
    state: ReaderState,
    copy: suspend (File) -> Unit,
    onEdited: suspend (File, Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(version) { state.open(version, copy, onEdited) }
    val dark = state.darkPages ?: isSystemInDarkTheme()
    val problem = state.problem
    Box(modifier) {
        when {
            state.document != null -> Pages(state, dark, Modifier.fillMaxSize())
            problem != null ->
                Problem(problem, state::reload.takeIf { state.isUnreachable }, Modifier.align(Alignment.Center))
            else -> CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
        if (state.isTextMode) TextPages(state, Modifier.fillMaxSize())
        Column(
            Modifier.align(Alignment.BottomCenter).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PageIndicator(state)
            if (state.signature != null) Placing(state)
            if (state.isAutoScrolling) SpeedBar(state)
            if (state.isAdjustingBrightness) BrightnessBar(state)
        }
        Notice(state, Modifier.align(Alignment.BottomCenter))
    }
    Sheets(state)
    WindowEffects(state)
    BackHandler(state.signature != null || state.isSearching || state.isFullScreen || state.isTextMode) { state.back() }
}

/** @agent claude-opus-5-6 */
@Composable
fun Problem(text: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (onRetry != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Pages(state: ReaderState, dark: Boolean, modifier: Modifier) {
    val viewId = rememberSaveable { View.generateViewId() }
    AutoScroll(state, isRunning = !state.isTextMode, scroll = state::scrollPages)
    AndroidView(
        factory = { context ->
            TapFrame(context).apply {
                addView(
                    PdfView(context).apply {
                        id = viewId
                        fastScrollPageIndicatorMarginEnd = -resources.displayMetrics.widthPixels
                    }
                )
                reader = state
            }
        },
        update = { frame ->
            val pages = frame.pages
            state.attach(pages)
            state.arrange(pages, if (state.isDualPage) 2 else 1)
            frame.paint(dark)
        },
        onRelease = { frame -> state.detach(frame.pages) },
        modifier = modifier,
    )
}

/** @agent claude-opus-5-5 */
internal class TapFrame(context: Context) : FrameLayout(context) {
    private val detector = GestureDetector(context, Gestures())
    private var hadSelection = false
    private var dark: Boolean? = null
    var reader: ReaderState? = null

    val pages: PdfView
        get() = getChildAt(0) as PdfView

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        detector.onTouchEvent(event)
        reader?.touch(event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL)
        return super.dispatchTouchEvent(event)
    }

    fun paint(dark: Boolean) {
        if (this.dark == dark) return
        this.dark = dark
        val night =
            floatArrayOf(
                -0.8392f,
                0f,
                0f,
                0f,
                236f,
                0f,
                -0.8353f,
                0f,
                0f,
                236f,
                0f,
                0f,
                -0.8235f,
                0f,
                231f,
                0f,
                0f,
                0f,
                1f,
                0f,
            )
        if (dark) {
            setLayerType(LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(night) })
        } else {
            setLayerType(LAYER_TYPE_NONE, null)
        }
    }

    /** @agent claude-opus-5-5 */
    private inner class Gestures : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            hadSelection = pages.currentSelection != null
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            if (!hadSelection) reader?.tap(pages.viewToPdfPoint(e.x, e.y))
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            val point = pages.viewToPdfPoint(e.x, e.y) ?: return
            reader?.press(point)
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
internal fun AutoScroll(state: ReaderState, isRunning: Boolean, scroll: (Int) -> Boolean) {
    val density = LocalDensity.current
    val step by rememberUpdatedState(scroll)
    LaunchedEffect(state.isAutoScrolling, isRunning) {
        if (!state.isAutoScrolling || !isRunning) return@LaunchedEffect
        var last = withFrameNanos { it }
        var carry = 0f
        var isMoving = true
        while (isMoving) {
            val now = withFrameNanos { it }
            carry += with(density) { state.speed.dp.toPx() } * (now - last) / 1_000_000_000f
            last = now
            val pixels = carry.toInt()
            carry -= pixels
            isMoving = step(pixels)
        }
        state.isAutoScrolling = false
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Composable
private fun PageIndicator(state: ReaderState) {
    var isMoving by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        state.motion.collectLatest {
            isMoving = true
            delay(1500)
            isMoving = false
        }
    }
    AnimatedVisibility(
        visible = state.pageCount > 1 && (isMoving || state.isTextMode),
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ) {
            Text(
                stringResource(R.string.reader_page_of, state.page + 1, state.pageCount),
                style = MaterialTheme.typography.labelMedium.figures,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Bar(content: @Composable RowScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.widthIn(max = 480.dp),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun SpeedBar(state: ReaderState) {
    Bar {
        Icon(Icons.Outlined.Speed, stringResource(R.string.reader_speed))
        ValueSlider(
            value = state.speed,
            range = 10f..240f,
            onChange = { state.speed = it },
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        )
        IconButton(onClick = { state.isAutoScrolling = false }) {
            Icon(Icons.Outlined.Stop, stringResource(R.string.reader_stop))
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun BrightnessBar(state: ReaderState) {
    val activity = LocalActivity.current
    val start = remember {
        activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f }
            ?: activity?.let {
                Settings.System.getInt(it.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128) / 255f
            }
            ?: 0.5f
    }
    Bar {
        Icon(Icons.Outlined.LightMode, stringResource(R.string.reader_brightness))
        ValueSlider(
            value = state.brightness ?: start,
            range = 0.01f..1f,
            onChange = { state.brightness = it },
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
        )
        IconButton(onClick = { state.isAdjustingBrightness = false }) {
            Icon(Icons.Outlined.Close, stringResource(R.string.reader_close))
        }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Placing(state: ReaderState) {
    Bar {
        Text(
            stringResource(R.string.reader_place_signature),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f, fill = false),
        )
        TextButton(onClick = { state.signature = null }) { Text(stringResource(R.string.cancel)) }
    }
}

/** @agent claude-opus-5-5 */
@Composable
private fun Notice(state: ReaderState, modifier: Modifier) {
    val host = remember { SnackbarHostState() }
    val text = state.notice?.let { stringResource(it) }
    LaunchedEffect(text) {
        if (text == null) return@LaunchedEffect
        host.showSnackbar(text)
        state.notice = null
    }
    SnackbarHost(host, modifier)
}

/** @agent claude-opus-5-5 */
@Composable
private fun WindowEffects(state: ReaderState) {
    val activity = LocalActivity.current ?: return
    val view = LocalView.current
    val keepScreenOn = state.keepScreenOn
    DisposableEffect(view, keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    val brightness = state.brightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    DisposableEffect(activity, brightness) {
        val window = activity.window
        window.attributes = window.attributes.apply { screenBrightness = brightness }
        onDispose {
            window.attributes =
                window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
    val isLocked = state.isRotationLocked
    DisposableEffect(activity, isLocked) {
        val previous = activity.requestedOrientation
        if (isLocked) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
        onDispose { activity.requestedOrientation = previous }
    }
    val isFullScreen = state.isFullScreen
    DisposableEffect(activity, isFullScreen) {
        val bars = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (isFullScreen) bars.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** @agent claude-opus-5-5 */
@Composable
internal fun ValueSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    steps: Int = 0,
) {
    val slider = rememberSliderState(value, steps, range)
    Slider(
        state = slider,
        onValueChange = {
            slider.value = it
            onChange(it)
        },
        modifier = modifier,
    )
}
