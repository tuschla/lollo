//! More than 8 weeks off start the plan over (File 08 Table 3.4b, last row):
//! Couch to 5K after a break from running, the whole plan after a break from
//! strength training. Eight weeks or less leave both where they were.

use super::plan_progress::{
    c25k_after, c25k_profile, do_week, hybrid_calis_profile, run_on, runs as run_lines,
};
use super::*;
use crate::app::logged_days::{LoggedDays, plan_week_on};
use crate::app::view_types::ItemKind;
use crate::individualization::FRESH_START_WEEKS;
use crate::plan::PlanWeek;

/// Days from the last session to the day with exactly 8 full weeks off behind
/// it, neither end counted as off.
const EIGHT_WEEKS: i64 = FRESH_START_WEEKS as i64 * 7 + 1;

const C25K_RESTART: &str =
    "After more than 8 weeks without running, Couch to 5K starts again at week 1.";
const PLAN_RESTART: &str =
    "After more than 8 weeks without strength training, the plan starts again at week 1.";
const LIFTING_RESTART: &str =
    "After more than 8 weeks without strength training, your lifting starts again at week 1.";
const BOTH_RESTART: &str =
    "After more than 8 weeks without training, the plan starts again at week 1.";

fn week(app: &Engine, model: &Model) -> u8 {
    app.view(model).program.expect("a program").week
}

/// The card's lines about a restart, a repeated week or an unentered break.
fn progress_notes(app: &Engine, model: &Model) -> Vec<String> {
    let c = app.view(model).consistency.expect("card");
    let notes: Vec<String> = c.notes[1..]
        .iter()
        .map(|n| n.summary.clone())
        .filter(|s| !s.starts_with("Missed"))
        .collect();
    assert_eq!(
        c.repeating_week,
        notes.iter().any(|s| s.starts_with("Repeating"))
    );
    notes
}

fn position_on(model: &Model, monday: i64) -> PlanWeek {
    let days = LoggedDays::new(model, &RunFacts::new(&model.runs));
    plan_week_on(model, &days, monday).expect("a plan week")
}

/// The km of every run the strip prescribes by distance.
fn planned_km(app: &Engine, model: &Model) -> Vec<f64> {
    app.view(model)
        .week_plan
        .iter()
        .flat_map(|s| &s.items)
        .filter(|i| i.kind == ItemKind::Run)
        .filter_map(|i| {
            i.summary
                .split(" km")
                .next()?
                .rsplit(' ')
                .next()?
                .parse()
                .ok()
        })
        .collect()
}

fn edit_profile(app: &Engine, model: &mut Model, day: i64, p: Profile) {
    let p = Profile {
        effective_from_epoch_day: Some(day),
        ..p
    };
    app.update(Event::SetProfile(p), model).expect_only_render();
}

/// A lifting-led hybrid whose rolling run cycle recovers every fourth week.
fn hybrid_profile() -> Profile {
    Profile {
        resistance_modality: ResistanceModality::Weights,
        lift_goal: LiftGoal::Hypertrophy,
        running_days_per_week: 3,
        lift_days_per_week: Some(3),
        training_weekdays: None,
        ..hybrid_calis_profile()
    }
}

/// `p`'s plan with its first `weeks` weeks trained as planned.
fn trained(p: Profile, weeks: i64) -> (Engine, Model) {
    let (app, mut model) = planned_on(p, [], POS_MON);
    for w in 0..weeks {
        do_week(&app, &mut model, POS_MON + 7 * w, &[]);
    }
    (app, model)
}

