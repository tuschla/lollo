//! The figures and day lines behind the session, week, block and history
//! drawings.

use super::*;
use crate::app::view_types::{BlockView, WeekTraceView, WorkKind};
use crate::app::{BestKind, SessionPlanView};
use crate::individualization::ProgressionCadence;

const MON: i64 = POS_MON;

/// Log everything `day`'s row plans, a set every 3 minutes from 18:00: lifts at
/// the planned load with the reps left asked for, a run at its distance.
fn do_as_planned(app: &Engine, model: &mut Model, day: &SessionPlanView) {
    let mut at = local_at(day.epoch_day, 18, 0, 0);
    let mut id = day.epoch_day as u64 * 1_000;
    for it in &day.items {
        if it.is_run() {
            let km = it.run_head_km.unwrap_or(5.0);
            app.update(log_run_at(km, km * 6.0, 70.0, at), model)
                .expect_only_render();
            continue;
        }
        for _ in 0..it.sets {
            id += 1;
            let kg = it.load_kg.or(it.suggested_load_kg).unwrap_or(40.0);
            let ev = log_set(
                &it.exercise,
                kg,
                u32::from(it.reps_low),
                it.target_rpe.unwrap_or(8.0),
                at,
            );
            app.update(with_entry_id(ev, id), model)
                .expect_only_render();
            at += 180;
        }
    }
}

fn block(app: &Engine, model: &Model) -> BlockView {
    app.view(model).block.expect("a plan has a block")
}

fn intermediate() -> Profile {
    Profile {
        progression_cadence: ProgressionCadence::WeekToWeek,
        ..strength_profile()
    }
}

fn squat_history() -> [Event; 1] {
    [log_set("Back squat", 120.0, 3, 8.0, (MON - 3) * DAY_SEC)]
}

/// Kinds and sizes of a week's planned days.
fn planned(w: &WeekTraceView) -> Vec<Option<(crate::schema::SessionType, u16)>> {
    w.days
        .iter()
        .map(|d| d.planned.as_ref().map(|p| (p.session_type, p.sets)))
        .collect()
}

/// Do every session of the week from `monday` as its own morning plans it.
fn do_week(app: &Engine, model: &mut Model, monday: i64) {
    for day in monday..monday + 7 {
        set_today(app, model, day);
        let row = day_row(app, model, day);
        do_as_planned(app, model, &row);
    }
}

/// A lifter whose exercises are in the log and who does every session meets,
/// week by week, the days and set counts the block showed before, the lighter
/// week included.
#[test]
fn the_weeks_ahead_come_as_the_block_showed_them() {
    let hypertrophy = Profile {
        lift_goal: LiftGoal::Hypertrophy,
        ..intermediate()
    };
    let hybrid = Profile {
        running_days_per_week: 3,
        running_km_per_week: 25.0,
        ..intermediate()
    };
    for (what, profile) in [
        ("strength", intermediate()),
        ("hypertrophy", hypertrophy),
        ("hybrid", hybrid),
        ("calisthenics", calisthenics_profile()),
    ] {
        let (app, mut model) = planned_on(profile, squat_history(), MON);
        let first = block(&app, &model);
        let weeks = first.weeks_total;
        let numbers: Vec<_> = first.weeks.iter().map(|w| w.number).collect();
        assert_eq!(numbers, (1..=weeks).map(Some).collect::<Vec<_>>(), "{what}");
        do_week(&app, &mut model, MON);
        set_today(&app, &mut model, MON + 7);
        let shown = block(&app, &model);
        for (k, w) in shown.weeks.iter().enumerate().skip(1) {
            let monday = MON + 7 * k as i64;
            assert_eq!(w.monday_epoch_day, monday);
            set_today(&app, &mut model, monday);
            let now = app.view(&model).this_week.unwrap();
            assert_eq!(now.number, Some(k as u8 + 1), "{what}");
            assert_eq!(w.lighter, now.lighter);
            assert_eq!(planned(w), planned(&now), "{what}, week {}", k + 1);
            do_week(&app, &mut model, monday);
        }
        let end = block(&app, &model);
        assert_eq!((end.week, end.weeks.len()), (weeks, usize::from(weeks)));
        for w in &end.weeks {
            assert_eq!(w.attempts, 1);
            assert!(w.sessions_done > 0 && w.sessions_done == w.sessions_planned);
        }
    }
}

