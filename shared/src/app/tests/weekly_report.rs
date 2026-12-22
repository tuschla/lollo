//! The weekly running report: an unfinished week is judged against the distance
//! expected of it, hard runs are spaced from start to start across Sunday, and
//! a week that is over is named or left out.

use super::*;

/// Four equal 8 km runs a week for four weeks, then Monday's 8 km of the
/// fifth: the week in progress has one run so far, so its share of "the week"
/// says nothing. The report calls Monday's run a long run at 100 % of the week.
#[test]
fn weekly_report_does_not_judge_shares_of_an_unfinished_week() {
    let app = Engine;
    let mut model = Model::default();
    let mon = monday_of(20_400);
    app.update(Event::SetProfile(running_profile()), &mut model)
        .expect_only_render();
    app.update(set_today_ev(mon + 28), &mut model)
        .expect_only_render();
    for w in 0..4 {
        for d in [0, 2, 4, 6] {
            app.update(
                log_run_at(8.0, 48.0, 0.0, local_at(mon + w * 7 + d, 18, 0, 0)),
                &mut model,
            )
            .expect_only_render();
        }
    }
    app.update(
        log_run_at(8.0, 48.0, 0.0, local_at(mon + 28, 7, 0, 0)),
        &mut model,
    )
    .expect_only_render();
    let report = app.view(&model).weekly_report;
    let texts: Vec<&String> = report.iter().map(|r| &r.summary).collect();
    assert!(
        !texts.iter().any(|t| t.contains("100% of the week")),
        "{texts:#?}"
    );
}

/// Two hard runs started exactly 48 h apart (Tuesday and Thursday 18:00), the
/// second shorter. Runs are stamped at their end, so the check sees 47 h.
#[test]
fn hard_runs_started_48_hours_apart_are_within_the_limits() {
    let app = Engine;
    let mut model = Model::default();
    let mon = monday_of(20_400);
    app.update(Event::SetProfile(running_profile()), &mut model)
        .expect_only_render();
    for (day, km, min) in [(1, 10.0, 60.0), (3, 7.0, 40.0)] {
        let end = local_at(mon + day, 18, 0, 0) + (min * 60.0) as i64;
        app.update(
            with_run_meta(
                log_run_at(km, min, 88.0, end),
                Some(WorkoutType::Tempo),
                None,
                None,
            ),
            &mut model,
        )
        .expect_only_render();
    }
    app.update(set_today_ev(mon + 4), &mut model)
        .expect_only_render();
    let vm = app.view(&model);
    let bad: Vec<&String> = vm
        .weekly_report
        .iter()
        .map(|r| &r.summary)
        .filter(|s| s.contains("outside the hard-run limits"))
        .collect();
    assert!(bad.is_empty(), "{bad:?}");
}

/// A hard run early on Tuesday at UTC+10 and one on Wednesday evening at UTC:
/// 51 h apart, on consecutive dates of their own clocks. The dates place both
/// in this week; the starts space them.
#[test]
fn hard_runs_across_a_trip_are_spaced_by_their_starts() {
    let app = Engine;
    let mut model = Model::default();
    let mon = monday_of(20_400);
    app.update(Event::SetProfile(running_profile()), &mut model)
        .expect_only_render();
    let east = 10 * 3600;
    for (day, hour, offset) in [(1, 1, east), (2, 18, 0)] {
        app.update(
            stamped(
                with_run_meta(
                    log_run_at(8.0, 40.0, 88.0, local_at(mon + day, hour, 0, offset)),
                    Some(WorkoutType::Tempo),
                    None,
                    None,
                ),
                offset,
            ),
            &mut model,
        )
        .expect_only_render();
    }
    app.update(set_today_ev(mon + 4), &mut model)
        .expect_only_render();
    let rows: Vec<String> = app
        .view(&model)
        .weekly_report
        .into_iter()
        .map(|r| r.summary)
        .filter(|s| s.contains("hard session"))
        .collect();
    assert_eq!(rows.len(), 1, "{rows:?}");
    assert!(
        rows[0].starts_with("2 hard sessions this week: within"),
        "{rows:?}"
    );
}