#[test]
fn couch_to_5k_starts_over_past_eight_weeks_and_not_at_eight() {
    let (app, mut model) = c25k_after(4);
    let last = POS_MON + 7 * 3 + 4;
    let week_five = run_lines(&app, &model);
    set_today(&app, &mut model, last + EIGHT_WEEKS);
    assert_eq!(week(&app, &model), 5);
    assert_eq!(run_lines(&app, &model), week_five);
    assert!(!progress_notes(&app, &model).contains(&C25K_RESTART.to_string()));

    set_today(&app, &mut model, last + EIGHT_WEEKS + 1);
    let (fresh_app, fresh) = c25k_after(0);
    assert_eq!(week(&app, &model), 1);
    assert_eq!(run_lines(&app, &model), run_lines(&fresh_app, &fresh));
    assert_eq!(progress_notes(&app, &model), [C25K_RESTART]);
    let vm = app.view(&model);
    assert_eq!(vm.block.expect("block").weeks.len(), 9);
    // The week card shows the last note without being opened.
    let notes = vm.consistency.expect("card").notes;
    assert_eq!(notes.last().expect("notes").summary, C25K_RESTART);
}

#[test]
fn couch_to_5k_moves_on_from_week_one_after_the_restart() {
    let (app, mut model) = c25k_after(4);
    let back = POS_MON + 7 * 15;
    // Two more idle weeks past the limit: still week 1, for the same reason.
    for monday in [back - 14, back - 7, back] {
        set_today(&app, &mut model, monday);
        assert_eq!(week(&app, &model), 1);
        assert_eq!(progress_notes(&app, &model), [C25K_RESTART]);
    }
    for w in 0..4 {
        let monday = back + 7 * w;
        set_today(&app, &mut model, monday);
        assert_eq!(i64::from(week(&app, &model)), w + 1);
        if w > 0 {
            assert_eq!(progress_notes(&app, &model), [""; 0], "week {}", w + 1);
            let block = app.view(&model).block.expect("block");
            assert!(block.weeks[1..].iter().all(|b| b.attempts <= 1));
        }
        for d in [0, 2, 4] {
            set_today(&app, &mut model, monday + d);
            run_on(&app, &mut model, monday + d);
            assert_eq!(i64::from(week(&app, &model)), w + 1, "a run keeps its week");
        }
    }
    // One of three runs repeats the week and says so.
    set_today(&app, &mut model, back + 28);
    run_on(&app, &mut model, back + 28);
    set_today(&app, &mut model, back + 35);
    assert_eq!(week(&app, &model), 5);
    assert_eq!(
        progress_notes(&app, &model),
        ["Repeating this plan week: last week had 1 of 3 sessions."]
    );
}

#[test]
fn a_break_in_the_profile_starts_couch_to_5k_over_once() {
    for (weeks_off, first, second) in [(8.0, 5, 6), (9.0, 1, 2)] {
        let (app, mut model) = c25k_after(4);
        let back = POS_MON + 28;
        let returning = Profile {
            weeks_off: Some(weeks_off),
            layoff_returned_epoch_day: Some(back),
            ..c25k_profile()
        };
        edit_profile(&app, &mut model, back, returning.clone());
        assert_eq!(week(&app, &model), first, "{weeks_off} weeks off");
        for d in [0, 2, 4] {
            set_today(&app, &mut model, back + d);
            run_on(&app, &mut model, back + d);
        }
        // Neither another edit nor taking the break out starts it over again or
        // undoes it.
        set_today(&app, &mut model, back + 7);
        assert_eq!(week(&app, &model), second);
        let heavier = Profile {
            bodyweight_kg: Some(80.0),
            ..returning
        };
        edit_profile(&app, &mut model, back + 7, heavier);
        assert_eq!(week(&app, &model), second);
        edit_profile(&app, &mut model, back + 8, c25k_profile());
        assert_eq!(week(&app, &model), second);
    }
}

#[test]
fn an_undated_break_counts_from_the_first_answer() {
    let (app, mut model) = c25k_after(4);
    let back = POS_MON + 28;
    let returning = Profile {
        weeks_off: Some(10.0),
        ..c25k_profile()
    };
    edit_profile(&app, &mut model, back, returning.clone());
    for d in [0, 2, 4] {
        set_today(&app, &mut model, back + d);
        run_on(&app, &mut model, back + d);
    }
    set_today(&app, &mut model, back + 7);
    edit_profile(&app, &mut model, back + 7, returning);
    assert_eq!(week(&app, &model), 2);
}

