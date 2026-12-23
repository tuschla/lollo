//! New bests: the one definition every surface reads. A best is a set that
//! beats every earlier set of the same exercise, whenever that was; a gain
//! over the last 90 days beyond the noise band is a trend, which
//! `reviews::mastery` names in other words.
//!
//! What a set can beat depends on what it measures:
//! - an estimated max, where one is reliable (strength-006: at most 10
//!   effective reps, no isolation lift, no hold) and the load is the whole
//!   load (CAL-E1RM-001: never the added weight of a calisthenics variant);
//! - else the heaviest weight, for at least the reps (or seconds) of the
//!   heaviest set before it;
//! - else the most reps, or the longest hold, at that weight or heavier, once
//!   the weight has been lifted before;
//! - on a calisthenics ladder, the hardest variant done for at least its band
//!   floor (CAL-PLACE-001).
//!
//! The first set of an exercise beats nothing, and a set far under the
//! exercise's best estimate is a warm-up, not a best.

use std::collections::HashMap;
use std::rc::Rc;

use crate::app::format::{
    MIN_RATIO_BASE_KG, fmt_reps, fmt_rounded, fmt_weight, fmt_weight_num, round_tenths,
    weight_suffix,
};
use crate::app::model::LoggedSet;
use crate::app::reviews::{pr_e1rm, reserve};
use crate::app::set_index::{NameFacts, SetIndex};
use crate::app::view_types::{BestKind, BestView, FigureView};
use crate::calisthenics;
use crate::memo::{MemoId, memoized};
use crate::schema::LadderId;
use crate::strength;

/// The smallest weight gain that is a best, kg: half a pound, the finest step
/// a pounds profile shows, so no best reads as a gain of zero.
pub(super) const MIN_GAIN_KG: f64 = 0.25;

/// Two loads this close are one weight (float noise of a pounds conversion).
const SAME_WEIGHT_KG: f64 = 0.01;

/// What a set beat.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(super) struct Best {
    pub(super) kind: BestKind,
    /// The new and the old figure: kg, reps, seconds, or a ladder rung.
    pub(super) value: f64,
    pub(super) prior: f64,
    /// When the old best was set, unix seconds; 0 when undated.
    pub(super) prior_at: i64,
}

/// The bests of a set history.
pub(super) struct SetBests {
    /// Per set, aligned to `model.sets`.
    of: Vec<Option<Best>>,
    /// Per set, the exercise it is compared within.
    chain_of: Vec<u32>,
    /// Per chain, its sets' positions in `model.sets`, chronological.
    chains: Vec<Vec<usize>>,
}

/// What two sets must share to be compared: a calisthenics ladder, whose
/// variants are ordered, or an exercise name (`names::exercise_key`: a dumbbell
/// press never competes with a barbell press).
#[derive(PartialEq, Eq, Hash)]
enum ChainKey {
    Ladder(LadderId),
    Name(String),
}

/// The best amount (reps or seconds) logged at one variant and weight.
struct Mark {
    rung: u8,
    kg: f64,
    amount: u32,
    at: i64,
}

/// One chain's records while its sets are walked in time order.
#[derive(Default)]
struct Records {
    /// Best reliable estimated max, kg.
    e1rm: Option<(f64, i64)>,
    /// Best estimate of any loaded set, reliable or not: what a warm-up is
    /// told by.
    strongest_kg: f64,
    /// The hardest variant done for its band floor.
    hardest: Option<(u8, i64)>,
    reps: Vec<Mark>,
    holds: Vec<Mark>,
}

impl Records {
    /// The best `s` sets over the records so far, which it then joins.
    fn take(
        &mut self,
        s: &LoggedSet,
        rung: Option<u8>,
        floor_met: bool,
        e1rm: Option<f64>,
    ) -> Option<Best> {
        let at = s.observed_at;
        let amount = s.hold_sec.map_or(s.reps, u32::from);
        if amount == 0 {
            return None;
        }
        let harder = self.harder_variant(rung.filter(|_| floor_met), at);
        let max = self.higher_max(e1rm, at);
        let rung = rung.unwrap_or(0);
        let estimate = if s.hold_sec.is_none() {
            strength::e1rm_epley_rpe(s.weight_kg, s.reps, s.rpe)
        } else {
            0.0
        };
        let warm_up = estimate < work_share() * self.strongest_kg
            || self.hardest.is_some_and(|(h, _)| rung < h);
        self.strongest_kg = self.strongest_kg.max(estimate);
        let (marks, more) = if s.hold_sec.is_some() {
            (&mut self.holds, BestKind::Hold)
        } else {
            (&mut self.reps, BestKind::Reps)
        };
        let beaten = (!warm_up)
            .then(|| {
                heavier(marks, rung, s.weight_kg, amount)
                    .filter(|_| e1rm.is_none())
                    .or_else(|| longer(marks, rung, s.weight_kg, amount, more))
            })
            .flatten();
        mark(marks, rung, s.weight_kg, amount, at);
        harder.or(max).or(beaten)
    }

