//! The planned-vs-done consistency card, and the session disciplines the
//! plan credits swapped sessions by.

use crate::app::format::{monday_of, weekday_name};
use crate::app::guidance::{push_guidance, push_guidance_basis};
use crate::app::logged_days::{LoggedDays, PlanWeekRecord};
use crate::app::model::Model;
use crate::app::plan_views::week_moves::MISSED_SESSION_COSTS_LITTLE;
use crate::app::view_types::{
    ConsistencyView, ConsistencyWeekView, GuidanceView, SessionPlanView, SessionStatus,
};
use crate::evidence::{ClaimId, claims};
use crate::individualization::FRESH_START_WEEKS;
use crate::profile::PlanProfile;
use crate::running::GoalDistance;
use crate::schema::{Recommended, SessionType};

/// The finished plan weeks the consistency card shows and averages over.
const RECENT_WEEKS: usize = 8;

/// What a session trains, for crediting swapped sessions: logged sets
/// (lifting or calisthenics) or a run. Indexes the per-discipline tables.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(in crate::app) enum Discipline {
    Sets = 0,
    Run = 1,
}

pub(super) fn discipline(t: SessionType) -> Option<Discipline> {
    match t {
        SessionType::Lift(_) => Some(Discipline::Sets),
        SessionType::Run(_) => Some(Discipline::Run),
        SessionType::Rest => None,
    }
}

/// How far (days) a same-discipline session logged on another day of the week
/// may sit from a planned one and still be credited to it, and how far a
/// "Missed …" nudge looks for one before nagging. Kept inside the plan week,
/// the reschedule window (ADH-RESCHED-001).
pub(super) const CREDIT_WINDOW_DAYS: usize = 2;

/// Planned-vs-done feedback for the active plan: this week's done/planned off
/// the week strip, the last [`RECENT_WEEKS`] finished plan weeks, and neutral
/// notes (ADH-SELFMON-001, ADH-PROGRESS-001, ADH-MISSED-001, ADH-RESCHED-001,
/// REENTRY-001). No streaks or loss framing (ADH-GAMIFY-001). `hold`: a safety
/// hold is active, so no make-up nudge (HARD RULE 3).
pub(in crate::app) fn build_consistency(
    model: &Model,
    days: &LoggedDays,
    week: &[SessionPlanView],
    hold: bool,
) -> Option<ConsistencyView> {
    let req = model.plan_request?;
    let profile = model.profile()?;
    let start = req.start_epoch_day;
    let today = model.today_or_plan_start()?;
    let monday = monday_of(today);
    let through = days.plan_weeks(model)?.before(monday.saturating_add(7));
    let records = &through[..through.partition_point(|r| r.monday < monday)];
    let pp = PlanProfile::new(profile);
    let planned_rows: Vec<&SessionPlanView> = week
        .iter()
        .filter(|s| s.session_type != SessionType::Rest && s.epoch_day >= start)
        .collect();
    let this_week_planned = planned_rows.len();
    let this_week_done = sessions_done(days, &planned_rows, monday.max(start), today);
    let recent = &records[records.len().saturating_sub(RECENT_WEEKS)..];
    let (done_sum, planned_sum) = recent
        .iter()
        .filter(|r| r.scored())
        .fold((0usize, 0usize), |(d, p), r| {
            (d + r.done.total(), p + r.planned.total())
        });
    let share_pct = (planned_sum > 0).then(|| ((100 * done_sum) / planned_sum).min(100) as u8);
    let last = records.last().filter(|r| r.scored());
    // A plan that starts over does not repeat the week before the break.
    let restart = restart_note(&pp, through);
    let repeat = last.filter(|_| restart.is_none()).and_then(repeat_note);
    let repeating_week = repeat.is_some();

    let mut notes: Vec<GuidanceView> = Vec::new();
    let selfmon = Recommended::new((), claims::ADH_SELFMON_001);
    let summary = if this_week_planned > 0 && this_week_done >= this_week_planned {
        format!("All {this_week_planned} planned sessions done this week.")
    } else {
        format!("{this_week_done} of {this_week_planned} planned sessions done this week.")
    };
    push_guidance(&mut notes, "Consistency", summary, &selfmon);

    if let Some(summary) = repeat {
        let prog = Recommended::new((), claims::ADH_PROGRESS_001);
        push_guidance(&mut notes, "Consistency", summary, &prog);
    }
    let idle_week = last.is_some_and(|r| r.done.total() == 0 && r.planned.total() > 0);
    if restart.is_none()
        && idle_week
        && profile.weeks_off.is_none_or(|w| w <= 0.0)
        && let Some(lighter) = restarts_lighter(&pp)
    {
        let re = Recommended::new((), claims::REENTRY_001);
        push_guidance(
            &mut notes,
            "Consistency",
            format!(
                "No sessions last week. If you were away a week or more, enter the break in your profile so {lighter} restarts lighter."
            ),
            &re,
        );
    }

    if !hold {
        push_missed_session_note(&mut notes, days, week, start, today);
    }
    // Last, because the week card shows the last line without being opened.
    if let Some((summary, claim)) = restart {
        let re = Recommended::new((), claim);
        push_guidance(&mut notes, "Consistency", summary, &re);
    }

    Some(ConsistencyView {
        this_week_done: this_week_done.min(u8::MAX as usize) as u8,
        this_week_planned: this_week_planned.min(u8::MAX as usize) as u8,
        weeks: recent
            .iter()
            .map(|r| ConsistencyWeekView {
                week_monday_epoch_day: r.monday,
                done: r.done.total().min(u8::MAX as usize) as u8,
                planned: r.planned.total().min(u8::MAX as usize) as u8,
            })
            .collect(),
        share_pct,
        repeating_week,
        notes,
    })
}

