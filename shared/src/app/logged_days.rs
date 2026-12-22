//! Per-view dated-day facts: the session day every logged set and run counts
//! on, and the plan weeks those days complete (the plan's block position and
//! its planned lifting deload days).

use crate::app::format::monday_of;
use crate::app::model::{LoggedRun, LoggedSet, Model, profile_for_day};
use crate::app::plan_views::Discipline;
use crate::app::run_metrics::RunFacts;
use crate::day::{DAY_SEC, is_undated};
use crate::profile::{PlanProfile, Profile, WeekShape};
use crate::running::GoalDistance;
use std::borrow::Cow;

/// A set logged before this local time of day (04:00) may still belong to the
/// previous evening's session.
const SESSION_CHAIN_CUTOFF_SEC: i64 = 4 * 3_600;
/// The longest gap (3 h) after the previous set at which such an early set
/// still chains to that set's session day, and between two sets of one session.
pub(super) const SESSION_CHAIN_GAP_SEC: i64 = 3 * 3_600;

/// The session day of an entry stamped `at`: that of `prev`, the `(stamp,
/// session day)` logged before it, when the entry falls before
/// [`SESSION_CHAIN_CUTOFF_SEC`] and within [`SESSION_CHAIN_GAP_SEC`] of it, else
/// its local day.
pub(super) fn session_day(at: i64, offset: i64, prev: Option<(i64, i64)>) -> i64 {
    let local = at.saturating_add(offset);
    match prev {
        Some((prev_at, day))
            if local.rem_euclid(DAY_SEC) < SESSION_CHAIN_CUTOFF_SEC
                && at.saturating_sub(prev_at) <= SESSION_CHAIN_GAP_SEC =>
        {
            day
        }
        _ => local.div_euclid(DAY_SEC),
    }
}

/// Session-day attribution for every logged set, aligned to `sets` by
/// index: `None` for an undated legacy row ([`is_undated`], which never
/// counts toward a day), else its [`session_day`]. Sets are walked in
/// `observed_at` order and chain transitively, so a late session that crosses
/// midnight scores as ONE day.
/// The single attribution pass every `view()` shares: the completion counts and
/// the per-day plan-snapshot cutoff both read it, so no rescan per rendered day.
pub(super) fn attribute_session_days(sets: &[LoggedSet], offset: i64) -> Vec<Option<i64>> {
    let mut order: Vec<usize> = (0..sets.len())
        .filter(|&i| !is_undated(sets[i].observed_at))
        .collect();
    order.sort_by_key(|&i| sets[i].observed_at);
    let mut out = vec![None; sets.len()];
    let mut prev: Option<(i64, i64)> = None; // (observed_at, session_day)
    for &i in &order {
        let oa = sets[i].observed_at;
        let sd = session_day(oa, offset, prev);
        out[i] = Some(sd);
        prev = Some((oa, sd));
    }
    out
}

/// Per-run session day, aligned to `runs` by index: the local day of the run's
/// START, [`RunFacts::day`], the one day every view and coaching bucket uses.
/// `None` for an
/// undated legacy run ([`is_undated`]), which never counts.
fn attribute_run_days(runs: &[LoggedRun], facts: &RunFacts, offset: i64) -> Vec<Option<i64>> {
    runs.iter()
        .enumerate()
        .map(|(i, r)| (!is_undated(r.observed_at)).then(|| facts.day(i, offset)))
        .collect()
}

/// Every logged set's and run's session day plus the distinct local days with
/// lifting and with running, computed once per `view()` and shared by the
/// completion counts, the per-day snapshot cutoff and the plan-week records.
pub(in crate::app) struct LoggedDays {
    /// Per-set session day, aligned to `model.sets`.
    pub(in crate::app) sets: Vec<Option<i64>>,
    /// Per-run session day (its start day), aligned to `model.runs`.
    pub(super) runs: Vec<Option<i64>>,
    /// Distinct days with lifting / running, indexed by `consistency::Discipline`.
    pub(super) by_discipline: [std::collections::BTreeSet<i64>; 2],
    /// Distinct days with any logged training.
    pub(super) active: std::collections::BTreeSet<i64>,
    /// The view's plan-week records through today's week, built on first use
    /// ([`LoggedDays::plan_weeks`]).
    plan_weeks: std::cell::OnceCell<Option<PlanWeeks>>,
}

