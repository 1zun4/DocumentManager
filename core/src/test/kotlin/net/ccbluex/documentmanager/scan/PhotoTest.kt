package net.ccbluex.documentmanager.scan

import java.awt.Color
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

private const val WIDTH = 750
private const val HEIGHT = 1000
private const val FOCUS = 750.0

/** @agent claude-opus-5-6 */
class PhotoTest {
    private val poses =
        listOf(
            Pose(),
            Pose(turn = 7.0, tilt = 12.0),
            Pose(-18.0, -10.0, 8.0),
            Pose(20.0, 6.0, -15.0),
            Pose(-3.0, 18.0, 4.0),
        )

    @Test
    fun `straightens a letter that lies askew`() {
        for (table in listOf(Table.BLACK, Table.GRAY, Table.WOOD)) {
            for (pose in poses) {
                val letter = Paper(pose)
                val sheet = photo(table, letter).sheets(isStraight = false).single()
                assertFound(letter, sheet)
                assertEquals(210.0 / 297, sheet.width / sheet.height, 0.015, "$table, $pose")
            }
        }
    }

    @Test
    fun `is not misled by a shadow across the letter`() {
        for (pose in poses) {
            val letter = Paper(pose)
            val photo = photo(Table.GRAY, letter) { x, y -> 1 - 0.4 * ((x + y / 2 - 480) / 60).coerceIn(0.0, 1.0) }
            assertFound(letter, photo.sheets(isStraight = false).single())
        }
    }

    @Test
    fun `finds a letter on a pale desk with glare`() {
        for (pose in poses) {
            val letter = Paper(pose)
            val photo = photo(Table.PALE, letter) { x, y -> 0.75 + spot(x - 640, y - 110) }
            assertFound(letter, photo.sheets(isStraight = false).single())
        }
    }

    @Test
    fun `notices a second letter in the dark part of a pale desk`() {
        for (pose in listOf(Pose(4.0), Pose(-7.0, 3.0))) {
            val letters =
                arrayOf(Paper(Pose(2.0), y = -60.0), Paper(pose, x = 10.0, y = 262.0, ink = Color(200, 198, 194)))
            val photo = photo(Table.PALE, *letters) { x, y -> 0.6 + spot((x - 330) / 2, (y - 250) / 2) }
            assertTrue(photo.sheets(isStraight = false).size != 1, "$pose")
        }
    }

    @Test
    fun `finds a letter with jagged edges`() {
        for (pose in poses) {
            val letter = Paper(pose, isJagged = true)
            assertFound(letter, photo(Table.GRAY, letter).sheets(isStraight = false).single())
        }
    }

    @Test
    fun `never cuts off a letterhead`() {
        val bands = listOf(Color(20, 40, 90), Color(150, 20, 30), Color(60, 60, 60), Color(125, 128, 130))
        val found = bands.flatMap { band ->
            poses.mapNotNull { pose ->
                val letter = Paper(pose, band = band)
                val sheets = photo(Table.GRAY, letter).sheets(isStraight = false)
                sheets.singleOrNull()?.also { assertHolds(letter, it) }
            }
        }
        assertTrue(found.size >= 15, "${found.size} of 20")
    }

    @Test
    fun `leaves a photo alone when it isn't clear where the sheet ends`() {
        val pose = Pose(turn = 5.0, tilt = 6.0)
        val scenes =
            listOf(
                photo(Table.WHITE, Paper(pose)),
                photo(Table.GRAY, Paper(pose, y = 90.0)),
                photo(Table.GRAY, Paper(pose), Paper(Pose(-6.0), x = 190.0)),
                photo(Table.WOOD),
            )
        scenes.forEachIndexed { index, photo -> assertEquals(emptyList(), photo.sheets(isStraight = false), "$index") }
    }

    @Test
    fun `never takes a box on a form for the sheet`() {
        for (pose in listOf(Pose(), Pose(3.0), Pose(-6.0, 4.0))) {
            val form = photo(Table.FORM, Paper(pose, 160.0, 120.0))
            assertEquals(emptyList(), form.sheets(isStraight = false), "$pose")
        }
    }

    @Test
    fun `straightens receipts one by one`() {
        val receipts =
            listOf(
                Paper(Pose(-9.0), 80.0, 190.0, x = -80.0, y = -50.0),
                Paper(Pose(6.0, 4.0), 80.0, 160.0, x = 60.0, y = -60.0),
                Paper(Pose(14.0), 80.0, 120.0, x = 40.0, y = 100.0),
            )
        val photo = photo(Table.BLACK, *receipts.toTypedArray())
        val sheets = photo.sheets(isStraight = false)
        assertEquals(3, sheets.size)
        receipts.zip(sheets).forEach { (receipt, sheet) -> assertFound(receipt, sheet) }
        val boxes = photo.sheets(isStraight = true)
        assertEquals(3, boxes.size)
        assertTrue(boxes.all { it.corners[0].x == it.corners[3].x && it.corners[0].y == it.corners[1].y })
    }

    @Test
    fun `finds a sheet quickly`() {
        val photo = photo(Table.WOOD, Paper(poses[2]))
        photo.sheets(isStraight = false)
        assertTrue(measureTime { photo.sheets(isStraight = false) } < 2.seconds)
    }

    private fun assertFound(paper: Paper, sheet: Sheet) {
        assertHolds(paper, sheet)
        paper.corners.zip(sheet.corners).forEach { (expected, found) ->
            assertTrue(hypot(expected.x - found.x, expected.y - found.y) < 4, "$expected became $found")
        }
    }

