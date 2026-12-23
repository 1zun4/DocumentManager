package net.ccbluex.documentmanager.archive

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.archive.Notice.About
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-6 */
class NoticeTest {
    private val due = LocalDate.of(2027, 5, 3)

    private fun bill(id: String, due: LocalDate?, added: Long? = null, reminder: Reminder? = null) =
        Document(
            id,
            "$id.pdf",
            details =
                Details(
                    title = id,
                    payment = Payment("Stadtwerke", null, amount = Amount(5495), due = due),
                    reminder = reminder,
                    added = added,
                ),
        )

    private fun days(contents: Contents, first: LocalDate, count: Int): List<LocalDate> {
        var shown = emptyList<Notice>()
        return (0L until count).map(first::plusDays).filter { today ->
            val new = contents.notices(today, 3, shown)
            shown = new.fold(shown) { all, notice -> all.replace(notice) }
            new.isNotEmpty()
        }
    }

    @Test
    fun `mentions a bill before it is due and ever more rarely afterwards`() {
        val shown = days(Contents(listOf(bill("Strom", due))), due.minusDays(30), 200)
        assertEquals(listOf(-3L, 1, 7, 14, 30, 61, 91, 121, 151), shown.map { it.toEpochDay() - due.toEpochDay() })
    }

    @Test
    fun `counts calendar days over a leap day and the change to summer time`() {
        val leap = days(Contents(listOf(bill("Strom", LocalDate.of(2028, 3, 1)))), LocalDate.of(2028, 2, 20), 30)
        assertEquals(LocalDate.of(2028, 2, 27), leap.first())
        assertEquals(LocalDate.of(2028, 3, 2), leap[1])
        val summer = days(Contents(listOf(bill("Gas", LocalDate.of(2027, 3, 29)))), LocalDate.of(2027, 3, 20), 12)
        assertEquals(listOf(LocalDate.of(2027, 3, 26), LocalDate.of(2027, 3, 30)), summer)
    }

    @Test
    fun `catches up once after the phone was off`() {
        val contents = Contents(listOf(bill("Strom", due)))
        val late = contents.notices(due.plusDays(20), 3, emptyList())
        assertEquals(listOf(14), late.map { it.step })
        assertEquals(emptyList(), contents.notices(due.plusDays(21), 3, late))
    }

    @Test
    fun `reminds three times until it is ticked off`() {
        val fitness = Document("Fitness", "Fitness.pdf", details = Details(reminder = Reminder(due, "Kündigen")))
        val contents = Contents(listOf(fitness))
        val shown = days(contents, due.minusDays(5), 60)
        assertEquals(listOf(0L, 3, 6), shown.map { it.toEpochDay() - due.toEpochDay() })
        val late = contents.notices(due.plusDays(8), 3, emptyList())
        assertEquals(listOf(6), late.map { it.step })
        assertEquals(emptyList(), contents.notices(due.plusDays(9), 3, late))
        assertEquals(emptyList(), contents.notices(due.plusDays(14), 3, emptyList()))
    }

    @Test
    fun `keeps a bill and a reminder on the same day apart`() {
        val contents = Contents(listOf(bill("Strom", due, reminder = Reminder(due, "Zählerstand"))))
        val bill = contents.notices(due.minusDays(3), 3, emptyList())
        assertEquals(listOf(About.BILL), bill.map { it.about })
        assertEquals(listOf(About.REMINDER), contents.notices(due, 3, bill).map { it.about })
    }

    @Test
    fun `mentions many long overdue bills together once in thirty days`() {
        val contents = Contents((1..300L).map { bill("Rechnung $it", due.minusDays(it)) })
        val shown = days(contents, due.plusDays(61), 90)
        assertEquals(listOf(61L, 91, 121), shown.map { it.toEpochDay() - due.toEpochDay() })
        val notices = contents.notices(due.plusDays(61), 3, emptyList())
        assertEquals(listOf(Notice(About.LONG_OVERDUE, "", due.plusDays(61))), notices)
    }

    @Test
    fun `stays quiet about paid bills and bills filed long after they were due`() {
        val berlin = ZoneId.of("Europe/Berlin")
        val added = ZonedDateTime.of(2027, 7, 20, 12, 0, 0, 0, berlin).toInstant().toEpochMilli()
        val paid = bill("Gas", due).run { copy(details = details.paid(due)) }
        val contents = Contents(listOf(paid, bill("Alt", due, added)))
        assertEquals(emptyList(), days(contents, due.minusDays(5), 200))
    }

    @Test
    fun `asks again when the due date moves`() {
        val shown = Contents(listOf(bill("Strom", due))).notices(due, 3, emptyList())
        val moved = Contents(listOf(bill("Strom", due.plusDays(14))))
        assertEquals(emptyList(), moved.notices(due.plusDays(1), 3, shown))
        assertEquals(1, moved.notices(due.plusDays(11), 3, shown).size)
    }

    @Test
    fun `follows renamed and moved documents`() {
        val reminder = Reminder(due, "Kündigen")
        val before = Contents(listOf(bill("Strom", due, reminder = reminder), bill("Gas", due.plusDays(1))))
        val shown = before.notices(due, 3, emptyList())
        assertEquals(3, shown.size)
        val after = Contents(listOf(bill("Wohnung/Abschlag", due, reminder = reminder), bill("Gas", due.plusDays(1))))
        val followed = after.follow(shown, due)
        assertEquals(emptyList(), after.notices(due, 3, followed))
        assertEquals(setOf("Wohnung/Abschlag", "Gas"), followed.map { it.document }.toSet())
    }

    @Test
    fun `a new bill does not inherit from one that is still there`() {
        val shown = Contents(listOf(bill("Strom", due))).notices(due, 3, emptyList())
        val both = Contents(listOf(bill("Strom", due), bill("Strom 2", due)))
        assertEquals(listOf("Strom 2"), both.notices(due, 3, both.follow(shown, due)).map { it.document })
    }

    @Test
    fun `forgets what is long gone`() {
        val shown = Contents(listOf(bill("Strom", due))).notices(due, 3, emptyList())
        assertEquals(1, Contents().follow(shown, due.plusDays(90)).size)
        assertEquals(0, Contents().follow(shown, due.plusDays(91)).size)
    }

    @Test
    fun `reads the filing day in the time zone of the phone`() {
        val home = TimeZone.getDefault()
        val added = ZonedDateTime.of(2027, 7, 2, 23, 30, 0, 0, ZoneId.of("Europe/Berlin")).toInstant().toEpochMilli()
        val contents = Contents(listOf(bill("Strom", due, added)))
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
            assertEquals(1, contents.due(due.plusDays(70)).size)
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Auckland"))
            assertEquals(0, contents.due(due.plusDays(70)).size)
        } finally {
            TimeZone.setDefault(home)
        }
    }

    @Test
    fun `survives being stored`() {
        val notice = Notice(About.BILL, "Strom", due, "EUR54.95", 7)
        val stored = Json.encodeToString(Notice.serializer(), notice)
        assertEquals(notice, Json.decodeFromString(Notice.serializer(), stored))
    }
}