/// Why the plan, or its Couch to 5K, is back at week 1, and the claim behind it
/// (Table 3.4b, past [`FRESH_START_WEEKS`] weeks off). `weeks` ends with this
/// week. The line stays until a week with training follows the restart.
fn restart_note(pp: &PlanProfile, weeks: &[PlanWeekRecord]) -> Option<(String, ClaimId)> {
    let (this_week, before) = weeks.split_last()?;
    let shows = |restarted: fn(&PlanWeekRecord) -> bool, idle: fn(&PlanWeekRecord) -> bool| {
        restarted(this_week)
            || before
                .iter()
                .rposition(restarted)
                .is_some_and(|at| before[at..].iter().all(idle))
    };
    let c25k = pp.runs() && pp.profile().goal_distance == GoalDistance::C25k;
    let plan = pp.lifts() && shows(|r| r.plan_restarted, |r| r.done.total() == 0);
    let programme = c25k && shows(|r| r.c25k_restarted, |r| r.done.run_days == 0);
    let (without, what, claim) = match (plan, programme) {
        (true, true) => ("training", "the plan starts", claims::REENTRY_001),
        (false, true) => ("running", "Couch to 5K starts", claims::RUN_REENTRY_001),
        // The runs keep their weeks: Couch to 5K moves by its runs alone, a race
        // date places the others, and someone who kept running keeps the spacing
        // of the recovery weeks.
        (true, false) if c25k || this_week.week.runs != this_week.week.block => (
            "strength training",
            "your lifting starts",
            claims::REENTRY_001,
        ),
        (true, false) => ("strength training", "the plan starts", claims::REENTRY_001),
        (false, false) => return None,
    };
    Some((
        format!(
            "After more than {FRESH_START_WEEKS} weeks without {without}, {what} again at week 1."
        ),
        claim,
    ))
}

/// What a break entered in the profile makes lighter. Couch to 5K carries on at
/// the week it had reached unless the break is long enough to start it over
/// ([`restart_note`]).
fn restarts_lighter(pp: &PlanProfile) -> Option<&'static str> {
    if pp.is_c25k_alone() {
        None
    } else if pp.runs() && pp.profile().goal_distance == GoalDistance::C25k {
        Some("your lifting")
    } else {
        Some("the plan")
    }
}

