//! The record of every exercise in the log: its best set and how the figure went
//! from training day to training day, for the records list and the exercise page.

use std::collections::{BTreeMap, HashMap};

use crate::app::bests::{
    MIN_GAIN_KG, hold_figure, record_key, reps_figure, set_line, weight_figure,
};
use crate::app::format::round_tenths;
use crate::app::model::LoggedSet;
use crate::app::reviews::pr_e1rm;
use crate::app::view_ctx::ViewCtx;
use crate::app::view_types::{BestKind, BestPointView, FigureView, LiftRecordView};
use crate::memo::{MemoId, memoized};

/// An exercise trained this close to the newest set is listed before the ones
/// left behind: 12 weeks.
const RECENT_DAYS: i64 = 84;

/// The records, the exercises in use first, then by days trained; memoized
/// ([`MemoId::LiftRecords`]). Sets of the day `held` don't count (a day training
/// is held sets no best).
pub(super) fn lift_records(
    cx: &ViewCtx,
    held: Option<i64>,
    weight_lb: bool,
) -> Vec<LiftRecordView> {
    let offset = cx.model.today_utc_offset_sec;
    memoized(
        MemoId::LiftRecords,
        &(cx.sets_fp, offset, held, weight_lb),
        || build(cx, held, weight_lb),
    )
}

fn build(cx: &ViewCtx, held: Option<i64>, weight_lb: bool) -> Vec<LiftRecordView> {
    let sets = &cx.model.sets;
    let mut order: Vec<usize> = (0..sets.len())
        .filter(|&i| held.is_none() || cx.days.sets[i] != held)
        .collect();
    order.sort_by_key(|&i| (sets[i].observed_at, sets[i].entry_id));
    let newest = order.iter().filter_map(|&i| cx.days.sets[i]).max();

    let mut by_name: HashMap<&str, usize> = HashMap::new();
    let mut by_key: HashMap<String, usize> = HashMap::new();
    let mut groups: Vec<(String, Vec<usize>)> = Vec::new();
    for i in order {
        let g = *by_name.entry(sets[i].exercise.as_str()).or_insert_with(|| {
            let key = record_key(&sets[i].exercise, cx.set_index.facts(i));
            *by_key.entry(key.clone()).or_insert_with(|| {
                groups.push((key, Vec::new()));
                groups.len() - 1
            })
        });
        groups[g].1.push(i);
    }

    let mut out: Vec<(bool, usize, LiftRecordView)> = groups
        .into_iter()
        .filter_map(|(key, of)| {
            let mut days: Vec<i64> = of.iter().filter_map(|&i| cx.days.sets[i]).collect();
            days.dedup();
            let left = match (days.last(), newest) {
                (Some(last), Some(newest)) => newest.saturating_sub(*last) > RECENT_DAYS,
                _ => true,
            };
            Some((left, days.len(), record(cx, key, &of, weight_lb)?))
        })
        .collect();
    out.sort_by(|a, b| (a.0, b.1).cmp(&(b.0, a.1)));
    out.into_iter().map(|(_, _, r)| r).collect()
}

/// What the sets of one exercise are compared by: an estimated max where one is
/// reliable, else the heaviest weight, else the most reps without weight, and
/// the longest hold for an exercise that is only held.
fn kind_of(cx: &ViewCtx, of: &[usize]) -> BestKind {
    let sets = &cx.model.sets;
    let reps = || of.iter().filter(|&&i| sets[i].hold_sec.is_none());
    if reps().next().is_none() {
        BestKind::Hold
    } else if reps().any(|&i| pr_e1rm(&sets[i], cx.set_index.facts(i), true).is_some()) {
        BestKind::EstimatedMax
    } else if reps().filter(|&&i| sets[i].weight_kg > 0.0).count() * 2 >= reps().count() {
        BestKind::Weight
    } else {
        BestKind::Reps
    }
}

fn record(cx: &ViewCtx, key: String, of: &[usize], weight_lb: bool) -> Option<LiftRecordView> {
    let sets = &cx.model.sets;
    let kind = kind_of(cx, of);
    let figure = |i: usize| -> Option<f64> {
        let s: &LoggedSet = &sets[i];
        let reps = s.hold_sec.is_none() && s.reps > 0;
        match kind {
            BestKind::EstimatedMax => pr_e1rm(s, cx.set_index.facts(i), true).map(round_tenths),
            BestKind::Weight => (reps && s.weight_kg > 0.0).then_some(s.weight_kg),
            BestKind::Hold => s.hold_sec.filter(|h| *h > 0).map(f64::from),
            BestKind::Reps | BestKind::Variant => {
                (reps && s.weight_kg <= 0.0).then_some(f64::from(s.reps))
            }
        }
    };
    let shown = |v: f64| -> FigureView {
        match kind {
            BestKind::EstimatedMax | BestKind::Weight => weight_figure(v, weight_lb),
            BestKind::Hold => hold_figure(v),
            BestKind::Reps | BestKind::Variant => reps_figure(v),
        }
    };
    // Every step of reps or seconds is larger than the smallest weight gain.
    let mut top: Option<(usize, f64)> = None;
    let mut by_day: BTreeMap<i64, f64> = BTreeMap::new();
    for &i in of {
        let Some(v) = figure(i) else { continue };
        if top.is_none_or(|(_, t)| v >= t + MIN_GAIN_KG) {
            top = Some((i, v));
        }
        if let Some(day) = cx.days.sets[i] {
            let best = by_day.entry(day).or_insert(v);
            *best = best.max(v);
        }
    }
    let (best, value) = top?;
    let last = *of.last()?;
    Some(LiftRecordView {
        key,
        exercise: sets[last].exercise.clone(),
        kind,
        measure: match kind {
            BestKind::EstimatedMax => "estimated max",
            BestKind::Weight => "heaviest weight",
            BestKind::Hold => "longest hold",
            BestKind::Reps | BestKind::Variant => "most reps",
        }
        .to_string(),
        value: shown(value),
        set: set_line(&sets[best], weight_lb),
        entry_id: sets[best].entry_id,
        observed_at: sets[best].observed_at,
        series: by_day
            .into_iter()
            .map(|(epoch_day, v)| BestPointView {
                epoch_day,
                value: shown(v).value,
            })
            .collect(),
    })
}
