//! The plan and the log as the shells draw them: the week and the training
//! block as days with a discipline and a size, today's finished session as
//! figures, and the lift sessions of the history with their set counts.

use std::collections::BTreeMap;

use crate::app::bests::best_view;
use crate::app::evidence_views::why_from;
use crate::app::format::{
    fmt_mi_of_km, fmt_rounded, fmt_sets, monday_of, round_tenths, weight_num, weight_suffix,
};
use crate::app::logged_days::SESSION_CHAIN_GAP_SEC;
use crate::app::model::LoggedSet;
use crate::app::plan_views::{BlockPlan, BlockWeek, PlanRow, PlanViews, run_planned};
use crate::app::reviews::pr_e1rm;
use crate::app::view_ctx::ViewCtx;
use crate::app::view_types::{
    BestKind, BestPointView, BestView, BlockView, DayTraceView, EvidenceTagView, FigureView,
    ItemKind, LiftSessionView, PlannedSessionView, SessionBestView, SessionDoneView,
    SessionExerciseView, WeekTraceView, WorkKind, WorkView,
};
use crate::memo::{MemoId, memoized};
use crate::profile::DistanceUnit;
use crate::schema::SessionType;
use crate::strength;

/// The most points of a best's trend line.
const SERIES_POINTS: usize = 8;

/// A distance as a day's caption: "8 km", "14.2 km", "5 mi".
fn km_label(km: f64, unit: DistanceUnit) -> String {
    match unit {
        DistanceUnit::Km => format!("{} km", fmt_rounded(round_tenths(km))),
        DistanceUnit::Mi => fmt_mi_of_km(km),
    }
}

/// The size of a run: its distance, else its time, else nothing.
fn run_label(km: f64, minutes: f64, unit: DistanceUnit) -> String {
    if km > 0.0 {
        km_label(km, unit)
    } else if minutes > 0.0 {
        format!("{minutes:.0} min")
    } else {
        String::new()
    }
}

/// The session planned on `row`'s day; `None` on a rest day, before the plan
/// started and while the day is held.
fn planned_on(row: &PlanRow, unit: DistanceUnit) -> Option<PlannedSessionView> {
    if row.items.is_empty() || matches!(row.session_type, SessionType::Rest) {
        return None;
    }
    let mut planned = PlannedSessionView {
        session_type: row.session_type,
        title: row.title.clone(),
        status: row.status,
        credited_from_epoch_day: row.credited_from_epoch_day,
        ..Default::default()
    };
    for it in &row.items {
        match it.kind {
            ItemKind::Lift => planned.sets += u16::from(it.sets),
            ItemKind::Run => {
                let (km, minutes) = run_planned(it);
                planned.km += km.unwrap_or(0.0);
                planned.minutes += minutes.unwrap_or(0.0);
            }
            ItemKind::ReturnCheck => {}
        }
    }
    planned.label = if matches!(row.session_type, SessionType::Lift(_)) {
        fmt_sets(planned.sets)
    } else {
        run_label(planned.km, planned.minutes, unit)
    };
    Some(planned)
}

/// What was logged per local day, from `from` through today.
struct DoneWork {
    days: BTreeMap<i64, (u16, f64, f64)>,
    unit: DistanceUnit,
}

impl DoneWork {
    fn new(cx: &ViewCtx, from: i64, today: i64) -> Self {
        let mut days: BTreeMap<i64, (u16, f64, f64)> = BTreeMap::new();
        for day in cx.days.sets.iter().flatten() {
            if (from..=today).contains(day) {
                let d = days.entry(*day).or_default();
                d.0 = d.0.saturating_add(1);
            }
        }
        // Chronological, so a float sum does not change with an Undo.
        for &i in &cx.runs.chrono {
            if let Some(day) = cx.days.run_days()[i]
                && (from..=today).contains(&day)
            {
                let d = days.entry(day).or_default();
                d.1 += cx.runs.km[i];
                d.2 += cx.runs.minutes[i];
            }
        }
        DoneWork {
            days,
            unit: cx.model.distance_unit(),
        }
    }

