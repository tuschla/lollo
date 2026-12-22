package app.milestone

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Where [SessionTrace] puts a session's sets. */
class SessionTraceLayoutTest {

    private fun session(vararg sets: Int) = sets.map { TraceExercise("Row", it, 0) }

    /** A phone's content width less the start of the line and its end curve. */
    private fun layout(exercises: List<TraceExercise>, last: Float = 300f) = SessionTraceLayout(exercises, 30f, last)

    @Test
    fun nodes_spanTheLine_andExercisesStandApart() {
        val l = layout(session(4, 4, 3, 3))
        assertFalse(l.segmented)
        assertEquals(14, l.nodes.size)
        assertEquals(30f, l.nodes.first(), 0.01f)
        assertEquals(300f, l.nodes.last(), 0.01f)
        val inside = l.nodes[1] - l.nodes[0]
        val between = l.nodes[4] - l.nodes[3]
        assertTrue(between > inside * 1.5f, "gap between exercises $between, inside one $inside")
    }

    @Test
    fun aboveTwentySets_orOnANarrowLine_theSessionIsBars() {
        assertFalse(layout(session(10, 10), last = 380f).segmented)
        assertTrue(layout(session(7, 7, 7), last = 2000f).segmented)
        assertTrue(layout(session(4, 4, 3, 3), last = 150f).segmented)
    }

    @Test
    fun bars_areAsLongAsTheirSets_andDoNotOverlap() {
        val l = layout(session(10, 5, 10))
        assertEquals(30f, l.bars.first().start, 0.01f)
        assertEquals(300f, l.bars.last().endInclusive, 0.01f)
        fun length(i: Int) = l.bars[i].endInclusive - l.bars[i].start
        assertEquals(length(0), length(1) * 2, 0.01f)
        assertTrue(l.bars.zipWithNext().all { (a, b) -> a.endInclusive < b.start })
    }

    @Test
    fun aSetsPlaceIsItsNode_orItsShareOfTheBar() {
        val few = session(4, 3)
        val nodes = layout(few)
        assertEquals(nodes.nodes[5], nodes.at(few, e = 1, set = 1), 0.01f)
        val many = session(10, 5, 10)
        val bars = layout(many)
        val bar = bars.bars[1]
        assertEquals((bar.start + bar.endInclusive) / 2, bars.at(many, e = 1, set = 2), 0.01f)
    }

    /** One set, and an exercise with more sets done than planned. */
    @Test
    fun shortAndOverfullSessions() {
        assertEquals(30f, layout(session(1)).nodes.single(), 0.01f)
        assertEquals(5, layout(listOf(TraceExercise("Row", 3, 5))).count)
    }
}