#[test]
fn a_break_corrected_the_same_week_starts_nothing_over() {
    let (app, mut model) = c25k_after(4);
    let back = POS_MON + 28;
    let off = |weeks: f64| Profile {
        weeks_off: Some(weeks),
        layoff_returned_epoch_day: Some(back),
        ..c25k_profile()
    };
    edit_profile(&app, &mut model, back, off(20.0));
    assert_eq!(week(&app, &model), 1);
    edit_profile(&app, &mut model, back + 1, off(2.0));
    set_today(&app, &mut model, back + 1);
    assert_eq!(week(&app, &model), 5);
}

#[test]
fn weeks_held_for_an_injury_count_as_weeks_off_running() {
    for (held_weeks, expected) in [(7, 5), (9, 1)] {
        let (app, mut model) = c25k_after(4);
        let hurt = POS_MON + 28;
        let injured = Profile {
            health: HealthScreen {
                injury_or_rehab: true,
                ..HealthScreen::default()
            },
            ..c25k_profile()
        };
        edit_profile(&app, &mut model, hurt, injured);
        let back = hurt + 7 * held_weeks;
        set_today(&app, &mut model, back);
        edit_profile(&app, &mut model, back, c25k_profile());
        assert_eq!(week(&app, &model), expected, "{held_weeks} weeks held");
    }
}

/// The run side's recovery week is the one with the fewest planned km.
#[test]
fn a_hybrid_plan_restarts_lifting_and_running_together() {
    let (app, mut model) = trained(hybrid_profile(), 6);
    let back = POS_MON + 7 * 16;
    set_today(&app, &mut model, back);
    assert_eq!(progress_notes(&app, &model), [PLAN_RESTART]);
    let mut weeks = Vec::new();
    let mut recovery = Vec::new();
    for w in 0..5 {
        let monday = back + 7 * w;
        set_today(&app, &mut model, monday);
        weeks.push(week(&app, &model));
        let at = position_on(&model, monday);
        assert_eq!(at, PlanWeek::at(w as u32));
        let pp = hybrid_profile();
        recovery.push(crate::plan::planned_recovery_week(
            &PlanProfile::new(&pp),
            at,
            monday,
        ));
        if w > 0 {
            assert_eq!(progress_notes(&app, &model), [""; 0], "week {}", w + 1);
        }
        do_week(&app, &mut model, monday, &[]);
    }
    assert_eq!(weeks, [1, 2, 3, 4, 5]);
    assert_eq!(recovery, [false, false, false, true, false]);
}

#[test]
fn a_hybrid_plan_keeps_its_week_at_exactly_eight_weeks() {
    let (app, mut model) = trained(hybrid_profile(), 3);
    let last = LoggedDays::new(&model, &RunFacts::new(&model.runs)).by_discipline[0]
        .last()
        .copied()
        .expect("lift days");
    set_today(&app, &mut model, last + EIGHT_WEEKS);
    assert_eq!(week(&app, &model), 4);
    set_today(&app, &mut model, last + EIGHT_WEEKS + 1);
    assert_eq!(week(&app, &model), 1);
}

