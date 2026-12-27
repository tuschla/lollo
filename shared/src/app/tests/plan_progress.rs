//! What moves the plan on (ADH-PROGRESS-001): which finished weeks count, what
//! a hold, a lighter week, a race or a meet week does to them, the Couch to 5K
//! programme week, and what the plan says about each.

use super::*;
use crate::app::logged_days::{LoggedDays, plan_week_on};
use crate::app::view_types::ItemKind;
use crate::schema::PainKind;

fn send(app: &Engine, model: &mut Model, ev: Event) {
    app.update(ev, model).expect_only_render();
}

pub(super) fn run_on(app: &Engine, model: &mut Model, day: i64) {
    send(
        app,
        model,
        log_run(4.0, 32.0, 70.0, 10.0, day * DAY_SEC + 17 * HOUR, 0),
    );
}

fn sets_on(app: &Engine, model: &mut Model, day: i64) {
    for k in 0..3 {
        send(
            app,
            model,
            log_set(
                "Bench Press",
                60.0,
                8,
                8.0,
                day * DAY_SEC + 17 * HOUR + k * 180,
            ),
        );
    }
}

pub(super) fn c25k_profile() -> Profile {
    Profile {
        goal_distance: GoalDistance::C25k,
        weekly_sets: 0,
        running_days_per_week: 3,
        running_km_per_week: 0.0,
        ..base_profile()
    }
}

/// The first line of each run day in the week strip.
pub(super) fn runs(app: &Engine, model: &Model) -> Vec<String> {
    app.view(model)
        .week_plan
        .iter()
        .filter(|s| s.items.iter().any(|i| i.kind == ItemKind::Run))
        .map(|s| s.items[0].summary.clone())
        .collect()
}

/// The C25K strip of a plan whose first `weeks` weeks were all completed.
pub(super) fn c25k_after(weeks: i64) -> (Engine, Model) {
    let (app, mut model) = planned_on(c25k_profile(), [], POS_MON);
    for w in 0..weeks {
        for d in [0, 2, 4] {
            let day = POS_MON + 7 * w + d;
            set_today(&app, &mut model, day);
            run_on(&app, &mut model, day);
        }
    }
    set_today(&app, &mut model, POS_MON + 7 * weeks);
    (app, model)
}

pub(super) fn hybrid_calis_profile() -> Profile {
    Profile {
        resistance_modality: ResistanceModality::Calisthenics,
        lift_goal: LiftGoal::Hypertrophy,
        concurrent_goal: ConcurrentGoal::Hypertrophy,
        goal_distance: GoalDistance::General,
        weekly_sets: 12,
        running_days_per_week: 2,
        running_km_per_week: 15.0,
        lift_days_per_week: Some(2),
        // Mon, Tue, Thu, Sat.
        training_weekdays: Some(0b0101011),
        ..base_profile()
    }
}

/// Log the planned work of every session in the week of `monday` (each day
/// with today set to it).
pub(super) fn do_week(app: &Engine, model: &mut Model, monday: i64, skip: &[i64]) {
    for d in monday..monday + 7 {
        set_today(app, model, d);
        if skip.contains(&(d - monday)) {
            continue;
        }
        let vm = app.view(model);
        let Some(row) = vm.week_plan.iter().find(|r| r.epoch_day == d).cloned() else {
            continue;
        };
        let mut t = d * DAY_SEC + 17 * HOUR;
        for it in &row.items {
            match row.session_type {
                SessionType::Rest => {}
                _ if it.kind == ItemKind::Run => {
                    let _ = app.update(log_run(5.0, 30.0, 70.0, 10.0, t, 0), model);
                    t += 3600;
                }
                _ => {
                    for _ in 0..it.sets {
                        let ev = if it.timed_hold {
                            cal_hold(&it.exercise, it.hold_high_sec.max(1), 8.0, t)
                        } else {
                            log_set(
                                &it.exercise,
                                it.load_kg.or(it.suggested_load_kg).unwrap_or(0.0),
                                u32::from(it.reps_high.max(1)),
                                8.0,
                                t,
                            )
                        };
                        let _ = app.update(ev, model);
                        t += 180;
                    }
                }
            }
        }
    }
}