    fn on(&self, day: i64) -> Vec<WorkView> {
        let Some(&(sets, km, minutes)) = self.days.get(&day) else {
            return Vec::new();
        };
        let mut work = Vec::with_capacity(2);
        if sets > 0 {
            work.push(WorkView {
                kind: WorkKind::Lift,
                sets,
                label: fmt_sets(sets),
                ..Default::default()
            });
        }
        if km > 0.0 || minutes > 0.0 {
            work.push(WorkView {
                kind: WorkKind::Run,
                km: round_tenths(km),
                minutes: minutes.round(),
                label: run_label(km, minutes, self.unit),
                ..Default::default()
            });
        }
        work
    }

    /// The week's logged total: its distance when it has one, else its sets.
    fn week_label(&self, monday: i64) -> String {
        let (sets, km) = self
            .days
            .range(monday..monday.saturating_add(7))
            .fold((0u16, 0.0), |(s, k), (_, d)| {
                (s.saturating_add(d.0), k + d.1)
            });
        if km > 0.0 {
            km_label(km, self.unit)
        } else {
            fmt_sets(sets)
        }
    }

    fn week(
        &self,
        monday: i64,
        mut planned: impl FnMut(usize) -> Option<PlannedSessionView>,
    ) -> WeekTraceView {
        WeekTraceView {
            monday_epoch_day: monday,
            done_label: self.week_label(monday),
            days: (0..7)
                .map(|d| {
                    let epoch_day = monday.saturating_add(d as i64);
                    DayTraceView {
                        epoch_day,
                        planned: planned(d),
                        done: self.on(epoch_day),
                    }
                })
                .collect(),
            ..Default::default()
        }
    }
}

/// This week and the training block around it. The week is there from the
/// first `SetToday` on, with a plan or without one; the block only with a plan.
/// Finished weeks of the block hold what was logged, this and next week also
/// the plan as the week strip shows it, and later weeks the days, kinds and set
/// counts the planner lays out if every week before them is finished. A later
/// run has no distance: it follows from runs not run yet.
pub(super) fn build_trace(
    cx: &ViewCtx,
    plan: &PlanViews,
) -> (Option<WeekTraceView>, Option<BlockView>) {
    let Some(today) = cx.model.today_epoch_day else {
        return (None, None);
    };
    let unit = cx.model.distance_unit();
    let monday = monday_of(today);
    let first = plan
        .block
        .as_ref()
        .and_then(|b| b.weeks.first())
        .map_or(monday, |w| w.monday.min(monday));
    let done = DoneWork::new(cx, first, today);
    let from_rows = |rows: &[PlanRow], day: i64| {
        rows.iter()
            .find(|r| r.epoch_day == day)
            .and_then(|r| planned_on(r, unit))
    };
    let mut this_week = done.week(monday, |d| {
        from_rows(&plan.week_plan, monday.saturating_add(d as i64))
    });
    this_week.current = true;
    let block = plan.block.as_ref().map(|b| BlockView {
        week: b.week,
        weeks_total: b.weeks_total,
        weeks: b
            .weeks
            .iter()
            .map(|w| block_week(b, w, plan, &done, &this_week, monday))
            .collect(),
    });
    if let Some(now) = block
        .as_ref()
        .and_then(|b| b.weeks.iter().find(|w| w.current))
    {
        this_week = now.clone();
    }
    (Some(this_week), block)
}

