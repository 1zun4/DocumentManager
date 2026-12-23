package net.ccbluex.documentmanager

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.delay

/** @agent claude-opus-5-6 */
val LocalToday: ProvidableCompositionLocal<LocalDate> = compositionLocalOf { LocalDate.now() }

/** @agent claude-opus-5-6 */
@Composable
fun Today(content: @Composable () -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val today by
        produceState(LocalDate.now(), lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    value = LocalDate.now()
                    delay(Duration.between(LocalDateTime.now(), value.plusDays(1).atStartOfDay()).toMillis() + 1)
                }
            }
        }
    CompositionLocalProvider(LocalToday provides today, content = content)
}