/// A later run states its kind and no distance; this week's states both.
#[test]
fn a_run_in_a_later_week_has_no_distance() {
    let (app, model) = planned_on(running_profile(), [], MON);
    let b = block(&app, &model);
    let runs = |w: &WeekTraceView| -> Vec<(f64, String)> {
        w.days
            .iter()
            .filter_map(|d| d.planned.as_ref())
            .map(|p| (p.km, p.label.clone()))
            .collect()
    };
    assert_eq!(b.weeks.len(), usize::from(b.weeks_total));
    assert!(
        runs(&b.weeks[0])
            .iter()
            .all(|(km, l)| *km > 0.0 && l.ends_with(" km"))
    );
    let last = runs(b.weeks.last().unwrap());
    assert!(!last.is_empty());
    assert!(last.iter().all(|(km, l)| *km == 0.0 && l.is_empty()));
}

/// A week short of its sessions is repeated: one row, its second try, and the
/// weeks ahead move back.
#[test]
fn a_repeated_week_keeps_one_row() {
    let (app, mut model) = planned_on(intermediate(), squat_history(), MON);
    let row = day_row(&app, &model, MON);
    do_as_planned(&app, &mut model, &row);
    set_today(&app, &mut model, MON + 7);
    // The first plan week always counts, so the second one is left short.
    set_today(&app, &mut model, MON + 14);
    let b = block(&app, &model);
    let rows: Vec<_> = b
        .weeks
        .iter()
        .map(|w| (w.number.unwrap(), w.attempts, w.monday_epoch_day - MON))
        .collect();
    let now = b.weeks.iter().position(|w| w.current).unwrap();
    assert_eq!(rows.len(), 6, "{rows:?}");
    assert_eq!(rows[now].1, 3, "two short weeks, then this one: {rows:?}");
    assert_eq!(rows[now].2, 14);
    assert_eq!(rows[now + 1], (rows[now].0 + 1, 0, 21));
}

/// Moving next week's session moves it in the block too.
#[test]
fn the_block_shows_a_moved_session_on_its_new_day() {
    let (app, mut model) = planned_on(intermediate(), squat_history(), MON);
    let vm = app.view(&model);
    let (from, to) = vm
        .next_week_plan
        .iter()
        .find_map(|s| Some((s.epoch_day, *s.move_targets.first()?)))
        .expect("a movable session next week");
    let before = vm.block.unwrap().weeks[1].clone();
    app.update(
        Event::MoveSession {
            from_epoch_day: from,
            to_epoch_day: to,
        },
        &mut model,
    )
    .expect_only_render();
    let after = block(&app, &model).weeks[1].clone();
    let on = |w: &WeekTraceView, day: i64| planned(w)[(day - MON - 7) as usize];
    assert_eq!(on(&after, from), None);
    assert_eq!(on(&after, to), on(&before, from));
}

/// Fever holds every day ahead: the block keeps the finished work and plans
/// nothing. An athlete under 18 has no block, and this week shows what was
/// logged.
#[test]
fn a_hold_empties_the_days_ahead_and_under_18_there_is_no_block() {
    let first_day_done = || {
        let (app, mut model) = planned_on(intermediate(), squat_history(), MON);
        let row = day_row(&app, &model, MON);
        do_as_planned(&app, &mut model, &row);
        (app, model)
    };
    let (app, mut model) = first_day_done();
    app.update(
        Event::SubmitReadiness(ReadinessInput {
            observed_at: local_at(MON, 20, 0, 0),
            ..input(ReadinessSignal::Illness, 2.0)
        }),
        &mut model,
    )
    .expect_only_render();
    let b = block(&app, &model);
    assert!(
        b.weeks[1..]
            .iter()
            .all(|w| w.days.iter().all(|d| d.planned.is_none()))
    );
    assert_eq!(b.weeks[0].days[0].done.len(), 1);

    let (app, mut youth) = first_day_done();
    app.update(
        Event::SetProfile(Profile {
            age_years: Some(16.0),
            ..intermediate()
        }),
        &mut youth,
    )
    .expect_only_render();
    let vm = app.view(&youth);
    assert!(vm.block.is_none() && vm.session_done.is_none());
    let week = vm.this_week.unwrap();
    assert!(week.days.iter().all(|d| d.planned.is_none()));
    assert_eq!(week.days[0].done[0].kind, WorkKind::Lift);
}