/// Hard runs on Sunday and Monday, 24 h apart.
#[test]
fn back_to_back_hard_days_across_sunday_are_flagged() {
    let app = Engine;
    let mut model = Model::default();
    let mon = monday_of(20_400);
    app.update(Event::SetProfile(running_profile()), &mut model)
        .expect_only_render();
    for day in [6, 7] {
        app.update(
            with_run_meta(
                log_run_at(8.0, 40.0, 88.0, local_at(mon + day, 18, 0, 0)),
                Some(WorkoutType::Tempo),
                None,
                None,
            ),
            &mut model,
        )
        .expect_only_render();
    }
    app.update(set_today_ev(mon + 7), &mut model)
        .expect_only_render();
    let rows: Vec<String> = app
        .view(&model)
        .weekly_report
        .into_iter()
        .map(|r| r.summary)
        .filter(|s| s.contains("hard session"))
        .collect();
    assert!(rows.iter().any(|s| s.contains("outside")), "{rows:?}");
}

/// The last run was five weeks ago. The report still speaks of "this week",
/// beside a session-RPE line that says no run was rated this week.
#[test]
fn weekly_report_does_not_call_an_old_week_this_week() {
    let app = Engine;
    let mut model = Model::default();
    let mon = monday_of(20_400);
    app.update(Event::SetProfile(running_profile()), &mut model)
        .expect_only_render();
    app.update(
        with_run_meta(
            log_run_at(8.0, 40.0, 88.0, local_at(mon, 18, 0, 0)),
            Some(WorkoutType::Tempo),
            Some(7),
            None,
        ),
        &mut model,
    )
    .expect_only_render();
    app.update(set_today_ev(mon + 35), &mut model)
        .expect_only_render();
    let vm = app.view(&model);
    let stale: Vec<&String> = vm
        .weekly_report
        .iter()
        .map(|r| &r.summary)
        .filter(|s| s.contains("this week"))
        .collect();
    assert!(
        stale.is_empty(),
        "{stale:?} / {:?}",
        vm.srpe_load.map(|s| s.summary)
    );
}

fn summaries(model: &Model) -> Vec<String> {
    Engine
        .view(model)
        .weekly_report
        .into_iter()
        .map(|r| r.summary)
        .collect()
}

/// `runs` as (day from the Monday, km, %HRmax, tag) in the week of `mon`.
fn week_of_runs(mon: i64, runs: &[(i64, f64, f64, Option<WorkoutType>)]) -> Vec<Event> {
    runs.iter()
        .map(|&(day, km, hr, tag)| {
            let at = local_at(mon + day, 18, 0, 0);
            with_run_meta(log_run_at(km, km * 6.0, hr, at), tag, None, None)
        })
        .collect()
}

/// Four weeks of four easy 8 km runs, then `this_week`, seen on `day` of the
/// fifth week.
fn after_four_even_weeks(
    this_week: &[(i64, f64, f64, Option<WorkoutType>)],
    day: i64,
) -> Vec<String> {
    let mon = monday_of(20_400);
    let easy = [0, 2, 4, 6].map(|d| (d, 8.0, 70.0, None));
    let mut events = vec![Event::SetProfile(running_profile())];
    for w in 0..4 {
        events.extend(week_of_runs(mon + w * 7, &easy));
    }
    events.extend(week_of_runs(mon + 28, this_week));
    events.push(set_today_ev(mon + 28 + day));
    let (_, model) = replay(&events);
    summaries(&model)
}

/// The first run of a week is a quarter of the usual 32 km, no cut from last
/// week and no verdict on the easy share.
#[test]
fn an_open_week_is_judged_against_the_usual_distance() {
    let rows = after_four_even_weeks(&[(0, 8.0, 70.0, None)], 0);
    let has = |s: &str| rows.iter().any(|r| r.contains(s));
    assert!(
        has("Long run 8.0 km is 25% of your usual 32.0 km week"),
        "{rows:#?}"
    );
    assert!(!has("Week-over-week"), "{rows:#?}");
    let tempo = after_four_even_weeks(&[(0, 3.0, 88.0, Some(WorkoutType::Tempo))], 0);
    assert!(
        !tempo
            .iter()
            .any(|r| r.contains("is over 10%") || r.contains("easy floor")),
        "3 km of tempo is under 10% of 32 km: {tempo:#?}"
    );
}

