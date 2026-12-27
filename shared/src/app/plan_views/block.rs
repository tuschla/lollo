//! The training block around this week: its finished weeks from the plan-week
//! records, and the weeks after next as the planner lays them out.

use crate::app::format::fmt_sets;
use crate::app::logged_days::{LoggedDays, PlanWeekRecord};
use crate::app::model::{Model, profile_for_day};
use crate::app::plan_views::flatten::plan_session_title;
use crate::app::view_types::PlannedSessionView;
use crate::plan::{Anchors, PlanWeek};
use crate::profile::{PlanProfile, Profile};
use crate::schema::{Prescription, Session, SessionType};

/// The most weeks shown before and after this one. A block has 4 to 6 weeks and
/// Couch to 5K 9; only a race plan can be longer, and it shows the weeks
/// around today.
const MAX_WEEKS_EACH_SIDE: u8 = 12;

/// The block as the plan section works it. This and next week's days come
/// from the week strips.
#[derive(Debug, Clone, Default, PartialEq)]
pub(in crate::app) struct BlockPlan {
    pub(in crate::app) week: u8,
    pub(in crate::app) weeks_total: u8,
    pub(in crate::app) weeks: Vec<BlockWeek>,
    /// Next week's strip is laid out for the block's next week.
    pub(in crate::app) next_week_as_shown: bool,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub(in crate::app) struct BlockWeek {
    pub(in crate::app) monday: i64,
    /// Its place in the block, from 1.
    pub(in crate::app) number: u8,
    /// The calendar weeks it has taken so far; 0 for a week ahead.
    pub(in crate::app) attempts: u8,
    pub(in crate::app) lighter: bool,
    /// Sessions done and planned; 0 for this week and the weeks ahead.
    pub(in crate::app) done: u8,
    pub(in crate::app) sessions: u8,
    /// A week ahead: the session of each plan day (Monday first).
    pub(in crate::app) planned: Vec<Option<PlannedSessionView>>,
}

/// How the plan counts its weeks (`plan_week::block_position`).
#[derive(Clone, Copy, PartialEq, Eq)]
pub(super) enum WeekCount {
    /// Weeks finished: a week short of its sessions is repeated.
    Finished,
    /// Couch to 5K weeks finished.
    C25k,
    /// Calendar weeks up to a race.
    Calendar,
}

/// Where this week stands in the block.
#[derive(Clone, Copy)]
pub(super) struct Position {
    pub(super) count: WeekCount,
    pub(super) week: u8,
    pub(super) weeks_total: u8,
    /// How far the plan has advanced ([`crate::plan::synthesize`]).
    pub(super) plan_week: PlanWeek,
    pub(super) monday: i64,
}

/// The weeks after this one, laid out from today's anchors on the assumption
/// that every week before them is finished. Lift days carry their set counts;
/// a run's distance depends on the runs until then and is left out.
pub(super) fn weeks_ahead(
    model: &Model,
    today_profile: &Profile,
    anchors: &Anchors,
    pos: &Position,
) -> Vec<BlockWeek> {
    let ahead = pos
        .weeks_total
        .saturating_sub(pos.week)
        .min(MAX_WEEKS_EACH_SIDE);
    let mut anchors = anchors.clone();
    let c25k_weeks_done = anchors.c25k_weeks_done;
    (1..=ahead)
        .map_while(|k| {
            let monday = pos.monday.saturating_add(7 * i64::from(k));
            let week = pos.plan_week.ahead(u32::from(k));
            let profile = profile_for_day(model, monday);
            let pp = PlanProfile::new(profile.as_deref().unwrap_or(today_profile));
            anchors.week_start_epoch_day = Some(monday);
            anchors.c25k_weeks_done = c25k_weeks_done.saturating_add(u32::from(k));
            let program = crate::plan::synthesize(&pp, &anchors, week)?;
            let sessions = &program.mesocycle.sessions;
            Some(BlockWeek {
                monday,
                number: pos.week.saturating_add(k),
                lighter: crate::plan::named_lighter_week(&pp, week, monday),
                planned: (0..7u16)
                    .map(|d| sessions.iter().find(|s| s.day == d).and_then(planned_ahead))
                    .collect(),
                ..BlockWeek::default()
            })
        })
        .collect()
}

fn planned_ahead(s: &Session) -> Option<PlannedSessionView> {
    if matches!(s.session_type, SessionType::Rest) {
        return None;
    }
    let sets: u16 = s
        .prescriptions
        .iter()
        .map(|rx| match &rx.value {
            Prescription::Lift(l) => u16::from(l.sets),
            Prescription::Calisthenics(c) => u16::from(c.sets),
            Prescription::Run(_) => 0,
        })
        .sum();
    Some(PlannedSessionView {
        session_type: s.session_type,
        title: plan_session_title(s),
        sets,
        label: fmt_sets(sets),
        ..PlannedSessionView::default()
    })
}

/// The block's rows, from its first week to its last: per finished week the
/// calendar week that finished it (an earlier try counts in `attempts`), this
/// week, and `ahead`, without its days while every day ahead is `held`.
pub(super) fn build_block(
    model: &Model,
    days: &LoggedDays,
    today_profile: &Profile,
    pos: &Position,
    ahead: &[BlockWeek],
    held: bool,
    next_week: Option<PlanWeek>,
) -> BlockPlan {
    let records = days
        .plan_weeks(model)
        .map_or(&[][..], |w| w.before(pos.monday.saturating_add(7)));
    // The weeks before the plan last started over belong to an earlier block.
    let restarted = |r: &PlanWeekRecord| match pos.count {
        WeekCount::Finished => r.plan_restarted,
        WeekCount::C25k => r.c25k_restarted,
        WeekCount::Calendar => false,
    };
    let records = &records[records.iter().rposition(restarted).unwrap_or(0)..];
    let records = &records[..records.partition_point(|r| r.monday < pos.monday)];
    let step = |r: &PlanWeekRecord| match pos.count {
        WeekCount::Finished => i64::from(r.week.block),
        WeekCount::C25k => i64::from(r.c25k_weeks),
        WeekCount::Calendar => r.monday.div_euclid(7),
    };
    let now = match pos.count {
        WeekCount::Finished => i64::from(pos.plan_week.block),
        WeekCount::C25k => i64::from(pos.week) - 1,
        WeekCount::Calendar => pos.monday.div_euclid(7),
    };
    let tries = |at: i64| records.iter().rev().filter(move |r| step(r) == at);
    let lighter = |week: PlanWeek, monday: i64| {
        let p = profile_for_day(model, monday);
        crate::plan::named_lighter_week(
            &PlanProfile::new(p.as_deref().unwrap_or(today_profile)),
            week,
            monday,
        )
    };
    let count = |n: usize| n.min(usize::from(u8::MAX)) as u8;
    let mut weeks: Vec<BlockWeek> = (1..=pos.week.saturating_sub(1).min(MAX_WEEKS_EACH_SIDE))
        .rev()
        .filter_map(|back| {
            let at = now - i64::from(back);
            let r = tries(at).next()?;
            Some(BlockWeek {
                monday: r.monday,
                number: pos.week - back,
                attempts: count(tries(at).count()),
                lighter: lighter(r.week, r.monday),
                done: count(r.done.total()),
                sessions: count(r.planned.total()),
                planned: Vec::new(),
            })
        })
        .collect();
    // A finished Couch to 5K stays on its last week, which is no repeat of it.
    let complete = pos.count == WeekCount::C25k
        && records
            .last()
            .is_some_and(|r| r.next_c25k_weeks() >= u32::from(pos.weeks_total));
    let earlier_tries = if complete { 0 } else { tries(now).count() };
    weeks.push(BlockWeek {
        monday: pos.monday,
        number: pos.week,
        attempts: count(earlier_tries + 1),
        lighter: lighter(pos.plan_week, pos.monday),
        ..BlockWeek::default()
    });
    weeks.extend(ahead.iter().cloned().map(|w| BlockWeek {
        planned: if held { Vec::new() } else { w.planned },
        ..w
    }));
    BlockPlan {
        week: pos.week,
        weeks_total: pos.weeks_total,
        weeks,
        next_week_as_shown: next_week.map(|w| w.block)
            == Some(pos.plan_week.block.saturating_add(1)),
    }
}