#[test]
fn weeks_held_for_an_injury_do_not_advance_couch_to_5k() {
    let (app, mut model) = c25k_after(1);
    let before = runs(&app, &model);
    // Week 2 Monday: injury under care. Cleared five weeks later, no run logged.
    let hurt = POS_MON + 7;
    let injured = Profile {
        health: HealthScreen {
            injury_or_rehab: true,
            ..HealthScreen::default()
        },
        effective_from_epoch_day: Some(hurt),
        ..c25k_profile()
    };
    send(&app, &mut model, Event::SetProfile(injured));
    let back = hurt + 35;
    set_today(&app, &mut model, back);
    let cleared = Profile {
        effective_from_epoch_day: Some(back),
        ..c25k_profile()
    };
    send(&app, &mut model, Event::SetProfile(cleared));
    let after = runs(&app, &model);
    assert_eq!(
        before, after,
        "no run was done, so the programme week must not move"
    );
}

#[test]
fn a_one_day_gate_on_monday_does_not_advance_the_week() {
    let (app, mut model) = c25k_after(1);
    let mon = POS_MON + 7;
    let before = runs(&app, &model);
    let gated = Profile {
        health: HealthScreen {
            acute_illness: true,
            ..HealthScreen::default()
        },
        effective_from_epoch_day: Some(mon),
        ..c25k_profile()
    };
    send(&app, &mut model, Event::SetProfile(gated));
    set_today(&app, &mut model, mon + 1);
    send(
        &app,
        &mut model,
        Event::SetProfile(Profile {
            effective_from_epoch_day: Some(mon + 1),
            ..c25k_profile()
        }),
    );
    set_today(&app, &mut model, mon + 7);
    assert_eq!(before, runs(&app, &model), "no run was done in week 2");
}

#[test]
fn weeks_held_do_not_advance_a_lifting_block() {
    let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
    do_week(&app, &mut model, POS_MON, &[]);
    let hurt = POS_MON + 7;
    set_today(&app, &mut model, hurt);
    let week_before = app.view(&model).program.unwrap().week;
    let injured = Profile {
        health: HealthScreen {
            injury_or_rehab: true,
            ..HealthScreen::default()
        },
        effective_from_epoch_day: Some(hurt),
        ..strength_profile()
    };
    send(&app, &mut model, Event::SetProfile(injured));
    set_today(&app, &mut model, hurt + 28);
    send(
        &app,
        &mut model,
        Event::SetProfile(Profile {
            effective_from_epoch_day: Some(hurt + 28),
            ..strength_profile()
        }),
    );
    let p = app.view(&model).program.unwrap();
    assert_eq!(p.week, week_before);
}

#[test]
fn lifting_does_not_advance_couch_to_5k() {
    let p = Profile {
        weekly_sets: 12,
        lift_days_per_week: Some(3),
        lift_goal: LiftGoal::Hypertrophy,
        concurrent_goal: ConcurrentGoal::Hypertrophy,
        ..c25k_profile()
    };
    let (app, mut model) = planned_on(p, [], POS_MON);
    let strip = app.view(&model).week_plan;
    let is_run = |s: &SessionPlanView| matches!(s.session_type, SessionType::Run(_));
    let lifts: Vec<i64> = strip
        .iter()
        .filter(|s| matches!(s.session_type, SessionType::Lift(_)))
        .map(|s| s.epoch_day)
        .collect();
    let run_days: Vec<i64> = strip
        .iter()
        .filter(|s| is_run(s))
        .map(|s| s.epoch_day)
        .collect();
    let before = runs(&app, &model);
    for w in 0..4 {
        for d in &lifts {
            set_today(&app, &mut model, d + 7 * w);
            sets_on(&app, &mut model, d + 7 * w);
        }
        set_today(&app, &mut model, run_days[0] + 7 * w);
        run_on(&app, &mut model, run_days[0] + 7 * w);
    }
    set_today(&app, &mut model, POS_MON + 28);
    let after = runs(&app, &model);
    assert_eq!(
        before, after,
        "1 of 3 runs a week must repeat the Couch to 5K week"
    );
    // 4 of 6 sessions moved the lifting block on, and the note says what
    // stands still.
    let vm = app.view(&model);
    assert_eq!(vm.program.unwrap().week, 5);
    let c = vm.consistency.unwrap();
    assert!(c.repeating_week);
    assert_eq!(
        c.notes[1].summary,
        "Repeating this Couch to 5K week: last week had 1 of 3 runs."
    );
}