/// The day before the limit passes, next week already opens on week 1, as next
/// Monday's own view will have it.
#[test]
fn next_week_takes_up_a_restart_due_later_this_week() {
    let (app, mut model) = trained(hybrid_profile(), 3);
    let last = LoggedDays::new(&model, &RunFacts::new(&model.runs)).by_discipline[0]
        .last()
        .copied()
        .expect("lift days");
    let today = last + EIGHT_WEEKS;
    let next_monday = monday_of(today) + 7;
    assert!(today + 1 < next_monday, "the limit passes inside the week");
    set_today(&app, &mut model, today);
    assert_eq!(week(&app, &model), 4, "this week is not over its limit yet");
    assert_eq!(position_on(&model, next_monday), PlanWeek::at(0));
    let preview = app.view(&model).next_week_plan;
    set_today(&app, &mut model, next_monday);
    let shown = app.view(&model).week_plan;
    let sets = |rows: &[SessionPlanView]| -> Vec<(String, u8)> {
        rows.iter()
            .flat_map(|s| &s.items)
            .map(|i| (i.exercise.clone(), i.sets))
            .collect()
    };
    assert_eq!(sets(&preview), sets(&shown));

    // Couch to 5K likewise.
    let (app, mut model) = c25k_after(4);
    set_today(&app, &mut model, POS_MON + 7 * 3 + 4 + EIGHT_WEEKS);
    let days = LoggedDays::new(&model, &RunFacts::new(&model.runs));
    let monday = monday_of(POS_MON + 25 + EIGHT_WEEKS) + 7;
    assert_eq!(week(&app, &model), 5);
    assert_eq!(
        crate::app::logged_days::c25k_weeks_done(&model, &days, monday),
        0
    );
}

/// Moving only the return day in a later week replaces the day entered first; a
/// second break of another length is a break of its own.
#[test]
fn a_corrected_return_day_replaces_the_earlier_one() {
    let returning = |weeks: f64, back: i64| Profile {
        weeks_off: Some(weeks),
        layoff_returned_epoch_day: Some(back),
        ..c25k_profile()
    };
    for (corrected_weeks, expected) in [(10.0, 5), (11.0, 4)] {
        let (app, mut model) = planned_on(c25k_profile(), [], POS_MON);
        // Entered in week 2 as if training had resumed then; it resumed on day 0.
        for w in 0..4 {
            for d in [0, 2, 4] {
                let day = POS_MON + 7 * w + d;
                set_today(&app, &mut model, day);
                if (w, d) == (1, 0) {
                    edit_profile(&app, &mut model, day, returning(10.0, day));
                }
                run_on(&app, &mut model, day);
            }
        }
        let monday = POS_MON + 28;
        set_today(&app, &mut model, monday);
        assert_eq!(week(&app, &model), 4);
        let fixed = returning(corrected_weeks, POS_MON);
        edit_profile(&app, &mut model, monday, fixed);
        assert_eq!(week(&app, &model), expected, "{corrected_weeks} weeks");
    }
}

