package net.ccbluex.documentmanager.lock

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Duration.Companion.minutes

/** @agent claude-opus-5-6 */
class Lock(private val now: () -> Long = SystemClock::elapsedRealtime) {
    private var left = 0L
    private var isAsked = false

    var isClosed by mutableStateOf(true)
        private set

    fun open() {
        isClosed = false
    }

    fun askOnce(ask: () -> Unit) {
        if (isAsked) return
        isAsked = true
        ask()
    }

    fun leave() {
        left = now()
    }

    fun comeBack(): Boolean {
        if (now() - left < 1.minutes.inWholeMilliseconds) return false
        val wasOpen = !isClosed
        isClosed = true
        isAsked = false
        return wasOpen
    }
}