#[test]
fn strength_sets_alone_do_not_advance_a_run_only_couch_to_5k() {
    let (app, mut model) = planned_on(c25k_profile(), [], POS_MON);
    let before = runs(&app, &model);
    for d in [0, 2] {
        set_today(&app, &mut model, POS_MON + d);
        sets_on(&app, &mut model, POS_MON + d);
    }
    set_today(&app, &mut model, POS_MON + 7);
    assert_eq!(before, runs(&app, &model), "no run was done");
}

/// Weights hybrid, 2 lifts + 2 runs. From the deload week on, every lift is
/// done and every run skipped (2 of 4 sessions).
#[test]
fn training_half_the_sessions_does_not_lock_the_deload() {
    let p = Profile {
        resistance_modality: ResistanceModality::Weights,
        lift_goal: LiftGoal::Hypertrophy,
        ..hybrid_calis_profile()
    };
    let base = [
        ("Bench press", 80.0),
        ("Lat pulldown", 60.0),
        ("Romanian deadlift", 90.0),
        ("Hack squat", 100.0),
    ]
    .into_iter()
    .map(|(n, kg)| log_set(n, kg, 8, 8.0, (POS_MON - 2) * DAY_SEC + 17 * HOUR));
    let (app, mut model) = planned_on(p, base, POS_MON);
    for w in 0..5 {
        do_week(&app, &mut model, POS_MON + w * 7, &[]);
    }
    let mut seen = vec![];
    for w in 5..15 {
        let monday = POS_MON + 7 * w;
        set_today(&app, &mut model, monday);
        let vm = app.view(&model);
        let prog = vm.program.unwrap();
        seen.push(prog.phase);
        let run_offsets: Vec<i64> = vm
            .week_plan
            .iter()
            .filter(|s| matches!(s.session_type, SessionType::Run(_)))
            .map(|s| s.epoch_day - monday)
            .collect();
        do_week(&app, &mut model, monday, &run_offsets);
    }
    assert!(
        seen.iter().filter(|p| **p == MesoPhase::Deload).count() <= 2,
        "locked in the deload"
    );
}

#[test]
fn running_three_of_five_does_not_lock_the_recovery_week() {
    let p = Profile {
        goal_distance: GoalDistance::TenK,
        weekly_sets: 0,
        running_days_per_week: 5,
        running_km_per_week: 40.0,
        ..base_profile()
    };
    let (app, mut model) = planned_on(p, [], POS_MON);
    for w in 0..3 {
        do_week(&app, &mut model, POS_MON + 7 * w, &[]);
    }
    let mut seen = vec![];
    for w in 3..9 {
        let monday = POS_MON + 7 * w;
        set_today(&app, &mut model, monday);
        let vm = app.view(&model);
        let prog = vm.program.unwrap();
        let days: Vec<i64> = vm
            .week_plan
            .iter()
            .filter(|s| !s.items.is_empty())
            .map(|s| s.epoch_day - monday)
            .collect();
        seen.push(prog.phase);
        do_week(&app, &mut model, monday, &days[3..]);
    }
    assert!(seen.iter().filter(|p| **p == MesoPhase::Deload).count() <= 2);
}

