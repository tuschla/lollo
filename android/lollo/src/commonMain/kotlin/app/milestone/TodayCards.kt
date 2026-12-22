package app.milestone

/** Which column a [TodayCard] stands in on a two-pane window. */
internal enum class TodayPane { Session, Week }

/** The reports and safety rows one card states for a hold: [rows] behind its "?", the
 *  [faceText] line under its call, the [resolution] it offers, and "Remove report"
 *  while a pain report is active ([removeReport]). */
internal data class HoldGroup(
    val rows: List<AdjustmentView>,
    val resolution: HoldResolutionView?,
    val removeReport: Boolean,
) {
    val faceText: String get() = resolution?.paused_text.orEmpty().ifBlank { rows.firstOrNull()?.summary.orEmpty() }
}

/**
 * One card of Today. [todayCards] decides which there are and in what order from the
 * model alone; [TodayCardView] draws them. [key] is unique on the screen and the same
 * for a card that stays, so a card that appears or moves animates by itself.
 */
internal sealed interface TodayCard {
    val key: String
    val pane: TodayPane get() = TodayPane.Session

    /** Under 18: the plan pause, a calm card in place of the banner. */
    data object YouthHold : TodayCard {
        override val key get() = "youth-hold"
    }

    /** A hold the banner does not state in full (a referral, a review deferral). */
    data class Hold(val evidence: HoldEvidence) : TodayCard {
        override val key get() = "hold"
    }

    /** What still works while training is paused. */
    data object StillWorks : TodayCard {
        override val key get() = "still-works"
    }

    /** Under 18: the week as a line and the weekly activity card. */
    data class YouthActivity(val view: YouthActivityView) : TodayCard {
        override val key get() = "youth-activity"
    }

    /** The day's call, when it is not the session itself. With [hold] it is the safety
     *  call and hosts the hold; [general] are the session-wide coaching rows it hosts,
     *  [winAdvice] the next-time advice for the lift of a new best. */
    data class Headline(
        val view: TodayHeadlineView,
        val adjustment: AdjustmentView?,
        val hold: HoldGroup?,
        val general: List<AdjustmentView>,
        val winAdvice: AdjustmentView?,
    ) : TodayCard {
        override val key get() = "headline"
    }

    /** The safety adjustment that hosts a hold. */
    data class SafetyCall(val row: AdjustmentView, val hold: HoldGroup) : TodayCard {
        override val key get() = "safety"
    }

    /** A hold that lets training go on, with its "I've recovered". */
    data class Resolution(val view: HoldResolutionView, val removeReport: Boolean) : TodayCard {
        override val key get() = "resolution:${view.signal}"
    }

    /** A pain report no card above states: its "Remove report". */
    data class PainReport(val context: String?) : TodayCard {
        override val key get() = "pain-report"
    }

    /** The session's name, facts and line. [next]: a later day's session, which nothing
     *  on the screen can start. */
    data class SessionHead(
        val view: SessionPlanView,
        val today: Boolean,
        val adjusted: Boolean,
        // The session's adjustment, unless a card above states it.
        val adjustment: AdjustmentView?,
        val coachStatus: List<AdjustmentView>,
    ) : TodayCard {
        override val key get() = "head"
    }

    /** The current exercise and the others. */
    data class SessionItems(val view: SessionPlanView, val today: Boolean) : TodayCard {
        override val key get() = "session"
    }

    data class RestHead(val next: SessionPlanView) : TodayCard {
        override val key get() = "head"
    }

    data class DoneHead(val done: SessionDoneView, val session: SessionPlanView?) : TodayCard {
        override val key get() = "head"
    }

    /** The finished session's exercises, new bests and takeaway. [ended]: the exercises
     *  finishing it ended, which "Resume session" reopens. */
    data class DoneItems(val done: SessionDoneView, val feedback: FeedbackView?, val ended: List<PrescriptionView>) : TodayCard {
        override val key get() = "session"
    }

    /** The next session on a day without one to do. */
    data class NextSession(val view: SessionPlanView) : TodayCard {
        override val key get() = "next"
    }

    /** No plan: the way to one, or why there is none. */
    data class NoPlan(val prompt: PlanPrompt) : TodayCard {
        override val key get() = "head"
    }

    /** A coaching adjustment, with the session-wide rows it hosts. */
    data class Coaching(val row: AdjustmentView, val general: List<AdjustmentView>, val nth: Int = 0) : TodayCard {
        // Two rows can share an exercise and a summary.
        override val key get() = "coaching:${row.exercise}:${row.summary}:$nth"
    }

    /** Several notes as one row a tap opens. */
    data class Notes(val cards: List<TodayCard>) : TodayCard {
        override val key get() = "notes"
    }