    fn harder_variant(&mut self, rung: Option<u8>, at: i64) -> Option<Best> {
        let r = rung?;
        match self.hardest {
            Some((h, _)) if r <= h => None,
            prior => {
                self.hardest = Some((r, at));
                prior.map(|(h, prior_at)| Best {
                    kind: BestKind::Variant,
                    value: f64::from(r),
                    prior: f64::from(h),
                    prior_at,
                })
            }
        }
    }

    fn higher_max(&mut self, e1rm: Option<f64>, at: i64) -> Option<Best> {
        let value = round_tenths(e1rm?);
        match self.e1rm {
            Some((best, _)) if value < best + MIN_GAIN_KG => None,
            prior => {
                self.e1rm = Some((value, at));
                // A base under MIN_RATIO_BASE_KG (a corrupt log's subnormal
                // weight) is no earlier best.
                prior
                    .filter(|(p, _)| *p >= MIN_RATIO_BASE_KG)
                    .map(|(prior, prior_at)| Best {
                        kind: BestKind::EstimatedMax,
                        value,
                        prior,
                        prior_at,
                    })
            }
        }
    }
}

/// The share of the exercise's best estimate a set must reach to be work and
/// not a warm-up: the deepest back-off drop (STR-BACKOFF-001), the lift audit's
/// line between the two.
fn work_share() -> f64 {
    1.0 - strength::rpe_anchored_back_off().value.drop_frac.1
}

/// A heavier weight than any before it at this variant, for at least the amount
/// done at the heaviest one.
fn heavier(marks: &[Mark], rung: u8, kg: f64, amount: u32) -> Option<Best> {
    let top = marks
        .iter()
        .filter(|m| m.rung == rung)
        .max_by(|a, b| a.kg.total_cmp(&b.kg))?;
    (kg >= top.kg + MIN_GAIN_KG && amount >= top.amount).then_some(Best {
        kind: BestKind::Weight,
        value: kg,
        prior: top.kg,
        prior_at: top.at,
    })
}

/// More reps (or seconds) than at this variant and weight or harder and
/// heavier ones, the weight having been lifted before.
fn longer(marks: &[Mark], rung: u8, kg: f64, amount: u32, kind: BestKind) -> Option<Best> {
    let same = |m: &&Mark| m.rung == rung && (m.kg - kg).abs() <= SAME_WEIGHT_KG;
    marks.iter().find(same)?;
    let top = marks
        .iter()
        .filter(|m| m.rung > rung || (m.rung == rung && m.kg >= kg - SAME_WEIGHT_KG))
        .max_by(|a, b| a.amount.cmp(&b.amount).then(b.at.cmp(&a.at)))?;
    (amount > top.amount).then_some(Best {
        kind,
        value: f64::from(amount),
        prior: f64::from(top.amount),
        prior_at: top.at,
    })
}

fn mark(marks: &mut Vec<Mark>, rung: u8, kg: f64, amount: u32, at: i64) {
    match marks
        .iter_mut()
        .find(|m| m.rung == rung && (m.kg - kg).abs() <= SAME_WEIGHT_KG)
    {
        Some(m) if amount > m.amount => (m.amount, m.at) = (amount, at),
        Some(_) => {}
        None => marks.push(Mark {
            rung,
            kg,
            amount,
            at,
        }),
    }
}

/// The [`SetBests`] of `sets`, whose fingerprint is `sets_fp`, memoized
/// ([`MemoId::SetBests`]).
pub(super) fn set_bests(sets: &[LoggedSet], index: &SetIndex, sets_fp: u64) -> Rc<SetBests> {
    memoized(MemoId::SetBests, &sets_fp, || {
        Rc::new(SetBests::new(sets, index))
    })
}