#[test]
fn a_skipped_deload_week_is_not_followed_by_a_second_light_week() {
    let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
    for w in 0..5 {
        do_week(&app, &mut model, POS_MON + w * 7, &[]);
    }
    let mut phases = vec![];
    for w in 5..12 {
        set_today(&app, &mut model, POS_MON + w * 7);
        let p = app.view(&model).program.unwrap();
        phases.push((p.week, p.phase));
    }
    assert_eq!(phases[0], (6, MesoPhase::Deload));
    // The next block opens on week 1 and waits there: a longer break moves
    // the plan no further.
    assert!(
        phases[1..].iter().all(|p| *p == (1, MesoPhase::Build)),
        "{phases:?}"
    );
    // The week off still prompts for the break once it is over.
    set_today(&app, &mut model, POS_MON + 42);
    let c = app.view(&model).consistency.unwrap();
    assert!(!c.repeating_week);
    assert!(
        c.notes
            .iter()
            .any(|n| n.summary.starts_with("No sessions last week"))
    );
}

#[test]
fn sunday_make_up_is_not_offered_the_day_before_the_same_muscles() {
    let (app, mut model) = planned_on(hybrid_calis_profile(), [], POS_MON);
    for w in 0..5 {
        do_week(&app, &mut model, POS_MON + w * 7, &[]);
    }
    let sunday = POS_MON + 41;
    set_today(&app, &mut model, sunday);
    let vm = app.view(&model);
    let monday_row = vm
        .week_plan
        .iter()
        .find(|s| s.epoch_day == sunday - 6)
        .unwrap();
    assert!(
        !monday_row.move_targets.contains(&sunday),
        "Sunday is offered for Monday's full-body day, one day before next Monday's"
    );
}

#[test]
fn every_offered_move_keeps_48_h_between_same_muscle_days() {
    let mut bad = vec![];
    for (name, p) in [
        ("strength 3d", strength_profile()),
        ("hybrid calis", hybrid_calis_profile()),
        (
            "hypertrophy 4d",
            Profile {
                lift_goal: LiftGoal::Hypertrophy,
                lift_days_per_week: Some(4),
                ..strength_profile()
            },
        ),
        (
            "runner 5d",
            Profile {
                weekly_sets: 0,
                ..sample_profile()
            },
        ),
    ] {
        for skip in 0..7i64 {
            let (app, mut model) = planned_on(p.clone(), [], POS_MON);
            do_week(&app, &mut model, POS_MON, &[]);
            do_week(&app, &mut model, POS_MON + 7, &[skip]);
            let sunday = POS_MON + 13;
            let vm = app.view(&model);
            let (Some(from), Some(next)) = (
                vm.week_plan
                    .iter()
                    .find(|s| s.epoch_day == sunday - 6 + skip),
                vm.next_week_plan.iter().find(|s| s.epoch_day == sunday + 1),
            ) else {
                continue;
            };
            if from.move_targets.contains(&sunday)
                && from.session_type != SessionType::Rest
                && !next.items.is_empty()
            {
                let shared: Vec<_> = from
                    .items
                    .iter()
                    .filter(|i| {
                        next.items
                            .iter()
                            .any(|n| n.exercise == i.exercise && !i.exercise.is_empty())
                    })
                    .map(|i| i.exercise.clone())
                    .collect();
                if !shared.is_empty() {
                    bad.push((name, skip));
                }
            }
        }
    }
    assert!(bad.is_empty(), "{bad:?}");
}

#[test]
fn a_sunday_start_does_not_skip_couch_to_5k_week_one() {
    let (app, mut model) = planned_on(c25k_profile(), [], POS_MON + 6);
    set_today(&app, &mut model, POS_MON + 7);
    let monday = runs(&app, &model);
    let (app1, fresh) = planned_on(c25k_profile(), [], POS_MON);
    assert_eq!(monday, runs(&app1, &fresh), "week 1 was never run");
}

