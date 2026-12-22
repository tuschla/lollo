//! Mastery: the personal best or completed week worth naming on the card.

use crate::app::bests::best_view;
use crate::app::format::MIN_RATIO_BASE_KG;
use crate::app::model::{LoggedSet, Model};
use crate::app::reviews::split::FEEDBACK_FRESH_DAYS;
use crate::app::run_metrics::{RunFacts, spike_baseline_km};
use crate::app::set_index::NameFacts;
use crate::app::view_ctx::ViewCtx;
use crate::app::view_types::{BestKind, BestView, SessionPlanView, SessionStatus};
use crate::autoreg::E1RM_NOISE_FRAC;
use crate::{running, strength};

/// Look-back window of the estimated-max trend and the longest run.
const RECENT_DAYS: i64 = 90;

/// A concrete mastery experience worth naming (feedback-005; ADH-PRAISE-001).
#[derive(Debug, Clone, PartialEq)]
pub(in crate::app) enum MasteryKind {
    /// Estimated max beyond the ±5 % noise band over the prior 90-day best: a
    /// trend, and a new best only when it also beats every set before those 90
    /// days (`all_time`).
    MaxGain {
        exercise: String,
        all_time: bool,
        e1rm: f64,
        prior: f64,
        weight: f64,
        reps: u32,
        rpe: f64,
    },
    /// The day's strongest new best in another figure than the estimated max
    /// ([`crate::app::bests`]).
    Best(BestView),
    /// Longest run in 90 days, only within the 10 % single-run spike rule.
    LongestRun { km: f64, prior_km: f64 },
    /// Every planned training session of this week done.
    WeekComplete { sessions: u8 },
}

#[derive(Debug, Clone, PartialEq)]
pub(in crate::app) struct Mastery {
    pub(in crate::app) day: i64,
    pub(in crate::app) kind: MasteryKind,
}

/// The e1RM a set supports when it can estimate one reliably, by the same gate
/// the plan anchors use: not a hold, not a calisthenics rung on a calisthenics
/// profile, ≤10 effective reps, not an isolation lift (strength-006). `facts`
/// is what the set's name says ([`SetIndex::facts`]).
pub(in crate::app) fn pr_e1rm(s: &LoggedSet, facts: NameFacts, calis: bool) -> Option<f64> {
    if s.hold_sec.is_some() || s.weight_kg <= 0.0 || s.reps == 0 {
        return None;
    }
    if calis && facts.calis_tier.is_some() {
        return None;
    }
    if strength::effective_reps(s.reps, s.rpe) > strength::E1RM_RELIABLE_REP_CAP || facts.isolation
    {
        return None;
    }
    let e1 = strength::e1rm_epley_rpe(s.weight_kg, s.reps, s.rpe);
    (e1 > 0.0 && e1.is_finite()).then_some(e1)
}

/// Detect the strongest mastery experience on the latest logged day (within a
/// week of today), else a fully completed planned week. Priority: estimated-max
/// gain > another new best > longest run > completed week. A run that tripped the 10 % spike
/// rule is never praised (feedback-037).
pub(in crate::app) fn detect_mastery(cx: &ViewCtx, week: &[SessionPlanView]) -> Option<Mastery> {
    let (model, facts) = (cx.model, &cx.runs);
    let offset = model.today_utc_offset_sec;
    let so_far = model.up_to_today();
    let today = model.today_epoch_day;
    let dated = |t: i64| so_far.admits(t);
    // A run's day is the local day it STARTED ([`RunFacts::day`]), the day
    // plan completion credits and its card names.
    let run_day = |i: usize| dated(model.runs[i].observed_at).then(|| facts.day(i, offset));
    // A set's day is its session's, so a back-off set after midnight does not
    // open a day of its own.
    let set_day = |i: usize| cx.days.sets[i].filter(|_| dated(model.sets[i].observed_at));
    let latest = (0..model.sets.len())
        .filter_map(set_day)
        .chain((0..model.runs.len()).filter_map(run_day))
        .max();
    if let Some(day) = latest
        && today.is_none_or(|t| t.saturating_sub(day) <= FEEDBACK_FRESH_DAYS)
    {
        let in_prior =
            |i: usize| set_day(i).is_some_and(|d| d < day && d >= day.saturating_sub(RECENT_DAYS));
        // Positions of the latest day's sets in `model.sets`, chronological
        // (`observed_at`, then `entry_id`, the `lifts` order), so a tie between
        // two bests keeps the earlier set whatever the storage order.
        let mut day_sets: Vec<usize> = (0..model.sets.len())
            .filter(|&i| set_day(i) == Some(day))
            .collect();
        day_sets.sort_by_key(|&i| (model.sets[i].observed_at, model.sets[i].entry_id));
        let kind = max_gain(cx, &day_sets, &in_prior)
            .or_else(|| other_best(cx, &day_sets))
            .or_else(|| {
                let run_on = |i: usize| run_day(i) == Some(day);
                let run_prior = |i: usize| {
                    run_day(i).is_some_and(|d| d < day && d >= day.saturating_sub(RECENT_DAYS))
                };
                longest_run(model, facts, &run_on, &run_prior)
            });
        if let Some(kind) = kind {
            return Some(Mastery { day, kind });
        }
    }
    week_complete(week)
}