    data class Feedback(val view: FeedbackView, val winAdvice: AdjustmentView?) : TodayCard {
        override val key get() = "feedback"
    }

    /** What the plan's advice rests on, where no session's "?" can hold it. */
    data class EngineNote(val row: AdjustmentView) : TodayCard {
        override val key get() = "engine:${row.summary}"
    }

    data object Readiness : TodayCard {
        override val key get() = "readiness"
    }

    data object Week : TodayCard {
        override val key get() = "week"
        override val pane get() = TodayPane.Week
    }

    /** Nothing logged yet, and no week to say so. */
    data object EmptyHint : TodayCard {
        override val key get() = "empty"
    }

    data class Progress(val trend: E1rmTrend) : TodayCard {
        override val key get() = "progress"
        override val pane get() = TodayPane.Week
    }
}

/** Why there is no plan, which picks the text and the action of [TodayCard.NoPlan]. */
internal enum class PlanPrompt { Setup, Generate, HealthHold, NothingToPlan }

/** Something was logged or a readiness signal is in: the day has a call to make. */
internal fun ViewModel.hasSignal(): Boolean =
    feedback != null || adjustments.isNotEmpty() || review_adjustments.isNotEmpty() || input_count > 0 ||
        latest_checkin != null || readiness_summary.isNotEmpty() || baseline_status.isNotEmpty() ||
        lifts.isNotEmpty() || runs.isNotEmpty()

/** Notes above the session fold into one row from this many on. */
private const val FoldNotesFrom = 2

/**
 * Today's cards in order. Safety is always first, under the pinned banner; then the
 * day's session, rest or finished session with its adjustments directly under its
 * name, the week, and what is only worth reading after that. While training is blocked
 * only the hold, what still works and the read-only week are left.
 *
 * Coaching reads as one card per exercise ([coachingPerExercise]), and once today's
 * session is done the adjustments that shaped it are spent: only safety calls and
 * next-time notes stay. One safety card hosts each hold, its other safety rows behind
 * its "?". A new best and its lift's next-time advice (the row the core marks
 * `win_advice`) share one card. On a [shortWindow] a single note folds as well, so the
 * session's action stays on the screen.
 */
internal fun todayCards(model: ViewModel, trend: E1rmTrend? = null, shortWindow: Boolean = false): List<TodayCard> =
    if (model.train_blocked) blockedCards(model) else openCards(model, trend, shortWindow)

private fun blockedCards(model: ViewModel): List<TodayCard> = buildList {
    val youth = holdAction(model.hold_reason, model.safety_tier) == HoldAction.CheckAge
    if (youth) add(TodayCard.YouthHold)
    val pregnancyWarning = model.profile?.health?.pregnancy_warning_sign == true
    // A hold the banner (or the youth card) states in full gets no card of its own.
    if (!bannerStatesHold(model.hold_reason, model.safety_tier, pregnancyWarning)) holdEvidence(model)?.let { add(TodayCard.Hold(it)) }
    if (!youth) add(TodayCard.StillWorks)
    model.youth_activity?.let { add(TodayCard.YouthActivity(it)) }
    if (model.week_plan.isNotEmpty() || model.program != null) add(TodayCard.Week)
}