/// The planned sessions of the week done so far, counted as its record will
/// count them once it is over ([`PlanWeekRecord::done`]): a day before today
/// with work of a planned kind is one session of that kind, so the figure does
/// not change when Monday comes. Today's session counts once it is done.
fn sessions_done(days: &LoggedDays, planned: &[&SessionPlanView], from: i64, today: i64) -> usize {
    [Discipline::Sets, Discipline::Run]
        .into_iter()
        .map(|kind| {
            let logged = &days.by_discipline[kind as usize];
            let rows = || {
                planned
                    .iter()
                    .filter(|s| discipline(s.session_type) == Some(kind))
            };
            let before = logged.iter().filter(|d| (from..today).contains(*d)).count();
            let today_done = logged.contains(&today)
                && rows().any(|s| {
                    s.status.is_done() && s.credited_from_epoch_day.unwrap_or(s.epoch_day) == today
                });
            (before + usize::from(today_done)).min(rows().count())
        })
        .sum()
}

/// What last week `r` leaves to repeat, `None` when the plan moved on. A lifter
/// on Couch to 5K has two counts, so the note names the one that stands still.
fn repeat_note(r: &PlanWeekRecord) -> Option<String> {
    let (what, done, planned, unit) = match (r.advanced, r.c25k) {
        (true, Some(false)) => (
            "Couch to 5K week",
            r.done.run_days,
            r.planned.run_days,
            "runs",
        ),
        (true, _) => return None,
        (false, Some(true)) => (
            "lifting week",
            r.done.total(),
            r.planned.total(),
            "sessions",
        ),
        (false, _) => ("plan week", r.done.total(), r.planned.total(), "sessions"),
    };
    Some(format!(
        "Repeating this {what}: last week had {done} of {planned} {unit}."
    ))
}

/// A missed session this week: make it up on a later free day only if the
/// spacing allows, never double up (ADH-MISSED-001 / ADH-RESCHED-001). No
/// note when the same kind of session was logged within the credit window
/// (the work was done, just not that day).
fn push_missed_session_note(
    notes: &mut Vec<GuidanceView>,
    days: &LoggedDays,
    week: &[SessionPlanView],
    start: i64,
    today: i64,
) {
    let logged = &days.by_discipline;
    let logged_nearby = |s: &SessionPlanView| {
        let w = CREDIT_WINDOW_DAYS as i64;
        let from = s.epoch_day.saturating_sub(w).max(start);
        let to = s.epoch_day.saturating_add(w);
        from <= to
            && discipline(s.session_type)
                .is_some_and(|k| logged[k as usize].range(from..=to).next().is_some())
    };
    let Some(missed) = week
        .iter()
        .find(|s| s.status == SessionStatus::Missed && !logged_nearby(s))
    else {
        return;
    };
    let day = weekday_name(missed.epoch_day);
    // Lower-case the session name's first letter mid-sentence ("Monday's
    // easy run"), keeping any acronym inside it.
    let mut chars = missed.title.chars();
    let title: String = chars
        .next()
        .map(|c| c.to_lowercase().chain(chars).collect())
        .unwrap_or_default();
    let never_double =
        format!("Don't do two sessions on one day to catch up. {MISSED_SESSION_COSTS_LITTLE}");
    match missed.move_targets.first() {
        Some(&t) => {
            let rs = Recommended::new((), claims::ADH_RESCHED_001);
            let (to, basis_day) = if t == today {
                ("today", "Today")
            } else {
                (weekday_name(t), weekday_name(t))
            };
            push_guidance_basis(
                notes,
                "Consistency",
                format!("Missed {day}'s {title}. Move it to {to}, or carry on with the plan."),
                Some(format!(
                    "{basis_day} still leaves a rest day before your next hard session. {never_double}"
                )),
                &rs,
            );
        }
        None => {
            let ms = Recommended::new((), claims::ADH_MISSED_001);
            push_guidance_basis(
                notes,
                "Consistency",
                format!("Missed {day}'s {title}. Carry on with the plan."),
                Some(never_double),
                &ms,
            );
        }
    }
}