#[test]
fn two_planned_sessions_on_one_day_both_count() {
    let (app, mut model) = planned_on(hybrid_calis_profile(), [], POS_MON);
    // Runs done straight after the lift session of the day before them.
    let strip = app.view(&model).week_plan;
    let mut lift_day = POS_MON;
    for s in strip.iter().filter(|s| !s.items.is_empty()) {
        if matches!(s.session_type, SessionType::Lift(_)) {
            lift_day = s.epoch_day;
            set_today(&app, &mut model, lift_day);
            let mut t = lift_day * DAY_SEC + 17 * HOUR;
            for it in &s.items {
                for _ in 0..it.sets {
                    let ev = if it.timed_hold {
                        cal_hold(&it.exercise, it.hold_high_sec, 8.0, t)
                    } else {
                        log_set(&it.exercise, 0.0, u32::from(it.reps_high), 8.0, t)
                    };
                    send(&app, &mut model, ev);
                    t += 120;
                }
            }
        } else {
            send(
                &app,
                &mut model,
                log_run(8.0, 48.0, 70.0, 10.0, lift_day * DAY_SEC + 20 * HOUR, 0),
            );
        }
    }
    set_today(&app, &mut model, POS_MON + 6);
    let c = app.view(&model).consistency.unwrap();
    let sunday_done = c.this_week_done;
    set_today(&app, &mut model, POS_MON + 7);
    let c = app.view(&model).consistency.unwrap();
    let rec = c.weeks.last().unwrap();
    assert_eq!(
        rec.done, sunday_done,
        "the strip and the week record disagree"
    );
}

#[test]
fn a_fully_done_meet_week_is_not_scored_as_short() {
    let meet = POS_MON + 7 * 3 + 5; // a Saturday
    let p = Profile {
        lift_days_per_week: Some(4),
        meet_epoch_day: Some(meet),
        ..strength_profile()
    };
    let (app, mut model) = planned_on(p, [], POS_MON);
    for w in 0..4 {
        do_week(&app, &mut model, POS_MON + 7 * w, &[]);
    }
    set_today(&app, &mut model, POS_MON + 28);
    let c = app.view(&model).consistency.unwrap();
    assert!(!c.repeating_week);
}

#[test]
fn a_fully_run_midweek_race_week_is_not_scored_as_short() {
    let race = POS_MON + 7 * 8 + 2; // a Wednesday
    let p = Profile {
        goal_distance: GoalDistance::TenK,
        weekly_sets: 0,
        running_days_per_week: 5,
        running_km_per_week: 40.0,
        goal_race_epoch_day: Some(race),
        ..base_profile()
    };
    let (app, mut model) = planned_on(p, [], POS_MON);
    for w in 0..9 {
        do_week(&app, &mut model, POS_MON + 7 * w, &[]);
        if w == 8 {
            run_on(&app, &mut model, race);
        }
    }
    set_today(&app, &mut model, POS_MON + 63);
    let c = app.view(&model).consistency.unwrap();
    assert!(!c.repeating_week);
}

#[test]
fn knee_pain_reported_on_a_rest_day_marks_the_next_leg_session() {
    let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
    do_week(&app, &mut model, POS_MON, &[]);
    let tue = POS_MON + 8;
    set_today(&app, &mut model, tue);
    let mut pain = pain_row(6.0, Some(PainKind::SharpJoint), tue * DAY_SEC + 8 * HOUR);
    pain.pain.as_mut().unwrap().location = Some("Left knee".into());
    send(&app, &mut model, Event::SubmitReadiness(pain));
    let vm = app.view(&model);
    let wed = vm.next_session.unwrap();
    let line = |name: &str| {
        wed.items
            .iter()
            .find(|i| i.exercise == name)
            .map(|i| i.summary.clone())
            .unwrap()
    };
    assert_eq!(line("Back squat"), "Back squat: skip (Left knee pain)");
    assert!(line("Bench press").starts_with("Bench press: 3×5"));

    // Clearing the report takes the mark off again.
    send(
        &app,
        &mut model,
        Event::ResolveHold {
            signal: ReadinessSignal::Pain,
            observed_at: tue * DAY_SEC + 9 * HOUR,
        },
    );
    let wed = app.view(&model).next_session.unwrap();
    assert!(wed.items.iter().all(|i| !i.summary.contains("skip")));
}