private fun openCards(model: ViewModel, trend: E1rmTrend?, shortWindow: Boolean): List<TodayCard> {
    val hasSignal = model.hasSignal()
    val headline = model.today_headline
    val fb = model.feedback
    val today = model.today()
    val session = model.next_session
    val sessionDone = model.session_done?.takeIf { it.items.isNotEmpty() }
    val todayRow = model.week_plan.firstOrNull { it.epoch_day == today }
    val todayItems = todayRow?.items.orEmpty()

    // An in-session cue is spent as soon as its own exercise is settled.
    val settledToday = todayItems.filter { it.exercise.isNotBlank() && (it.done || it.status.isSettled) }
        .map { it.exercise }.let(::nameKeys).toSet()
    val spent = { a: AdjustmentView ->
        !a.safety_critical && (
            sessionDone != null ||
                ((a.suggested_load_kg != null || a.suggests_end_exercise) && a.exercise?.let(::nameKey) in settledToday)
            )
    }
    // Several rules emit the same summary: the core marks the rows the headline or the
    // session's adjustment already states. A return check states its advice on its own
    // item, so no card repeats it.
    val sessionOwned = session?.adjustment_on_item == true
    val headlineAdjustment = model.adjustments.firstOrNull { it.repeats_headline }
    val showHeadline = hasSignal && headline.kind != HeadlineKind.Prescription &&
        headlineAdjustment?.let(spent) != true &&
        !(headline.kind == HeadlineKind.Adjustment && sessionOwned && headline.repeats_session)
    val listed = if (!hasSignal) emptyList() else {
        model.adjustments.byAdjustmentPriority()
            .filterNot { it.repeats_headline || spent(it) || (sessionOwned && it.repeats_session) } +
            model.review_adjustments.byAdjustmentPriority().filterNot { it.repeats_headline }
    }

    // Safety: one card hosts the hold, its other rows behind its "?".
    val softResolutions = model.hold_resolutions.filter { it.action_label.isNotBlank() }
    val painReported = model.readiness_summary.any { it.signal == ReadinessSignal.Pain }
    val headlineHosts = showHeadline && headline.grade != null && headline.safety_critical
    val safetyListed = listed.filter { it.safety_critical }
    val hostAdjustment = if (headlineHosts) null else safetyListed.firstOrNull()
    val hosted = headlineHosts || hostAdjustment != null
    val hold = HoldGroup(safetyListed.filterNot { it === hostAdjustment }, softResolutions.firstOrNull(), painReported)

    // Coaching: session-wide rows read as one card, hosted by an adjustment headline
    // that speaks session-wide, else by the first of them.
    val coaching = coachingPerExercise(
        headlineExercise = headlineAdjustment?.exercise?.takeIf { showHeadline },
        candidates = listed.filterNot { it.safety_critical },
    )
    val headlineAdjusts = showHeadline && headline.kind == HeadlineKind.Adjustment && headline.grade != null && !headlineHosts
    val headlineHostsGeneral = headlineAdjusts && headlineAdjustment?.exercise.isNullOrBlank()
    val general = coaching.filter { it.exercise.isNullOrBlank() }
    val generalHost = if (headlineHostsGeneral) null else general.firstOrNull()
    val generalRows = general.filterNot { it === generalHost }

    // The done card owns a takeaway that is not a safety one.
    val feedback = fb?.takeIf { headline.kind != HeadlineKind.Feedback }
    val doneOwnsFeedback = sessionDone != null && feedback?.safety_critical == false
    val winShown = fb != null && !fb.safety_critical && fb.grade != null && fb.category == FeedbackCategory.PositiveMastery &&
        ((feedback != null && !doneOwnsFeedback) || (showHeadline && headline.kind == HeadlineKind.Feedback))
    val winAdvice = if (winShown) coaching.firstOrNull { it.win_advice } else null

    val headlineCard = if (!showHeadline) null else TodayCard.Headline(
        headline,
        headlineAdjustment,
        hold = hold.takeIf { headlineHosts },
        general = if (headlineHostsGeneral) generalRows else emptyList(),
        winAdvice = winAdvice.takeIf { headline.kind == HeadlineKind.Feedback },
    )

    // The session's own adjustment: its prose is a card above the session unless one
    // there already speaks.
    val sessionAdjustment = session?.adjustment?.takeIf {
        session.status == SessionStatus.Adjusted && !it.safety_critical && !sessionOwned
    }
    val repeatedAbove = sessionOwned || (showHeadline && headline.repeats_session) || (hasSignal && feedback?.repeats_session == true) ||
        safetyListed.any { it.repeats_session } || coaching.any { it.repeats_session }
    val sessionCard = sessionAdjustment?.takeIf { !hosted && coaching.isEmpty() && !headlineAdjusts && !repeatedAbove }

    val notes = buildList {
        if (headlineAdjusts) add(headlineCard!!)
        coaching.filterNot { a -> generalRows.any { it === a } || a === winAdvice }.forEachIndexed { i, a ->
            add(TodayCard.Coaching(a, if (a === generalHost) generalRows else emptyList(), i))
        }
        sessionCard?.let { add(TodayCard.Coaching(it, emptyList())) }
    }
    val foldFrom = if (shortWindow && session?.epoch_day == today) 1 else FoldNotesFrom

    // Engine-meta disclosures sit in the session's "?". While a hold is active they are
    // dropped ("loads stay at plan" would contradict it); without a session only a
    // safety-critical one stays.
    val meta = if (hasSignal && !hosted && model.hold_resolutions.isEmpty()) listOfNotNull(model.provisional, model.autoreg_source) else emptyList()

    return buildList {
        if (headlineHosts) add(headlineCard!!)
        hostAdjustment?.let { add(TodayCard.SafetyCall(it, hold)) }
        softResolutions.drop(if (hosted) 1 else 0).forEach { r ->
            add(TodayCard.Resolution(r, removeReport = painReported && !hosted && r.signal == ReadinessSignal.Pain))
        }
        // A pain report with no card of its own above still gets its undo.
        if (painReported && !hosted && softResolutions.none { it.signal == ReadinessSignal.Pain }) {
            add(TodayCard.PainReport(model.active_pain?.context))
        }

        val live = session?.takeIf { it.epoch_day == today }
        when {
            live != null -> add(sessionHead(live, true, sessionAdjustment, repeatedAbove || sessionCard != null, meta))
            sessionDone != null -> add(TodayCard.DoneHead(sessionDone, todayRow))
            session != null && model.today_surface.rest_today -> add(TodayCard.RestHead(session))
            session != null -> add(sessionHead(session, false, sessionAdjustment, repeatedAbove || sessionCard != null, meta))
            model.profile == null -> add(TodayCard.NoPlan(PlanPrompt.Setup))
            else -> add(
                TodayCard.NoPlan(
                    when (model.plan_withheld) {
                        null -> PlanPrompt.Generate
                        PlanWithheld.HealthHold -> PlanPrompt.HealthHold
                        PlanWithheld.NothingToPlan -> PlanPrompt.NothingToPlan
                    },
                ),
            )
        }
        if (notes.size >= foldFrom) add(TodayCard.Notes(notes)) else addAll(notes)

        // The week comes before the session once there is nothing left to do today.
        val week = TodayCard.Week.takeIf {
            session != null && (model.week_plan.isNotEmpty() || model.program != null) ||
                model.this_week?.days.orEmpty().any { it.done.isNotEmpty() }
        }
        val headIsSession = live != null || (sessionDone == null && session != null && !model.today_surface.rest_today)
        if (!headIsSession) week?.let(::add)
        when {
            session != null && headIsSession -> add(TodayCard.SessionItems(session, today = live != null))
            else -> {
                sessionDone?.let { done ->
                    val ended = todayItems.filter { it.ended_early && it.exercise.isNotBlank() }
                    add(TodayCard.DoneItems(done, if (doneOwnsFeedback) feedback else null, ended))
                }
                session?.let { add(TodayCard.NextSession(it)) }
            }
        }
        // The all-clear repeats what the day's head already says.
        if (headlineCard != null && !headlineHosts && !headlineAdjusts && headline.kind != HeadlineKind.AllClear) {
            add(headlineCard)
        }
        if (session == null) meta.filter { it.safety_critical }.forEach { add(TodayCard.EngineNote(it)) }
        if (hasSignal && feedback != null && !doneOwnsFeedback) add(TodayCard.Feedback(feedback, winAdvice))
        if (headIsSession) week?.let(::add)
        if (model.stripReadinessRows().isNotEmpty() || model.baseline_status.isNotEmpty()) add(TodayCard.Readiness)
        if (!hasSignal && week == null) add(TodayCard.EmptyHint)
        if (trend != null && model.showLifting()) add(TodayCard.Progress(trend))
    }
}