impl LoggedDays {
    pub(in crate::app) fn new(model: &Model, facts: &RunFacts) -> Self {
        let offset = model.today_utc_offset_sec;
        let sets = attribute_session_days(&model.sets, offset);
        let runs = attribute_run_days(&model.runs, facts, offset);
        let by_discipline: [std::collections::BTreeSet<i64>; 2] = [
            sets.iter().flatten().copied().collect(),
            runs.iter().flatten().copied().collect(),
        ];
        let active = by_discipline[0].union(&by_discipline[1]).copied().collect();
        Self {
            sets,
            runs,
            by_discipline,
            active,
            plan_weeks: std::cell::OnceCell::new(),
        }
    }

    /// Per-run session day (the day the run STARTED), aligned to `model.runs`;
    /// `None` for an undated run.
    pub(in crate::app) fn run_days(&self) -> &[Option<i64>] {
        &self.runs
    }

    /// The view's plan-week records through today's week
    /// ([`build_plan_weeks`]), built on first use and shared by every reader.
    pub(super) fn plan_weeks(&self, model: &Model) -> Option<&PlanWeeks> {
        self.plan_weeks
            .get_or_init(|| build_plan_weeks(model, self))
            .as_ref()
    }
}

/// ADH-PROGRESS-001: a plan week advances the plan once at least this share of
/// its planned sessions was done (`done / planned >= NUM / DEN`, two-thirds;
/// for Couch-to-5K that is 2 of 3 runs). Kept as a ratio so the test stays in
/// integers.
const WEEK_ADVANCE_SHARE: (usize, usize) = (2, 3);

/// The plan's block position (0-based) for the week whose Monday is
/// `week_monday`: the number of EARLIER plan weeks that were completed. The
/// plan moves forward by completed work, not the calendar: a week with fewer
/// than [`WEEK_ADVANCE_SHARE`] of its planned sessions done is repeated,
/// without penalty (ADH-PROGRESS-001). A partial first week (the plan started
/// mid-week) and a planned lighter week ([`crate::plan::lighter_week`]) always
/// count; a week a health answer held throughout never does. `None` without a plan request + profile. This is
/// the SAME index `build_plan_views` periodizes on, exposed so the weekly
/// report can align a logged week to the plan and tell whether it was the
/// planned recovery week.
pub(in crate::app) fn plan_week_index(
    model: &Model,
    days: &LoggedDays,
    week_monday: i64,
) -> Option<u32> {
    after_weeks_before(model, days, week_monday, PlanWeekRecord::next_index)
}

/// The Couch to 5K programme weeks finished before the week of `week_monday`
/// (0 without a plan): the weeks that had enough of the programme's runs.
pub(in crate::app) fn c25k_weeks_done(model: &Model, days: &LoggedDays, week_monday: i64) -> u32 {
    after_weeks_before(model, days, week_monday, PlanWeekRecord::next_c25k_weeks).unwrap_or(0)
}

/// `count` of the last plan week before `week_monday` (0 before the first);
/// `None` without a plan request + profile.
fn after_weeks_before(
    model: &Model,
    days: &LoggedDays,
    week_monday: i64,
    count: impl Fn(&PlanWeekRecord) -> u32,
) -> Option<u32> {
    let start = model.plan_request?.start_epoch_day;
    let weeks = days.plan_weeks(model)?;
    if week_monday <= weeks.through_monday {
        return Some(weeks.before(week_monday).last().map_or(0, count));
    }
    let records = plan_week_records(model, days, model.profile()?, start, week_monday);
    Some(records.last().map_or(0, count))
}

/// How far back plan weeks are scored (20 years): bounds the per-view work
/// for a corrupt far-future `today`.
const MAX_TRACKED_WEEKS: i64 = 1_040;