fn block_week(
    b: &BlockPlan,
    w: &BlockWeek,
    plan: &PlanViews,
    done: &DoneWork,
    this_week: &WeekTraceView,
    this_monday: i64,
) -> WeekTraceView {
    let row = if w.monday == this_monday {
        this_week.clone()
    } else if w.monday == this_monday.saturating_add(7) {
        done.week(w.monday, |d| {
            let day = w.monday.saturating_add(d as i64);
            let row = plan.next_week_plan.iter().find(|r| r.epoch_day == day)?;
            if b.next_week_as_shown {
                return planned_on(row, done.unit);
            }
            // The strip repeats this week's step until enough of it is done,
            // the block looks past it; both show the athlete's session moves.
            let moved_away = plan
                .next_week_plan
                .iter()
                .any(|r| r.moved_from_epoch_day == Some(day));
            let source = match row.moved_from_epoch_day {
                Some(from) => from,
                None if moved_away => return None,
                None => day,
            };
            let d = usize::try_from(source.saturating_sub(w.monday)).ok()?;
            w.planned.get(d)?.clone()
        })
    } else {
        done.week(w.monday, |d| w.planned.get(d).cloned().flatten())
    };
    WeekTraceView {
        number: Some(w.number),
        attempts: w.attempts,
        lighter: w.lighter,
        sessions_done: w.done,
        sessions_planned: w.sessions,
        ..row
    }
}

/// A weight in the profile's unit as a whole number, its thousands set apart
/// by a narrow space: "5 970".
fn lifted_figure(kg: f64, weight_lb: bool) -> FigureView {
    let value = weight_num(kg, weight_lb).round();
    let digits = format!("{value:.0}");
    let mut text = String::with_capacity(digits.len() + 6);
    for (i, c) in digits.chars().enumerate() {
        if i > 0 && (digits.len() - i).is_multiple_of(3) {
            text.push('\u{202f}');
        }
        text.push(c);
    }
    FigureView {
        value,
        text,
        unit: weight_suffix(weight_lb).to_string(),
    }
}

/// The weight moved in `sets`, kg: weight × reps, timed holds left out.
fn lifted_kg<'s>(sets: impl Iterator<Item = &'s LoggedSet>) -> f64 {
    crate::sanitize::sum0(
        sets.filter(|s| s.hold_sec.is_none())
            .map(|s| s.weight_kg * f64::from(s.reps)),
    )
}

/// Whole minutes from set to set of `sets` (chronological), without the breaks
/// longer than [`SESSION_CHAIN_GAP_SEC`]: a set in the morning does not stretch
/// the evening's session. `None` when no time passes.
fn session_minutes<'s>(sets: impl Iterator<Item = &'s LoggedSet> + Clone) -> Option<u32> {
    let sec: i64 = sets
        .clone()
        .zip(sets.skip(1))
        .map(|(a, b)| b.observed_at.saturating_sub(a.observed_at))
        .filter(|gap| *gap <= SESSION_CHAIN_GAP_SEC)
        .sum();
    u32::try_from(sec / 60).ok().filter(|m| *m > 0)
}

/// The figures of today's finished session, from every set logged on its day,
/// and its new bests.
pub(super) fn complete_session_done(cx: &ViewCtx, done: &mut SessionDoneView, weight_lb: bool) {
    let sets = &cx.model.sets;
    let mut day_sets: Vec<usize> = (0..sets.len())
        .filter(|&i| cx.days.sets[i] == Some(done.epoch_day))
        .collect();
    day_sets.sort_by_key(|&i| (sets[i].observed_at, sets[i].entry_id));
    let kg = lifted_kg(day_sets.iter().map(|&i| &sets[i]));
    done.lifted = (kg > 0.0).then(|| lifted_figure(kg, weight_lb));
    done.minutes = session_minutes(day_sets.iter().map(|&i| &sets[i]));
    done.bests = cx
        .bests
        .session(sets, &day_sets)
        .into_iter()
        .map(|(i, best)| {
            let best = best_view(&sets[i], &best, weight_lb);
            let (evidence, why) = match best.kind {
                BestKind::EstimatedMax => {
                    let reliable = strength::e1rm_reliable(
                        strength::effective_reps(sets[i].reps, sets[i].rpe),
                        false,
                    );
                    let why = why_from(Some(format!("Estimated from {}.", best.set)), &reliable);
                    (Some(EvidenceTagView::of(&reliable)), Some(why))
                }
                _ => (None, None),
            };
            SessionBestView {
                series: best_series(cx, i, &best, done.epoch_day, weight_lb),
                best,
                evidence,
                why,
            }
        })
        .collect();
}