    private fun assertHolds(paper: Paper, sheet: Sheet) {
        for (corner in paper.corners) {
            for ((from, to) in sheet.corners.zip(sheet.corners.drop(1) + sheet.corners.first())) {
                val area = (to.x - from.x) * (corner.y - from.y) - (to.y - from.y) * (corner.x - from.x)
                assertTrue(area / hypot(to.x - from.x, to.y - from.y) > -1, "$corner is outside of ${sheet.corners}")
            }
        }
    }

    private fun spot(x: Double, y: Double): Double = 0.5 * exp(-(hypot(x, y) / 130).pow(2))

    private fun photo(
        table: Table,
        vararg papers: Paper,
        light: (Double, Double) -> Double = { _, _ -> 1.0 },
    ): Photo {
        val random = Random(7)
        val pixels =
            IntArray(WIDTH * HEIGHT) {
                val x = it % WIDTH + 0.5
                val y = it / WIDTH + 0.5
                val color = papers.fold(table.color(x, y)) { below, paper -> paper.color(x, y, below) }
                val brightness = light(x, y)
                val grain = random.nextInt(-5, 6)
                fun level(value: Int) = (value * brightness + grain).toInt().coerceIn(0, 255)
                Color(level(color.red), level(color.green), level(color.blue)).rgb
            }
        return Photo(WIDTH, HEIGHT, pixels)
    }

    /** @agent claude-opus-5-6 */
    private enum class Table {
        BLACK,
        GRAY,
        WOOD,
        PALE,
        WHITE,
        FORM;

        fun color(x: Double, y: Double): Color =
            when (this) {
                BLACK -> Color(35, 35, 38)
                GRAY -> Color(120, 124, 128)
                WOOD -> (8 * sin(x / 7 + 2 * sin(y / 140))).toInt().let { Color(150 + it, 105 + it, 65 + it) }
                PALE -> Color(178, 172, 164)
                WHITE -> Color(226, 226, 224)
                FORM -> if (y !in 300.0..700.0 && y % 60 < 8 && x % 13 < 6) Color(60, 60, 60) else Color(196, 200, 206)
            }
    }

    /** @agent claude-opus-5-6 */
    private data class Pose(val turn: Double = 0.0, val tilt: Double = 0.0, val lean: Double = 0.0)

    /** @agent claude-opus-5-6 */
    private class Paper(
        pose: Pose,
        private val width: Double = 210.0,
        private val height: Double = 297.0,
        x: Double = 0.0,
        y: Double = 0.0,
        private val band: Color? = null,
        private val ink: Color = Color(70, 70, 75),
        private val isJagged: Boolean = false,
    ) {
        private val middle = doubleArrayOf(x, y, 330.0)
        private val across = turned(doubleArrayOf(1.0, 0.0, 0.0), pose)
        private val down = turned(doubleArrayOf(0.0, 1.0, 0.0), pose)
        private val away =
            DoubleArray(3) { across[(it + 1) % 3] * down[(it + 2) % 3] - across[(it + 2) % 3] * down[(it + 1) % 3] }

        val corners: List<Point> =
            listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1).map { (right, below) ->
                val place = DoubleArray(3) { middle[it] + (across[it] * right * width + down[it] * below * height) / 2 }
                Point(WIDTH / 2 + FOCUS * place[0] / place[2], HEIGHT / 2 + FOCUS * place[1] / place[2])
            }

        fun color(x: Double, y: Double, below: Color): Color {
            val ray = doubleArrayOf((x - WIDTH / 2) / FOCUS, (y - HEIGHT / 2) / FOCUS, 1.0)
            val reach = (away dot middle) / (away dot ray)
            val place = DoubleArray(3) { ray[it] * reach - middle[it] }
            val u = (place dot across) + width / 2
            val v = (place dot down) + height / 2
            val isInk = v % 9 < 2.4 && (u / 3).toInt() * 7 % 5 != (v / 9).toInt() % 5
            val color =
                when {
                    band != null && v < 32 ->
                        if (v in 12.0..17.0 && u in 20.0..90.0 && u % 5 < 3.5) Color.WHITE else band
                    isInk && u > 9 && u < width - 9 && v > 12 && v < height - 12 -> ink
                    else -> Color(228, 226, 220)
                }
            val inside = listOf(u, width - u, v, height - v).min() * FOCUS / middle[2] + 0.5
            val cover = if (isJagged) (if (inside > 0.5) 1.0 else 0.0) else inside.coerceIn(0.0, 1.0)
            fun mix(own: Int, other: Int) = (own * cover + other * (1 - cover)).toInt()
            return Color(mix(color.red, below.red), mix(color.green, below.green), mix(color.blue, below.blue))
        }

        private infix fun DoubleArray.dot(other: DoubleArray): Double = indices.sumOf { this[it] * other[it] }

        private fun turned(way: DoubleArray, pose: Pose): DoubleArray {
            val (lean, tilt, turn) = listOf(pose.lean, pose.tilt, pose.turn).map { it * PI / 180 }
            val (x, y, z) = way
            val side = doubleArrayOf(x * cos(lean) + z * sin(lean), y, z * cos(lean) - x * sin(lean))
            val tipped =
                doubleArrayOf(
                    side[0],
                    side[1] * cos(tilt) - side[2] * sin(tilt),
                    side[1] * sin(tilt) + side[2] * cos(tilt),
                )
            return doubleArrayOf(
                tipped[0] * cos(turn) - tipped[1] * sin(turn),
                tipped[0] * sin(turn) + tipped[1] * cos(turn),
                tipped[2],
            )
        }
    }
}