/// One finished plan week: planned vs done, and whether it moved the plan on.
pub(super) struct PlanWeekRecord {
    pub(super) monday: i64,
    /// The plan's block position that week: the earlier weeks that advanced it.
    pub(super) index: u32,
    /// The Couch to 5K weeks finished before this one.
    pub(super) c25k_weeks: u32,
    pub(super) done: WeekShape,
    pub(super) planned: WeekShape,
    /// The plan started mid-way through this week.
    pub(super) partial: bool,
    /// A health answer withheld the plan on at least one of its days.
    pub(super) held: bool,
    pub(super) advanced: bool,
    /// For a Couch to 5K week, whether enough of its runs were done to move
    /// the programme on.
    pub(super) c25k: Option<bool>,
}

impl PlanWeekRecord {
    /// The block position after this week.
    fn next_index(&self) -> u32 {
        self.index.saturating_add(u32::from(self.advanced))
    }

    /// The Couch to 5K weeks finished after this week, which every reader of the
    /// programme's position counts from. A break takes none of them back yet:
    /// Table 3.4b (08-individualization-safety.md) names no programme week to
    /// return to. Once that is decided, the step back belongs here.
    pub(super) fn next_c25k_weeks(&self) -> u32 {
        self.c25k_weeks
            .saturating_add(u32::from(self.c25k == Some(true)))
    }

    /// Whether the week counts toward planned-vs-done: a partial first week
    /// does not, nor does a week a health hold cut short.
    pub(super) fn scored(&self) -> bool {
        let planned = self.planned.total();
        planned > 0 && !self.partial && !(self.held && self.done.total() < planned)
    }
}

/// A view's plan-week records: every week of the active plan before
/// `through_monday` (next week's Monday, so this week's own record is the
/// last; none without a plan), and the planned lifting deload days.
pub(super) struct PlanWeeks {
    through_monday: i64,
    records: Vec<PlanWeekRecord>,
    /// Local days (ascending) that were planned lifting deload days
    /// ([`lift_deload_days`]).
    lift_deloads: Vec<i64>,
}

impl PlanWeeks {
    /// The records of the weeks before `week_monday` (at most
    /// `through_monday`).
    pub(super) fn before(&self, week_monday: i64) -> &[PlanWeekRecord] {
        &self.records[..self.records.partition_point(|r| r.monday < week_monday)]
    }
}

/// The local days, through this week, that were planned lifting deload days.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub(in crate::app) struct DeloadDays<'a>(pub(in crate::app) &'a [i64]);

impl DeloadDays<'_> {
    pub(in crate::app) fn contains(&self, day: i64) -> bool {
        self.0.binary_search(&day).is_ok()
    }
}

/// The planned lifting deload days through this week, of the active plan and
/// of every earlier one up to the day it was removed (`Model::past_plans`): a
/// day is one when its plan week is a deload ([`crate::plan::lift_deload_week`])
/// under the profile in force that day. The e1RM anchors, the last working
/// sets and the e1RM-decline gate skip their sets.
pub(in crate::app) fn lift_deload_days<'d>(model: &Model, days: &'d LoggedDays) -> DeloadDays<'d> {
    DeloadDays(
        days.plan_weeks(model)
            .map_or(&[], |w| w.lift_deloads.as_slice()),
    )
}

/// The view's [`PlanWeeks`] on `days` (built once per view by
/// [`LoggedDays::plan_weeks`]): the plan-week index of this and next week, the
/// consistency card, the readiness high-load check, the weekly report and the
/// deload days all read it.
pub(super) fn build_plan_weeks(model: &Model, days: &LoggedDays) -> Option<PlanWeeks> {
    let profile = model.profile()?;
    let active = model.plan_request.map(|r| r.start_epoch_day);
    let today = model
        .today_or_plan_start()
        .or_else(|| model.past_plans.last().map(|&(_, end)| end))?;
    let through_monday = monday_of(today).saturating_add(7);
    let records = active.map_or_else(Vec::new, |start| {
        plan_week_records(model, days, profile, start, through_monday)
    });
    let mut lift_deloads = Vec::new();
    for &(start, end) in &model.past_plans {
        let last_monday = monday_of(end).saturating_add(7).min(through_monday);
        let weeks = plan_week_records(model, days, profile, start, last_monday);
        push_deload_days(model, profile, &weeks, start..=end, &mut lift_deloads);
    }
    if let Some(start) = active {
        push_deload_days(model, profile, &records, start..=today, &mut lift_deloads);
    }
    lift_deloads.sort_unstable();
    lift_deloads.dedup();
    Some(PlanWeeks {
        through_monday,
        records,
        lift_deloads,
    })
}