#[test]
fn a_lighter_week_label_means_lighter_lifting() {
    let (app, mut model) = planned_on(hybrid_calis_profile(), [], POS_MON);
    let mut rows = vec![];
    for w in 0..6 {
        set_today(&app, &mut model, POS_MON + 7 * w);
        let vm = app.view(&model);
        let sets: u32 = vm
            .week_plan
            .iter()
            .flat_map(|s| &s.items)
            .map(|i| u32::from(i.sets))
            .sum();
        rows.push((vm.program.unwrap().phase, sets));
        do_week(&app, &mut model, POS_MON + 7 * w, &[]);
    }
    let full = rows[0].1;
    assert!(
        rows.iter()
            .all(|(p, s)| *p != MesoPhase::Deload || *s < full)
    );
}

#[test]
fn couch_to_5k_label_does_not_restart_at_week_one() {
    let (app, model) = c25k_after(9);
    let p = app.view(&model).program.unwrap();
    assert_eq!((p.week, p.weeks_total), (9, 9));
}

#[test]
fn leg_cap_by_distance_trims_calisthenics_like_weights() {
    let leg_sets = |km: f64, modality| {
        let p = Profile {
            resistance_modality: modality,
            running_km_per_week: km,
            running_days_per_week: 3,
            lift_days_per_week: Some(2),
            training_weekdays: None,
            ..hybrid_calis_profile()
        };
        let (app, model) = planned_on(p, [], POS_MON);
        app.view(&model)
            .week_plan
            .iter()
            .flat_map(|s| s.items.clone())
            .filter(|i| {
                ["squat", "bridge", "Leg", "deadlift", "leg curl"]
                    .iter()
                    .any(|k| i.exercise.contains(k))
            })
            .map(|i| u32::from(i.sets))
            .sum::<u32>()
    };
    use ResistanceModality::Calisthenics;
    assert!(leg_sets(60.0, Calisthenics) < leg_sets(30.0, Calisthenics));
}

/// One held day does not decide the week: the sessions done on its other days
/// count, and a week cut short by the hold is not called a repeat.
#[test]
fn a_week_held_on_monday_counts_what_was_done_after() {
    let gate_monday = |runs_done: i64| {
        let (app, mut model) = c25k_after(1);
        let mon = POS_MON + 7;
        let ill = HealthScreen {
            acute_illness: true,
            ..HealthScreen::default()
        };
        for (health, day) in [(ill, mon), (HealthScreen::default(), mon + 1)] {
            set_today(&app, &mut model, day);
            let p = Profile {
                health,
                effective_from_epoch_day: Some(day),
                ..c25k_profile()
            };
            send(&app, &mut model, Event::SetProfile(p));
        }
        for d in 0..runs_done {
            set_today(&app, &mut model, mon + 2 + 2 * d);
            run_on(&app, &mut model, mon + 2 + 2 * d);
        }
        set_today(&app, &mut model, mon + 7);
        let vm = app.view(&model);
        let c = vm.consistency.unwrap();
        (vm.program.unwrap().week, c.repeating_week, c.share_pct)
    };
    assert_eq!(gate_monday(2).0, 3, "2 of 3 runs finish week 2");
    assert_eq!(gate_monday(1), (2, false, Some(100)));
}