/// Without a plan the week still shows the logged work, sized in the
/// profile's unit.
#[test]
fn the_week_without_a_plan_shows_the_logged_work() {
    let app = Engine;
    let mut model = Model::default();
    assert!(app.view(&model).this_week.is_none(), "no clock, no week");
    app.update(
        Event::SetProfile(Profile {
            distance_unit: Some(DistanceUnit::Mi),
            ..running_profile()
        }),
        &mut model,
    )
    .expect_only_render();
    set_today(&app, &mut model, MON + 3);
    app.update(
        log_run_at(8.0, 48.0, 70.0, local_at(MON + 1, 18, 0, 0)),
        &mut model,
    )
    .expect_only_render();
    for _ in 0..2 {
        app.update(
            log_set("Row", 40.0, 8, 8.0, local_at(MON + 1, 19, 0, 0)),
            &mut model,
        )
        .expect_only_render();
    }
    // Last Sunday and a mis-dated later day are not this week's work.
    app.update(
        log_run_at(9.0, 48.0, 70.0, local_at(MON - 1, 18, 0, 0)),
        &mut model,
    )
    .expect_only_render();
    app.update(
        log_run_at(9.0, 48.0, 70.0, local_at(MON + 5, 18, 0, 0)),
        &mut model,
    )
    .expect_only_render();
    let vm = app.view(&model);
    assert!(vm.block.is_none());
    let w = vm.this_week.unwrap();
    assert_eq!((w.monday_epoch_day, w.number, w.current), (MON, None, true));
    assert_eq!(w.done_label, "5 mi");
    let done: Vec<Vec<&str>> = w
        .days
        .iter()
        .map(|d| d.done.iter().map(|x| x.label.as_str()).collect())
        .collect();
    let none: Vec<&str> = Vec::new();
    let mut want = vec![none; 7];
    want[1] = vec!["2 sets", "5 mi"];
    assert_eq!(done, want);
}

/// The finished session: sets of planned, weight moved, first to last set and
/// the new best over the old one, its date and trend.
#[test]
fn a_finished_session_has_its_figures_and_bests() {
    let history: Vec<Event> = [(30, 100.0), (20, 105.0), (10, 110.0)]
        .into_iter()
        .map(|(back, kg)| log_set("Back squat", kg, 5, 8.0, local_at(MON - back, 18, 0, 0)))
        .collect();
    let (app, mut model) = planned_on(intermediate(), history, MON);
    let row = day_row(&app, &model, MON);
    do_as_planned(&app, &mut model, &row);
    let at = local_at(MON, 17, 0, 0);
    app.update(log_set("Back squat", 120.0, 5, 8.0, at), &mut model)
        .expect_only_render();
    let vm = app.view(&model);
    let done = vm.session_done.expect("everything planned is logged");
    let sets: u16 = row.items.iter().map(|it| u16::from(it.sets)).sum();
    // One squat set more than planned.
    assert_eq!((done.sets_done, done.sets_planned), (sets + 1, sets));
    let kg: f64 = vm
        .lifts
        .iter()
        .filter(|l| l.observed_at >= at)
        .map(|l| l.tonnage_kg)
        .sum();
    assert_eq!(done.lifted.as_ref().unwrap().value, kg.round());
    assert_eq!(done.minutes, Some(60 + 3 * (u32::from(sets) - 1)));

    let best = &done.bests[0];
    assert_eq!(best.best.kind, BestKind::EstimatedMax);
    assert_eq!(best.best.exercise, "Back squat");
    assert_eq!(
        (best.best.value.text.as_str(), best.best.prior.text.as_str()),
        ("148", "135.7")
    );
    assert_eq!(best.best.difference, "12.3 kg");
    assert_eq!(best.best.prior_observed_at, local_at(MON - 10, 18, 0, 0));
    let days: Vec<i64> = best.series.iter().map(|p| p.epoch_day - MON).collect();
    assert_eq!(days, [-30, -20, -10, 0]);
    assert_eq!(best.series.last().unwrap().value, best.best.value.value);
    assert!(best.evidence.is_some() && best.why.is_some());
}

/// Two bests on one lift in a session are one fact: the last value over the
/// best from before the session.
#[test]
fn a_best_beaten_twice_in_a_session_keeps_the_old_value() {
    let (app, mut model) = planned_on(
        intermediate(),
        [log_set(
            "Back squat",
            100.0,
            5,
            8.0,
            local_at(MON - 10, 18, 0, 0),
        )],
        MON,
    );
    let row = day_row(&app, &model, MON);
    for kg in [110.0, 120.0] {
        app.update(
            log_set("Back squat", kg, 5, 8.0, local_at(MON, 17, 0, 0)),
            &mut model,
        )
        .expect_only_render();
    }
    do_as_planned(&app, &mut model, &row);
    let done = app.view(&model).session_done.unwrap();
    let squat: Vec<_> = done
        .bests
        .iter()
        .filter(|b| b.best.exercise == "Back squat")
        .collect();
    assert_eq!(squat.len(), 1);
    assert_eq!(squat[0].best.value.text, "148");
    assert_eq!(squat[0].best.prior.text, "123.3");
}

