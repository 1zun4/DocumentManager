package net.ccbluex.documentmanager.archive

import android.content.Intent
import android.net.NetworkCapabilities.NET_CAPABILITY_NOT_VPN
import android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Constraints
import androidx.work.NetworkType
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ccbluex.documentmanager.MainActivity
import net.ccbluex.documentmanager.R
import net.ccbluex.documentmanager.app
import net.ccbluex.documentmanager.payment.Settlement
import net.ccbluex.documentmanager.reaching
import net.ccbluex.documentmanager.reminder.FinishReceiver
import net.ccbluex.documentmanager.settings.Library
import net.ccbluex.documentmanager.settings.Location
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class MarkTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.app
    private val id = UUID.randomUUID().toString()
    private val library = Library(id, "Haushalt", Location.WebDav("http://localhost:1/", "", ""))

    @Before
    fun setUp() = runBlocking {
        app.settings.updateData { it.copy(libraries = it.libraries + library) }
        Unit
    }

    @After
    fun tearDown() = runBlocking {
        app.remove(library)
        assertEquals(emptyList(), Mark.waiting(app).first().filter { it.library == id })
    }

    @Test
    fun marksThatStillWaitAreListed() = runBlocking {
        Settlement(id, "Strom", "Stromrechnung", day = 20_000, isCorrection = false).enqueue(app, library.location)
        app.sendBroadcast(
            Intent(app, FinishReceiver::class.java)
                .putExtra(MainActivity.EXTRA_LIBRARY, id)
                .putExtra(MainActivity.EXTRA_DOCUMENT, "Schwimmen")
                .putExtra(Intent.EXTRA_TITLE, "Schwimmunterricht")
        )
        val own = Mark.waiting(app).map { marks -> marks.filter { it.library == id } }
        val marks = withTimeout(30_000) { own.first { it.size == 2 } }
        assertEquals(
            listOf("Stromrechnung" to R.string.payment_paid, "Schwimmunterricht" to R.string.reminder_finish),
            marks.map { it.title to it.label },
        )
    }

    @Test
    fun aPlaceAtHomeNeedsNoInternet() {
        val cloud = Location.WebDav("https://cloud.example.com/dav", "", "")
        val request = assertNotNull(reaching(listOf(cloud, library.location)).requiredNetworkRequest)
        assertFalse(request.hasCapability(NET_CAPABILITY_VALIDATED))
        assertFalse(request.hasCapability(NET_CAPABILITY_NOT_VPN))
        assertEquals(NetworkType.CONNECTED, reaching(listOf(cloud)).requiredNetworkType)
        assertEquals(Constraints.NONE, reaching(listOf(cloud, library.location, Location.Phone(""))))
    }
}
