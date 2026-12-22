package app.milestone.qa

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import app.milestone.AppTheme
import app.milestone.BgTop
import app.milestone.BlockRows
import app.milestone.BlockSession
import app.milestone.BlockWeek
import app.milestone.DarkMode
import app.milestone.JvmDefaultsRule
import app.milestone.LolloTheme
import app.milestone.TraceKind
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The training block's marks, read off the drawn row: the days fill the width, and a
 *  lift and a run of one day stay apart in every theme. */
@RunWith(RobolectricTestRunner::class)
class BlockMarksTest {

    @get:Rule
    val rule = createComposeRule()

    @get:Rule
    val jvmDefaults = JvmDefaultsRule()

    private val both = listOf(BlockSession(TraceKind.Lift, 1f, done = true), BlockSession(TraceKind.Run, 1f, done = true))
    private val sunday = listOf(BlockSession(TraceKind.Lift, 1f, done = true))

    private var look by mutableStateOf(AppTheme.Rose to DarkMode.Light)

    private fun row(): PixelMap = rule.onNodeWithContentDescription("Week 1").captureToImage().toPixelMap()

    private fun show() = rule.setContent {
        LolloTheme(look.first, look.second, dynamicColor = false) {
            Box(Modifier.width(300.dp).background(BgTop)) {
                BlockRows(listOf(BlockWeek("", "", "Week 1", listOf(both, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), sunday))))
            }
        }
    }

    /** With no label and no total their gaps (8dp) are all that is left at the sides. */
    private val gap get() = 8 * rule.density.density
    private fun slot(row: PixelMap) = (row.width - 2 * gap) / 7

    @Test
    fun theDaysFillTheWidthBesideTheLabels() {
        show()
        val row = row()
        val y = row.height / 2
        val ground = row[0, 0]
        val inked = (0 until row.width).filter { row[it, y] != ground }
        val slot = slot(row)
        // The Sunday mark's right edge: its middle and the largest radius that fits.
        val radius = minOf(12 * rule.density.density, slot / 2 - rule.density.density)
        assertEquals("the last mark's edge", row.width - gap - slot / 2 + radius, inked.last().toFloat(), 2f)
        assertTrue("the first mark starts at ${inked.first()}", inked.first() < gap + slot / 2)
    }

    /** Where lift and run are both greys (Paper without the system accent) the lift is a
     *  square; elsewhere their colors tell them apart. */
    @Test
    fun aLiftAndARunOfOneDayStayApart() {
        show()
        for (mode in listOf(DarkMode.Light, DarkMode.Dark)) {
            for (theme in AppTheme.entries) {
                look = theme to mode
                rule.waitForIdle()
                val row = row()
                val d = rule.density.density
                val x = gap + slot(row) / 2
                val y = row.height / 2f
                val r = 5.5f * d
                fun pixel(px: Float, py: Float) = row[px.roundToInt(), py.roundToInt()]
                val lift = pixel(x - r, y)
                val run = pixel(x + r, y)
                assertNotEquals("$theme ${mode.suffix}: the two marks' colors", lift, run)
                // Toward the outer top corner a square is still inked and a disc is not.
                val corner = 0.76f * r
                assertEquals("$theme ${mode.suffix}: the lift is a square", theme == AppTheme.Paper, pixel(x - r - corner, y - corner) == lift)
                assertNotEquals("$theme ${mode.suffix}: the run is round", run, pixel(x + r + corner, y - corner))
            }
        }
    }
}