/// The trend behind a best of set `i`: the figure's best per training day, the
/// last [`SERIES_POINTS`] days through `day`. Empty for a variant, and under
/// two points.
fn best_series(
    cx: &ViewCtx,
    i: usize,
    best: &BestView,
    day: i64,
    weight_lb: bool,
) -> Vec<BestPointView> {
    let sets = &cx.model.sets;
    let of = &sets[i];
    let rung = cx.set_index.facts(i).calis_tier;
    let figure = |p: usize| -> Option<f64> {
        let s = &sets[p];
        let same_rung = cx.set_index.facts(p).calis_tier == rung;
        let at_weight = same_rung && s.weight_kg >= of.weight_kg - 0.01;
        match best.kind {
            BestKind::Variant => None,
            BestKind::EstimatedMax => pr_e1rm(s, cx.set_index.facts(p), true),
            BestKind::Weight => {
                (same_rung && s.hold_sec.is_some() == of.hold_sec.is_some()).then_some(s.weight_kg)
            }
            BestKind::Reps => (at_weight && s.hold_sec.is_none()).then_some(f64::from(s.reps)),
            BestKind::Hold => s.hold_sec.filter(|_| at_weight).map(f64::from),
        }
    };
    let mut by_day: BTreeMap<i64, f64> = BTreeMap::new();
    for &p in cx.bests.chain(i) {
        if let Some(d) = cx.days.sets[p].filter(|d| *d <= day)
            && let Some(v) = figure(p)
        {
            let top = by_day.entry(d).or_insert(v);
            *top = top.max(v);
        }
    }
    if by_day.len() < 2 {
        return Vec::new();
    }
    let weighs = matches!(best.kind, BestKind::EstimatedMax | BestKind::Weight);
    let skip = by_day.len().saturating_sub(SERIES_POINTS);
    by_day
        .into_iter()
        .skip(skip)
        .map(|(epoch_day, v)| BestPointView {
            epoch_day,
            value: round_tenths(if weighs { weight_num(v, weight_lb) } else { v }),
        })
        .collect()
}

/// The lift sessions of the history, oldest first: one per session day (a set
/// after midnight stays with its evening), memoized ([`MemoId::LiftSessions`]).
/// Undated sets belong to none.
pub(super) fn lift_sessions(cx: &ViewCtx, weight_lb: bool) -> Vec<LiftSessionView> {
    let offset = cx.model.today_utc_offset_sec;
    memoized(
        MemoId::LiftSessions,
        &(cx.sets_fp, offset, weight_lb),
        || {
            let sets = &cx.model.sets;
            let mut by_day: BTreeMap<i64, Vec<&LoggedSet>> = BTreeMap::new();
            for (s, day) in sets.iter().zip(&cx.days.sets) {
                if let Some(day) = day {
                    by_day.entry(*day).or_default().push(s);
                }
            }
            by_day
                .into_iter()
                .map(|(epoch_day, mut day_sets)| {
                    day_sets.sort_by_key(|s| (s.observed_at, s.entry_id));
                    let mut exercises: Vec<SessionExerciseView> = Vec::new();
                    for s in &day_sets {
                        match exercises
                            .iter_mut()
                            .find(|e| crate::names::fold_eq(&e.exercise, &s.exercise))
                        {
                            Some(e) => e.sets = e.sets.saturating_add(1),
                            None => exercises.push(SessionExerciseView {
                                exercise: s.exercise.clone(),
                                sets: 1,
                            }),
                        }
                    }
                    let kg = lifted_kg(day_sets.iter().copied());
                    let (first, last) = (day_sets[0], day_sets[day_sets.len() - 1]);
                    LiftSessionView {
                        epoch_day,
                        first_at: first.observed_at,
                        last_at: last.observed_at,
                        sets: day_sets.len().min(usize::from(u16::MAX)) as u16,
                        minutes: session_minutes(day_sets.iter().copied()),
                        lifted: (kg > 0.0).then(|| lifted_figure(kg, weight_lb)),
                        exercises,
                    }
                })
                .collect()
        },
    )
}
