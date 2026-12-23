package net.ccbluex.documentmanager.lock

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** @agent claude-opus-5-6 */
class LockTest {
    private var time = 5_000_000L
    private val lock = Lock { time }

    @Test
    fun `is closed until someone opens it`() {
        assertTrue(lock.isClosed)
        lock.comeBack()
        assertTrue(lock.isClosed)
        lock.open()
        assertFalse(lock.isClosed)
    }

    @Test
    fun `stays open for a short trip and closes after a minute away`() {
        lock.open()
        lock.leave()
        time += 59_999
        assertFalse(lock.comeBack())
        assertFalse(lock.isClosed)

        lock.leave()
        time += 60_000
        assertTrue(lock.comeBack())
        assertTrue(lock.isClosed)

        lock.leave()
        time += 60_000
        assertFalse(lock.comeBack())
        assertTrue(lock.isClosed)
    }

    @Test
    fun `asks by itself once and again after a minute away`() {
        var asked = 0
        repeat(2) { lock.askOnce { asked++ } }
        lock.leave()
        time += 2_000
        lock.comeBack()
        lock.askOnce { asked++ }
        assertEquals(1, asked)
        assertTrue(lock.isClosed)

        lock.leave()
        time += 60_000
        lock.comeBack()
        lock.askOnce { asked++ }
        assertEquals(2, asked)
    }
}