/// A race date places the recovery weeks by the calendar, so a break crosses
/// several of them; none may move the runs on. Past 8 weeks the lifting block starts
/// over (Table 3.4b).
#[test]
fn a_long_break_does_not_advance_a_dated_race_plan() {
    let p = Profile {
        goal_distance: GoalDistance::HalfMarathon,
        goal_race_epoch_day: Some(POS_MON + 7 * 30 + 6),
        running_days_per_week: 2,
        running_km_per_week: 20.0,
        lift_goal: LiftGoal::Hypertrophy,
        concurrent_goal: ConcurrentGoal::Hypertrophy,
        lift_days_per_week: Some(2),
        weekly_sets: 12,
        ..base_profile()
    };
    let (app, mut model) = planned_on(p, [], POS_MON);
    do_week(&app, &mut model, POS_MON, &[]);
    for w in 1..14 {
        set_today(&app, &mut model, POS_MON + 7 * w);
        let days = LoggedDays::new(&model, &RunFacts::new(&model.runs));
        let at = plan_week_on(&model, &days, POS_MON + 7 * w).expect("a plan week");
        // The last lift falls in week 0, so the ninth Monday after it is past
        // the 8 weeks.
        let block = if w < 9 { 1 } else { 0 };
        assert_eq!((at.runs, at.block), (1, block), "week {w}");
    }
}

/// Moving Monday's session inside this week leaves next Monday's in place, so
/// Sunday stays closed to every session that trains the same muscles.
#[test]
fn a_moved_monday_session_does_not_open_sunday() {
    let p = Profile {
        lift_days_per_week: Some(2),
        ..strength_profile()
    };
    let (app, mut model) = planned_on(p, [], POS_MON);
    let second = (POS_MON + 1..POS_MON + 7)
        .find(|&d| !day_row(&app, &model, d).items.is_empty())
        .expect("a second lift day");
    let to = day_row(&app, &model, POS_MON).move_targets[0];
    send(
        &app,
        &mut model,
        Event::MoveSession {
            from_epoch_day: POS_MON,
            to_epoch_day: to,
        },
    );
    assert!(day_row(&app, &model, POS_MON).items.is_empty(), "moved");
    let targets = day_row(&app, &model, second).move_targets;
    assert!(!targets.contains(&(POS_MON + 6)), "{targets:?}");
}

/// The card counts a week the same way on its last day and after it: here one
/// curl set on each of three training days, or a plan started mid-week.
#[test]
fn a_finished_week_keeps_the_count_it_ended_on() {
    for start in [POS_MON, POS_MON + 2] {
        let (app, mut model) = planned_on(strength_profile(), [], start);
        let days: Vec<i64> = app
            .view(&model)
            .week_plan
            .iter()
            .filter(|s| s.session_type != SessionType::Rest && s.epoch_day >= start)
            .map(|s| s.epoch_day)
            .collect();
        for &d in &days {
            set_today(&app, &mut model, d);
            send(
                &app,
                &mut model,
                log_set("Biceps Curl", 10.0, 10, 7.0, local_at(d, 18, 0, 0)),
            );
        }
        let card = |model: &Model| app.view(model).consistency.expect("card");
        set_today(&app, &mut model, POS_MON + 6);
        let sunday = card(&model);
        set_today(&app, &mut model, POS_MON + 7);
        let monday = card(&model);
        let last = monday.weeks.last().expect("a finished week");
        assert_eq!(
            (sunday.this_week_done, sunday.this_week_planned),
            (last.done, last.planned),
            "started on {start}"
        );
        assert_eq!(usize::from(last.done), days.len());
    }
}

/// A session under way is not counted before it is finished.
#[test]
fn todays_session_counts_once_it_is_done() {
    let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
    let first = &day_row(&app, &model, POS_MON).items[0];
    let set = log_set(&first.exercise, 60.0, 5, 7.0, local_at(POS_MON, 18, 0, 0));
    send(&app, &mut model, set);
    let c = app.view(&model).consistency.expect("card");
    assert_eq!(c.this_week_done, 0);
}

