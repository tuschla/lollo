package app.milestone

/**
 * A run read back from the crash-safe active-run file ([ActiveRunStore]):
 * its fixes, as a plain list, plus the indices (ascending, ≥ 1) of the fixes that
 * opened a new recording segment live (a Pause/Resume or a long fix gap).
 * [RunSession.restore] breaks the recovered track at exactly these, so it counts
 * no leg the live run did not. [entryId] is the id the run is logged under
 * ([RunSession.entryId]); 0 in a file an older build wrote.
 */
class RecoveredTrack(
    private val points: List<GpsPoint>,
    val segmentStarts: List<Int>,
    val entryId: Long = 0L,
    /** The planned run it followed, and where in its steps it was; null in a free run and in
     *  a file of a build that did not keep them. */
    val plan: PrescriptionView? = null,
    val step: StepMark? = null,
    /** Reading the file failed, so the fixes here are not all it holds: it must be kept. */
    val unreadable: Boolean = false,
) : AbstractList<GpsPoint>() {
    override val size: Int get() = points.size
    override fun get(index: Int): GpsPoint = points[index]
}