/// Runs that went on through the break: the plan starts over when the 8 weeks
/// pass, moves on by the runs, and starts over once more when lifting is back.
/// The recovery weeks keep their spacing, and no planned week asks for more than the runs logged so far allow.
#[test]
fn a_hybrid_that_only_runs_starts_over_without_a_jump_in_distance() {
    let p = Profile {
        running_days_per_week: 5,
        lift_days_per_week: Some(2),
        concurrent_goal: ConcurrentGoal::EndurancePriority,
        running_km_per_week: 30.0,
        ..hybrid_profile()
    };
    let (app, mut model) = trained(p, 2);
    let shape = PlanProfile::new(model.profile().expect("a profile")).shape();
    assert!(
        3 * shape.run_days >= 2 * shape.total(),
        "runs alone advance: {shape:?}"
    );
    let load_weeks = PlanProfile::new(model.profile().expect("a profile")).run_load_weeks();
    let mut blocks = Vec::new();
    let mut since_recovery = 2;
    for w in 2..18 {
        let monday = POS_MON + 7 * w;
        set_today(&app, &mut model, monday);
        let at = position_on(&model, monday);
        blocks.push(at.block);
        // running-033: never more load weeks in a row than the cadence, restarts
        // included.
        let pp = PlanProfile::new(model.profile().expect("a profile"));
        since_recovery = if crate::plan::planned_recovery_week(&pp, at, monday) {
            0
        } else {
            since_recovery + 1
        };
        assert!(
            since_recovery <= load_weeks,
            "week {w}: {since_recovery} load weeks"
        );
        let km = planned_km(&app, &model);
        let longest = model
            .runs
            .iter()
            .filter(|r| r.observed_at > (monday - 30) * DAY_SEC)
            .map(|r| r.distance_km)
            .fold(0.0, f64::max);
        let measured: f64 = model
            .runs
            .iter()
            .filter(|r| r.observed_at > (monday - 28) * DAY_SEC)
            .map(|r| r.distance_km)
            .sum::<f64>()
            / 4.0;
        assert!(
            km.iter().all(|k| *k <= longest * 1.1 + 1e-6),
            "week {w}: {km:?} after a longest run of {longest}"
        );
        if matches!(blocks.last(), Some(0)) {
            let total: f64 = km.iter().sum();
            assert!(
                total <= measured.max(30.0) + 0.5,
                "week {w}: {total} km planned over {measured} km a week"
            );
        }
        let strip = app.view(&model).week_plan;
        for s in &strip {
            let run = s.items.iter().any(|i| i.kind == ItemKind::Run);
            if run || (w == 14 && !s.items.is_empty()) {
                set_today(&app, &mut model, s.epoch_day);
                if run {
                    run_on(&app, &mut model, s.epoch_day);
                } else {
                    let _ = app.update(
                        log_set(
                            "Bench press",
                            60.0,
                            8,
                            8.0,
                            s.epoch_day * DAY_SEC + 17 * HOUR,
                        ),
                        &mut model,
                    );
                }
            }
        }
    }
    // The last lift is in week 1, so the limit passes in the middle of week 9,
    // which is finished as it was; lifting is back in week 14.
    assert_eq!(blocks, [2, 3, 4, 5, 6, 7, 8, 9, 0, 1, 2, 3, 4, 0, 1, 2]);
}

#[test]
fn a_plan_without_strength_does_not_start_over_for_lack_of_it() {
    let p = Profile {
        goal_distance: GoalDistance::TenK,
        weekly_sets: 0,
        running_days_per_week: 4,
        running_km_per_week: 30.0,
        ..base_profile()
    };
    // One old lifting session is in the log.
    let old = log_set("Bench press", 60.0, 8, 8.0, (POS_MON - 1) * DAY_SEC);
    let (app, mut model) = planned_on(p, [old], POS_MON);
    for w in 0..12 {
        set_today(&app, &mut model, POS_MON + 7 * w);
        assert_eq!(position_on(&model, POS_MON + 7 * w), PlanWeek::at(w as u32));
        assert_eq!(progress_notes(&app, &model), [""; 0]);
        do_week(&app, &mut model, POS_MON + 7 * w, &[]);
    }
}

#[test]
fn a_race_plan_keeps_its_countdown_while_lifting_starts_over() {
    let p = Profile {
        goal_distance: GoalDistance::HalfMarathon,
        goal_race_epoch_day: Some(POS_MON + 7 * 19 + 6),
        running_days_per_week: 3,
        running_km_per_week: 30.0,
        ..hybrid_profile()
    };
    let (app, mut model) = trained(p.clone(), 6);
    let pp = PlanProfile::new(&p);
    let mut phases = Vec::new();
    for w in 14..20 {
        let monday = POS_MON + 7 * w;
        set_today(&app, &mut model, monday);
        let vm = app.view(&model);
        let program = vm.program.expect("a program");
        assert_eq!((i64::from(program.week), program.weeks_total), (w + 1, 20));
        phases.push(program.phase);
        let at = position_on(&model, monday);
        assert_eq!(at.runs, 6);
        assert_eq!(at.block, 0);
        // The recovery weeks are the ones the plan had before the break.
        assert_eq!(
            crate::plan::planned_recovery_week(&pp, at, monday),
            crate::plan::planned_recovery_week(&pp, PlanWeek::at(6), monday)
        );
        assert_eq!(progress_notes(&app, &model), [LIFTING_RESTART]);
    }
    assert_eq!(phases.last(), Some(&MesoPhase::Taper));
}