/// The day's biggest estimated-max gain: per exercise, the day's best against
/// the prior 90 days, beyond the noise band. `in_prior` takes a set index.
fn max_gain(
    cx: &ViewCtx,
    day_sets: &[usize],
    in_prior: &impl Fn(usize) -> bool,
) -> Option<MasteryKind> {
    let e1rm = |i: usize| pr_e1rm(&cx.model.sets[i], cx.set_index.facts(i), true);
    let mut best: Option<(f64, MasteryKind)> = None;
    for &i in day_sets {
        let s = &cx.model.sets[i];
        let Some(e1) = e1rm(i) else {
            continue;
        };
        let prior = cx
            .bests
            .chain(i)
            .iter()
            .filter(|&&p| in_prior(p))
            .filter_map(|&p| e1rm(p))
            .fold(0.0_f64, f64::max);
        // A prior under MIN_RATIO_BASE_KG is no prior best (a subnormal
        // corrupt-log weight would divide to "+inf%").
        if prior >= MIN_RATIO_BASE_KG && e1 > prior * (1.0 + E1RM_NOISE_FRAC) {
            let gain = e1 / prior - 1.0;
            if best.as_ref().is_none_or(|(g, _)| gain > *g) {
                best = Some((
                    gain,
                    MasteryKind::MaxGain {
                        exercise: s.exercise.clone(),
                        // An earlier set of the day may hold the best, with this
                        // one too little above it to be another.
                        all_time: day_sets.iter().any(|&j| {
                            cx.bests.same_exercise(i, j)
                                && cx
                                    .bests
                                    .get(j)
                                    .is_some_and(|b| b.kind == BestKind::EstimatedMax)
                        }),
                        e1rm: e1,
                        prior,
                        weight: s.weight_kg,
                        reps: s.reps,
                        rpe: s.rpe,
                    },
                ));
            }
        }
    }
    best.map(|(_, kind)| kind)
}

/// The day's strongest new best that is no estimated max: one of those inside
/// the noise band is on the set and in the session's summary, not the
/// takeaway.
fn other_best(cx: &ViewCtx, day_sets: &[usize]) -> Option<MasteryKind> {
    let sets = &cx.model.sets;
    let (i, best) = cx
        .bests
        .session(sets, day_sets)
        .into_iter()
        .find(|(_, b)| b.kind != BestKind::EstimatedMax)?;
    let weight_lb = cx.model.profile().is_some_and(|p| p.weight_lb);
    Some(MasteryKind::Best(best_view(&sets[i], &best, weight_lb)))
}

/// The day's run when it is the longest in 90 days, never a spike. `on_day`
/// and `in_prior` take a run index (a run is dated by its start).
fn longest_run(
    model: &Model,
    facts: &RunFacts,
    on_day: &impl Fn(usize) -> bool,
    in_prior: &impl Fn(usize) -> bool,
) -> Option<MasteryKind> {
    // Longest; a tie keeps the EARLIER run (`observed_at`, then `entry_id`),
    // independent of storage order (an Undo or amend moves a row to the tail).
    let (idx, r) = model
        .runs
        .iter()
        .enumerate()
        .filter(|(i, _)| on_day(*i))
        .max_by(|(a, ra), (b, rb)| {
            facts.km[*a]
                .total_cmp(&facts.km[*b])
                .then((rb.observed_at, rb.entry_id).cmp(&(ra.observed_at, ra.entry_id)))
        })?;
    let km = facts.km[idx];
    let prior_km = (0..model.runs.len())
        .filter(|&i| in_prior(i))
        .map(|i| facts.km[i])
        .fold(0.0_f64, f64::max);
    // The 30-day spike baseline excludes the run itself.
    let baseline = spike_baseline_km(&model.runs, &facts.km, r.observed_at, Some(idx));
    let within_spike_rule = baseline > 0.0 && km <= baseline * (1.0 + running::SPIKE_FRAC);
    (prior_km > 0.0 && km > prior_km && within_spike_rule)
        .then_some(MasteryKind::LongestRun { km, prior_km })
}

/// A fully completed planned week (every training day done).
fn week_complete(week: &[SessionPlanView]) -> Option<Mastery> {
    let training: Vec<&SessionPlanView> = week
        .iter()
        .filter(|s| !s.items.is_empty() && s.status != SessionStatus::Rest)
        .collect();
    if training.len() >= 2 && training.iter().all(|s| s.status == SessionStatus::Done) {
        let day = training.iter().map(|s| s.epoch_day).max().unwrap_or(0);
        return Some(Mastery {
            day,
            kind: MasteryKind::WeekComplete {
                sessions: training.len().min(u8::MAX as usize) as u8,
            },
        });
    }
    None
}