/// The days in `span` of `weeks` (one plan's) that are a lifting deload under
/// the profile in force that day, so a mid-week profile edit counts from the
/// day it applies, as the plan prescribes each day.
fn push_deload_days(
    model: &Model,
    profile: &Profile,
    weeks: &[PlanWeekRecord],
    span: std::ops::RangeInclusive<i64>,
    out: &mut Vec<i64>,
) {
    for r in weeks {
        for day in (r.monday..r.monday.saturating_add(7)).filter(|d| span.contains(d)) {
            let p = profile_for_day(model, day);
            let pp = PlanProfile::new(p.as_deref().unwrap_or(profile));
            if crate::plan::lift_deload_week(&pp, r.index, r.monday) {
                out.push(day);
            }
        }
    }
}

/// Every finished week of the plan starting `start`, up to, not including,
/// the week of `week_monday`. "Planned" is the week as laid out
/// ([`crate::plan::planned_week`]) for the profile in force on its first day
/// without a health hold (else `profile`); "done" counts the days with lifting
/// and the days with a run, each capped at its planned number, so a lift and a
/// run on one day are two sessions and extra work of one kind never stands in
/// for the other.
fn plan_week_records(
    model: &Model,
    days: &LoggedDays,
    profile: &Profile,
    start: i64,
    week_monday: i64,
) -> Vec<PlanWeekRecord> {
    let start_monday = monday_of(start);
    let weeks = week_monday
        .saturating_sub(start_monday)
        .div_euclid(7)
        .clamp(0, MAX_TRACKED_WEEKS);
    let mut index = 0u32;
    let mut c25k_weeks = 0u32;
    (0..weeks)
        .map(|w| {
            let monday = start_monday.saturating_add(w * 7);
            let (day_profile, held) = week_profile(model, profile, monday);
            let pp = PlanProfile::new(&day_profile);
            let planned = crate::plan::planned_week(&pp, index, monday, start);
            let trained = |k: Discipline| {
                days.by_discipline[k as usize]
                    .range(monday.max(start)..monday.saturating_add(7))
                    .count()
            };
            let done = WeekShape {
                lift_days: trained(Discipline::Sets).min(planned.lift_days),
                run_days: trained(Discipline::Run).min(planned.run_days),
            };
            let partial = monday < start;
            let advanced = pp.withheld().is_none()
                && (partial
                    || crate::plan::lighter_week(&pp, index, monday)
                    || enough_done(done.total(), planned.total()));
            // Every Couch to 5K week needs two of its three runs, the partial
            // first one included (12-adherence.md:43).
            let c25k = (pp.withheld().is_none()
                && pp.runs()
                && day_profile.goal_distance == GoalDistance::C25k)
                .then(|| enough_done(done.run_days, pp.shape().run_days));
            let r = PlanWeekRecord {
                monday,
                index,
                c25k_weeks,
                done,
                planned,
                partial,
                held,
                advanced,
                c25k,
            };
            index = r.next_index();
            c25k_weeks = r.next_c25k_weeks();
            r
        })
        .collect()
}

/// Whether `done` of `planned` sessions finish a plan week
/// ([`WEEK_ADVANCE_SHARE`]).
fn enough_done(done: usize, planned: usize) -> bool {
    let (num, den) = WEEK_ADVANCE_SHARE;
    done * den >= planned * num
}

/// The profile the week starting `monday` is judged with, and whether a health
/// answer withheld the plan on any of its days: the profile in force on the
/// first day without such a hold, so one held day does not decide the week, or
/// Monday's when every day was held.
fn week_profile<'m>(
    model: &'m Model,
    profile: &'m Profile,
    monday: i64,
) -> (Cow<'m, Profile>, bool) {
    let on =
        |d: i64| profile_for_day(model, monday.saturating_add(d)).unwrap_or(Cow::Borrowed(profile));
    let mut held = false;
    let mut open = None;
    for d in 0..7 {
        let p = on(d);
        if p.health.any_gate() {
            held = true;
        } else if open.is_none() {
            open = Some(p);
        }
    }
    (open.unwrap_or_else(|| on(0)), held)
}