/// The key of the record a set of `name` counts to: the names of one
/// calisthenics variant ("Plank", "Front plank") share its name's key, any other
/// name keys as `names::exercise_key`. Two sets of one chain are figures of the
/// same exercise when these are equal.
pub(super) fn record_key(name: &str, facts: NameFacts) -> String {
    crate::names::exercise_key(
        facts
            .calis_tier
            .and_then(|(l, r)| calisthenics::tier(l, r))
            .map_or(name, |t| t.name),
    )
}

impl SetBests {
    fn new(sets: &[LoggedSet], index: &SetIndex) -> Self {
        let mut ids: HashMap<ChainKey, u32> = HashMap::new();
        // Each distinct name keys its chain once.
        let mut by_name: HashMap<&str, u32> = HashMap::new();
        let chain_of: Vec<u32> = sets
            .iter()
            .enumerate()
            .map(|(i, s)| {
                *by_name.entry(s.exercise.as_str()).or_insert_with(|| {
                    let key = index.facts(i).calis_tier.map_or_else(
                        || ChainKey::Name(crate::names::exercise_key(&s.exercise)),
                        |(ladder, _)| ChainKey::Ladder(ladder),
                    );
                    let next = ids.len() as u32;
                    *ids.entry(key).or_insert(next)
                })
            })
            .collect();
        let mut order: Vec<usize> = (0..sets.len()).collect();
        order.sort_by_key(|&i| (sets[i].observed_at, sets[i].entry_id));
        let mut chains = vec![Vec::new(); ids.len()];
        let mut records: Vec<Records> = ids.iter().map(|_| Records::default()).collect();
        let mut of = vec![None; sets.len()];
        for i in order {
            let (s, facts, chain) = (&sets[i], index.facts(i), chain_of[i] as usize);
            let floor_met = facts
                .calis_tier
                .and_then(|(l, r)| calisthenics::tier(l, r))
                .is_some_and(|t| {
                    let amount = if t.target.is_timed() {
                        s.hold_sec.map_or(0, u32::from)
                    } else {
                        s.reps
                    };
                    amount >= u32::from(t.target.floor())
                });
            of[i] = records[chain].take(
                s,
                facts.calis_tier.map(|(_, r)| r),
                floor_met,
                pr_e1rm(s, facts, true),
            );
            chains[chain].push(i);
        }
        SetBests {
            of,
            chain_of,
            chains,
        }
    }

    pub(super) fn get(&self, i: usize) -> Option<&Best> {
        self.of[i].as_ref()
    }

    /// Whether sets `i` and `j` are compared with each other.
    pub(super) fn same_exercise(&self, i: usize, j: usize) -> bool {
        self.chain_of[i] == self.chain_of[j]
    }

    /// The sets compared with set `i` (itself included), chronological.
    pub(super) fn chain(&self, i: usize) -> &[usize] {
        &self.chains[self.chain_of[i] as usize]
    }

    /// The bests of one session's sets, `day_sets` in chronological order: the
    /// strongest fact per exercise, as `(set, best)`. A figure beaten twice in
    /// the session keeps the last value over the best from before it.
    pub(super) fn session(&self, sets: &[LoggedSet], day_sets: &[usize]) -> Vec<(usize, Best)> {
        // Reps and seconds are compared at one weight and variant.
        let same_figure = |a: usize, b: usize, kind: BestKind| {
            !matches!(kind, BestKind::Reps | BestKind::Hold)
                || ((sets[a].weight_kg - sets[b].weight_kg).abs() <= SAME_WEIGHT_KG
                    && calisthenics::tier_by_name(&sets[a].exercise)
                        == calisthenics::tier_by_name(&sets[b].exercise))
        };
        let mut out: Vec<(usize, Best)> = Vec::new();
        for &i in day_sets {
            let Some(&best) = self.get(i) else { continue };
            let chain = self.chain_of[i];
            match out.iter_mut().find(|(o, _)| self.chain_of[*o] == chain) {
                Some((o, b)) if b.kind == best.kind && same_figure(*o, i, b.kind) => {
                    *o = i;
                    b.value = best.value;
                }
                Some((_, b)) if b.kind < best.kind => {}
                Some(slot) => *slot = (i, best),
                None => out.push((i, best)),
            }
        }
        // Stable: equal facts keep the session's order.
        out.sort_by_key(|(_, b)| b.kind);
        out
    }
}