/// Couch to 5K moves by its runs alone (RUN-C25K-002): a lifter who kept running
/// keeps the programme week, and a break from both starts both over.
#[test]
fn a_lifter_on_couch_to_5k_restarts_each_side_for_its_own_break() {
    let p = Profile {
        weekly_sets: 12,
        lift_days_per_week: Some(2),
        lift_goal: LiftGoal::Hypertrophy,
        concurrent_goal: ConcurrentGoal::Hypertrophy,
        ..c25k_profile()
    };
    let after = |keeps_running: bool| {
        let (app, mut model) = trained(p.clone(), 2);
        let back = POS_MON + 7 * 11;
        for w in 2..11 {
            for d in [0, 2, 4] {
                if keeps_running && w < 6 {
                    set_today(&app, &mut model, POS_MON + 7 * w + d);
                    run_on(&app, &mut model, POS_MON + 7 * w + d);
                }
            }
        }
        set_today(&app, &mut model, back);
        let days = LoggedDays::new(&model, &RunFacts::new(&model.runs));
        (
            crate::app::logged_days::c25k_weeks_done(&model, &days, back),
            position_on(&model, back).block,
            progress_notes(&app, &model),
        )
    };
    assert_eq!(after(true), (6, 0, vec![LIFTING_RESTART.to_string()]));
    assert_eq!(after(false), (0, 0, vec![BOTH_RESTART.to_string()]));
}

/// A log written before the rule, with its break in the middle, reads by it, and
/// compacting the log changes nothing.
#[test]
fn an_old_log_with_a_long_break_reads_the_same_compacted() {
    let hybrid = Profile {
        effective_from_epoch_day: Some(POS_MON),
        ..hybrid_profile()
    };
    let couch = Profile {
        effective_from_epoch_day: Some(POS_MON),
        ..c25k_profile()
    };
    let returning = Profile {
        weeks_off: Some(10.0),
        effective_from_epoch_day: Some(POS_MON + 35),
        ..c25k_profile()
    };
    let cleared = Profile {
        effective_from_epoch_day: Some(POS_MON + 50),
        ..c25k_profile()
    };
    for (name, first, edits, gap) in [
        ("log break, hybrid", hybrid, vec![], 10),
        ("log break, Couch to 5K", couch.clone(), vec![], 10),
        (
            "declared break",
            couch,
            vec![(35, returning), (50, cleared)],
            0,
        ),
    ] {
        let mut events = vec![
            Event::SetProfile(first),
            Event::GeneratePlan {
                start_epoch_day: POS_MON,
            },
        ];
        for w in (0..5).chain(5 + gap..8 + gap) {
            for d in 0..5 {
                let day = 7 * w + d;
                events.push(set_today_ev(POS_MON + day));
                for (at, p) in &edits {
                    if *at == day || (*at < day && *at > day - 3 && d == 0) {
                        events.push(Event::SetProfile(p.clone()));
                    }
                }
                let at = (POS_MON + day) * DAY_SEC + 17 * HOUR;
                if d % 2 == 0 {
                    events.push(log_run(4.0, 26.0, 70.0, 10.0, at, 0));
                } else if name.contains("hybrid") {
                    events.push(log_set("Bench press", 60.0, 8, 8.0, at));
                }
            }
        }
        events.push(set_today_ev(POS_MON + 7 * (8 + gap)));
        let (_, model) = replay(&events);
        let days = LoggedDays::new(&model, &RunFacts::new(&model.runs));
        let monday = POS_MON + 7 * (8 + gap);
        if name.contains("hybrid") {
            assert_eq!(position_on(&model, monday).block, 3, "{name}");
        } else {
            let done = crate::app::logged_days::c25k_weeks_done(&model, &days, monday);
            assert_eq!(done, 3, "{name}");
        }
        assert_compaction_equivalent(name, events);
    }
}