/// One run after a Sunday start is one of the three week 1 asks for.
#[test]
fn one_run_after_a_sunday_start_does_not_finish_couch_to_5k_week_one() {
    let sunday = POS_MON + 6;
    let (app, mut model) = planned_on(c25k_profile(), [], sunday);
    let first = runs(&app, &model)[0].clone();
    run_on(&app, &mut model, sunday);
    set_today(&app, &mut model, sunday + 1);
    assert_eq!(runs(&app, &model), vec![first; 3]);
}

/// A break of up to 8 weeks leaves Couch to 5K at the week it had reached, so
/// the card promises no lighter restart; next to it, only the lifting restarts lighter.
#[test]
fn no_lighter_restart_is_promised_for_couch_to_5k() {
    let note = |p: Profile| {
        let (app, mut model) = planned_on(p, [], POS_MON);
        set_today(&app, &mut model, POS_MON + 7);
        let notes = app.view(&model).consistency.expect("card").notes;
        notes
            .into_iter()
            .map(|n| n.summary)
            .find(|s| s.contains("restarts lighter"))
    };
    assert_eq!(note(c25k_profile()), None);
    let with_lifting = Profile {
        weekly_sets: 12,
        ..c25k_profile()
    };
    assert!(note(with_lifting).is_some_and(|s| s.contains("so your lifting restarts lighter")));
    assert!(note(strength_profile()).is_some_and(|s| s.contains("so the plan restarts lighter")));
}

/// A race plan places its recovery weeks by the calendar; they are lighter weeks
/// like any other.
#[test]
fn a_race_recovery_week_is_marked_lighter() {
    let p = Profile {
        goal_distance: GoalDistance::HalfMarathon,
        weekly_sets: 0,
        running_days_per_week: 4,
        running_km_per_week: 30.0,
        goal_race_epoch_day: Some(POS_MON + 7 * 14 + 6),
        ..base_profile()
    };
    let (app, mut model) = planned_on(p, [], POS_MON);
    let mut lighter_weeks = 0;
    for w in 0..10 {
        set_today(&app, &mut model, POS_MON + 7 * w);
        let vm = app.view(&model);
        let lighter = vm.this_week.expect("this week").lighter;
        let phase = vm.program.expect("a program").phase;
        assert_eq!(lighter, phase == MesoPhase::Deload, "week {}", w + 1);
        lighter_weeks += u32::from(lighter);
        do_week(&app, &mut model, POS_MON + 7 * w, &[]);
    }
    assert!(lighter_weeks >= 2, "{lighter_weeks}");
}

/// A run recovery week whose lifting stays full is a week of training: left out,
/// it is repeated (12-adherence.md:42).
#[test]
fn an_idle_week_of_full_lifting_is_repeated() {
    let p = Profile {
        lift_goal: LiftGoal::Hypertrophy,
        concurrent_goal: ConcurrentGoal::Hypertrophy,
        goal_distance: GoalDistance::General,
        weekly_sets: 14,
        running_days_per_week: 2,
        running_km_per_week: 15.0,
        lift_days_per_week: Some(3),
        ..base_profile()
    };
    let (app, mut model) = planned_on(p, [], POS_MON);
    for w in 0..3 {
        do_week(&app, &mut model, POS_MON + 7 * w, &[]);
    }
    set_today(&app, &mut model, POS_MON + 21);
    let vm = app.view(&model);
    assert!(!vm.this_week.expect("this week").lighter);
    let week = vm.program.expect("a program").week;
    set_today(&app, &mut model, POS_MON + 28);
    let vm = app.view(&model);
    assert_eq!(vm.program.expect("a program").week, week);
    assert!(vm.consistency.expect("card").repeating_week);
}

#[test]
fn a_finished_couch_to_5k_is_not_a_repeat() {
    let (app, model) = c25k_after(9);
    assert_eq!(app.view(&model).this_week.expect("this week").attempts, 1);
}
