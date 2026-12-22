package app.milestone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The value axis of an exercise's chart ([valueAxis]). */
class ValueAxisTest {

    @Test
    fun theAxisHoldsEveryValueOnRoundSteps() {
        assertEquals(Triple(120.0, 180.0, 20.0), valueAxis(125.4, 172.8))
        assertEquals(Triple(5.0, 15.0, 5.0), valueAxis(5.0, 12.0))
        for ((lo, hi) in listOf(0.5 to 1.0, 40.0 to 45.0, 88.7 to 91.2, 30.0 to 600.0, 12.0 to 12.0, 1.0 to 1.0)) {
            val (from, to, step) = valueAxis(lo, hi)
            assertTrue(from in 0.0..lo && to >= hi && to > from, "$lo..$hi -> $from..$to")
            assertTrue((to - from) / step <= 5.0001, "$lo..$hi has ${(to - from) / step} steps")
        }
    }
}