/// A weight in the profile's unit.
pub(super) fn weight_figure(kg: f64, weight_lb: bool) -> FigureView {
    let text = fmt_weight_num(kg, weight_lb);
    FigureView {
        value: text.parse().unwrap_or(0.0),
        text,
        unit: weight_suffix(weight_lb).to_string(),
    }
}

pub(super) fn reps_figure(n: f64) -> FigureView {
    count_figure(n, if n == 1.0 { "rep" } else { "reps" })
}

pub(super) fn hold_figure(sec: f64) -> FigureView {
    count_figure(sec, "s")
}

fn count_figure(n: f64, unit: &str) -> FigureView {
    FigureView {
        value: n,
        text: fmt_rounded(n),
        unit: unit.to_string(),
    }
}

/// `best` of set `s` as the shells read it, in the profile's weight unit.
pub(super) fn best_view(s: &LoggedSet, best: &Best, weight_lb: bool) -> BestView {
    let ladder = calisthenics::tier_by_name(&s.exercise).map(|(l, _)| l);
    let exercise = match ladder {
        Some(l) if best.kind == BestKind::Variant => calisthenics::ladder(l).pattern.to_string(),
        _ => s.exercise.clone(),
    };
    let weight = |kg: f64| weight_figure(kg, weight_lb);
    let variant = |rung: f64| FigureView {
        value: rung + 1.0,
        text: ladder
            .and_then(|l| calisthenics::tier(l, rung as u8))
            .map_or_else(String::new, |t| t.name.to_string()),
        unit: String::new(),
    };
    let at_weight = if s.weight_kg > 0.0 {
        format!(" at {}", fmt_weight(s.weight_kg, weight_lb))
    } else {
        String::new()
    };
    let (measure, value, prior) = match best.kind {
        BestKind::Variant => (
            "hardest version".to_string(),
            variant(best.value),
            variant(best.prior),
        ),
        BestKind::EstimatedMax => (
            "estimated max".to_string(),
            weight(best.value),
            weight(best.prior),
        ),
        BestKind::Weight => (
            "heaviest weight".to_string(),
            weight(best.value),
            weight(best.prior),
        ),
        BestKind::Reps => (
            format!("most reps{at_weight}"),
            reps_figure(best.value),
            reps_figure(best.prior),
        ),
        BestKind::Hold => (
            format!("longest hold{at_weight}"),
            hold_figure(best.value),
            hold_figure(best.prior),
        ),
    };
    let gain = value.value - prior.value;
    let difference = match best.kind {
        BestKind::Variant => String::new(),
        BestKind::Reps => fmt_reps(gain as i64),
        _ => format!("{} {}", fmt_rounded(round_tenths(gain)), value.unit),
    };
    BestView {
        kind: best.kind,
        entry_id: s.entry_id,
        exercise,
        measure,
        value,
        prior,
        prior_observed_at: best.prior_at,
        difference,
        set: set_line(s, weight_lb),
    }
}

/// A set's weight and reps, "120 kg × 3"; "8 reps" without a weight.
pub(super) fn weight_reps(s: &LoggedSet, weight_lb: bool) -> String {
    if s.weight_kg > 0.0 {
        format!("{} × {}", fmt_weight(s.weight_kg, weight_lb), s.reps)
    } else {
        fmt_reps(s.reps.into())
    }
}

/// The set as a line: "120 kg × 3, 2 reps left", "15 reps", "45 s hold".
pub(super) fn set_line(s: &LoggedSet, weight_lb: bool) -> String {
    let mut line = match s.hold_sec {
        Some(sec) if s.weight_kg > 0.0 => {
            format!("{sec} s hold at {}", fmt_weight(s.weight_kg, weight_lb))
        }
        Some(sec) => format!("{sec} s hold"),
        None => weight_reps(s, weight_lb),
    };
    if s.hold_sec.is_none() && s.rpe > 0.0 {
        line.push_str(", ");
        if strength::rpe_is_exact(s.rpe) {
            line.push_str(&reserve(strength::rpe_to_rir(s.rpe).round() as u8));
        } else {
            line.push_str("4+ reps left");
        }
    }
    line
}