private fun sessionHead(
    s: SessionPlanView,
    today: Boolean,
    adjustment: AdjustmentView?,
    statedAbove: Boolean,
    meta: List<AdjustmentView>,
) = TodayCard.SessionHead(
    s,
    today = today,
    adjusted = adjustment != null,
    adjustment = s.adjustment?.takeIf { s.status == SessionStatus.Adjusted && !statedAbove },
    coachStatus = meta,
)

/**
 * The coaching (non-safety) adjustments Today shows: ONE per exercise. For an
 * exercise the headline already speaks about, none; otherwise the in-session cue
 * (it reacts to today's sets, so it is the newest word) wins over a plan-level
 * or next-time note, else the first in priority order. Adjustments with no
 * exercise all stay. Order is preserved.
 */
internal fun coachingPerExercise(headlineExercise: String?, candidates: List<AdjustmentView>): List<AdjustmentView> {
    val key = { a: AdjustmentView -> a.exercise?.takeIf { it.isNotBlank() }?.let(::nameKey) }
    val inSession = { a: AdjustmentView -> a.suggested_load_kg != null || a.suggests_end_exercise }
    val headlineKey = headlineExercise?.takeIf { it.isNotBlank() }?.let(::nameKey)
    val chosen = candidates.groupBy(key).mapValues { (_, group) -> group.firstOrNull(inSession) ?: group.first() }
    return candidates.filter { a ->
        val k = key(a)
        k == null || (k != headlineKey && chosen[k] === a)
    }
}

// Signals that need hardware the app can't read yet: never shown as pills
// until an integration exists.
private val hardwareOnlySignals = setOf(
    ReadinessSignal.BarVelocity, ReadinessSignal.VelocityLoss, ReadinessSignal.AerobicDecoupling, ReadinessSignal.HrvCv,
)

/** The readiness rows the strip shows as pills: measured signals with an app
 *  integration, minus any signal an active hold card on Today already states.
 *  A scoped pain stop (the session still runs) keeps its pill, like a tendon
 *  report: its card speaks for the stopped exercises, not the readiness. */
internal fun ViewModel.stripReadinessRows(): List<ReadinessSignalView> =
    readiness_summary.filter { row ->
        row.signal !in hardwareOnlySignals &&
            (hold_resolutions.none { it.signal == row.signal } || row.signal == ReadinessSignal.Pain)
    }