/// A session across midnight is one session, its exercises counted in the
/// order first done.
#[test]
fn lift_sessions_count_sets_per_exercise() {
    let app = Engine;
    let mut model = Model::default();
    let start = local_at(MON, 23, 40, 0);
    for (i, (ex, kg)) in [
        ("Bench press", 80.0),
        ("Row", 60.0),
        ("bench press", 80.0),
        ("Pull-up", 0.0),
    ]
    .into_iter()
    .enumerate()
    {
        app.update(log_set(ex, kg, 10, 8.0, start + i as i64 * 600), &mut model)
            .expect_only_render();
    }
    app.update(
        log_set("Pull-up", 0.0, 8, 8.0, local_at(MON + 2, 18, 0, 0)),
        &mut model,
    )
    .expect_only_render();
    let s = app.view(&model).lift_sessions;
    assert_eq!(s.len(), 2);
    let counts: Vec<(&str, u16)> = s[0]
        .exercises
        .iter()
        .map(|e| (e.exercise.as_str(), e.sets))
        .collect();
    assert_eq!(counts, [("Bench press", 2), ("Row", 1), ("Pull-up", 1)]);
    assert_eq!(
        (s[0].epoch_day, s[0].sets, s[0].minutes),
        (MON, 4, Some(30))
    );
    assert_eq!((s[0].first_at, s[0].last_at), (start, start + 1800));
    assert_eq!(s[0].lifted.as_ref().unwrap().text, "2\u{202f}200");
    assert_eq!((&s[1].lifted, s[1].minutes), (&None, None));
}

fn route_of(track: Vec<GpsPoint>) -> Vec<u16> {
    let app = Engine;
    let mut model = Model::default();
    app.update(log_run_track(track, 70.0, 0.0, 9_000, 1), &mut model)
        .expect_only_render();
    app.view(&model).runs[0].route.clone()
}

/// A winding loop, `r` degrees across, around `(lat, lon)`.
fn loop_track(lat: f64, lon: f64, r: f64) -> Vec<GpsPoint> {
    (0..=600)
        .map(|i| {
            let a = f64::from(i) / 600.0 * std::f64::consts::TAU;
            let r = r * (1.0 + 0.2 * (5.0 * a).sin());
            GpsPoint {
                lat: lat + r * a.sin(),
                lon: lon + r * a.cos() / lat.to_radians().cos(),
                observed_at: 1_000 + i64::from(i) * 6,
                accuracy_m: 5.0,
            }
        })
        .collect()
}

/// The thumbnail is the route's shape: in the box, at most 40 points, and the
/// same wherever on the parallel and however long the run was, so it carries no
/// place.
#[test]
fn a_route_thumbnail_has_the_shape_and_no_place() {
    let route = route_of(loop_track(48.0, 11.0, 0.01));
    assert!(route.len() > 40 && route.len() <= 80, "{}", route.len());
    assert!(route.iter().all(|v| *v <= 1000));
    let (x, y): (Vec<u16>, Vec<u16>) = route.chunks(2).map(|p| (p[0], p[1])).unzip();
    let span = |v: &[u16]| v.iter().max().unwrap() - v.iter().min().unwrap();
    assert!(
        span(&x).max(span(&y)) >= 990,
        "the longer side fills the box"
    );
    assert_eq!(route_of(loop_track(48.0, -120.0, 0.01)), route);
    // It starts at the loop's east end and first runs north: y goes down.
    assert!(x[0] > 800 && y[1] < y[0], "{route:?}");
}

/// A straight run is two points; a hand-entered one has no route.
#[test]
fn a_straight_run_is_two_points() {
    let track = north_track(48.0, 1_000, 5, std::iter::repeat_n(15.0, 200), 5.0);
    assert_eq!(route_of(track), [500, 1000, 500, 0]);
    let app = Engine;
    let mut model = Model::default();
    app.update(log_run_at(5.0, 30.0, 70.0, 9_000), &mut model)
        .expect_only_render();
    assert!(app.view(&model).runs[0].route.is_empty());
}

/// One set before work and the session after it: the minutes are the session's,
/// on the finish screen and in the history.
#[test]
fn a_set_before_work_does_not_stretch_the_session() {
    let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
    let items = day_row(&app, &model, POS_MON).items;
    let mut log = |ev: Event| app.update(ev, &mut model).expect_only_render();
    let at = POS_MON * DAY_SEC;
    log(log_set("Biceps Curl", 10.0, 10, 7.0, at + 7 * HOUR));
    let mut t = at + 18 * HOUR;
    for it in &items {
        for _ in 0..it.sets {
            log(log_set(&it.exercise, 60.0, u32::from(it.reps_high), 8.0, t));
            t += 180;
        }
    }
    let session = ((t - 180 - at - 18 * HOUR) / 60) as u32;
    let vm = app.view(&model);
    assert_eq!(
        vm.session_done.expect("a finished session").minutes,
        Some(session)
    );
    assert_eq!(vm.lift_sessions[0].minutes, Some(session));
}