/// What is already too much for the whole week shows while the week is open.
#[test]
fn an_open_week_still_shows_what_is_already_over() {
    let rows = after_four_even_weeks(
        &[
            (0, 20.0, 70.0, None),
            (1, 16.0, 88.0, Some(WorkoutType::Tempo)),
        ],
        1,
    );
    let has = |s: &str| rows.iter().any(|r| r.contains(s));
    assert!(
        has("over the increase cap; hold or trim next week"),
        "{rows:#?}"
    );
    assert!(
        has("Threshold running 16.0 km is over 10% of the week's distance"),
        "{rows:#?}"
    );
    assert!(has("below the ~80% easy floor"), "{rows:#?}");
}

/// With a plan the open week's shares are taken from the planned distance.
#[test]
fn an_open_week_with_a_plan_is_judged_against_the_plan() {
    let (app, mut model) = planned_on(running_profile(), [], POS_MON);
    app.update(
        log_run_at(3.0, 18.0, 70.0, local_at(POS_MON, 18, 0, 0)),
        &mut model,
    )
    .expect_only_render();
    let planned = app
        .view(&model)
        .run_progress
        .expect("progress")
        .planned_weekly_km;
    assert!(planned > 3.0, "a planned week: {planned}");
    let rows = summaries(&model);
    let of = format!("of the {planned:.1} km planned this week");
    assert!(rows.iter().any(|r| r.contains(&of)), "{rows:#?}");
}

/// The first run ever has no week to be a share of.
#[test]
fn a_first_run_without_a_known_weekly_distance_gets_no_share() {
    let mon = monday_of(20_400);
    let mut events = week_of_runs(mon, &[(0, 5.0, 70.0, None)]);
    events.push(set_today_ev(mon));
    let (_, model) = replay(&events);
    let rows = summaries(&model);
    assert!(!rows.iter().any(|r| r.contains("Long run")), "{rows:#?}");
}

/// Until this week has a run, the report describes last week and says so.
#[test]
fn last_weeks_report_names_last_week() {
    let rows = after_four_even_weeks(&[(0, 8.0, 88.0, Some(WorkoutType::Tempo))], 7);
    assert!(
        rows.iter()
            .any(|r| r.starts_with("1 hard session last week")),
        "{rows:#?}"
    );
    assert!(!rows.iter().any(|r| r.contains("this week")), "{rows:#?}");
}

/// Every row of the report read on day `today` after `runs` of
/// `(day, km, %HRmax)`.
fn report_rows(runs: &[(i64, f64, f64)], today: i64) -> Vec<String> {
    let app = Engine;
    let mut model = Model::default();
    app.update(Event::SetProfile(running_profile()), &mut model)
        .expect_only_render();
    for &(day, km, hr) in runs {
        app.update(
            log_run_at(km, km * 7.0, hr, local_at(day, 18, 0, 0)),
            &mut model,
        )
        .expect_only_render();
    }
    app.update(set_today_ev(today), &mut model)
        .expect_only_render();
    app.view(&model)
        .weekly_report
        .into_iter()
        .map(|r| r.summary)
        .collect()
}

const COUNTING_NOTE: &str = "count time in each heart-rate zone";

/// A finished week with one run: every share of it is 0 or 100 %, so none is
/// stated, and neither is how shares are counted.
#[test]
fn a_week_of_one_run_states_no_shares() {
    let mon = monday_of(20_400);
    let rows = report_rows(&[(mon + 1, 8.0, 70.0)], mon + 8);
    assert!(
        !rows
            .iter()
            .any(|r| r.contains("% of") || r.contains(COUNTING_NOTE)),
        "{rows:#?}"
    );
}

/// The note on counting heart-rate zones stands above a share taken from them,
/// and only there.
#[test]
fn the_heart_rate_note_needs_a_heart_rate_share() {
    let mon = monday_of(20_400);
    let runs = |hr: f64| [(mon + 1, 5.0, hr), (mon + 3, 5.0, hr), (mon + 5, 6.0, hr)];
    let without = report_rows(&runs(0.0), mon + 8);
    assert!(without.iter().any(|r| r.contains("% of the week")));
    assert!(
        !without.iter().any(|r| r.contains(COUNTING_NOTE)),
        "{without:#?}"
    );
    let with = report_rows(&runs(70.0), mon + 8);
    let at = |text: &str| with.iter().position(|r| r.contains(text));
    let (note, share) = (at(COUNTING_NOTE), at("Easy (Z1) share"));
    assert!(note.is_some() && note < share, "{with:#?}");
}
