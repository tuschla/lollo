//! New bests: one definition for the set, the session and the takeaway, with
//! and without external load.

use super::*;
use crate::app::BestKind;

/// Each set as `(exercise, kg, reps, hold, day)`, logged at 18:00 and a minute
/// apart, RPE 8.
fn logged(sets: &[(&str, f64, u32, Option<u16>, i64)]) -> (Engine, Model) {
    let app = Engine;
    let mut model = Model::default();
    let last = sets.iter().map(|s| s.4).max().unwrap_or(0);
    set_today(&app, &mut model, last);
    for (i, &(exercise, kg, reps, hold, day)) in sets.iter().enumerate() {
        let at = local_at(day, 18, 0, 0) + i as i64 * 60;
        let ev = match hold {
            Some(sec) => cal_hold(exercise, sec, 8.0, at),
            None => log_set(exercise, kg, reps, 8.0, at),
        };
        app.update(with_entry_id(ev, i as u64 + 1), &mut model)
            .expect_only_render();
    }
    (app, model)
}

/// The best of each logged set as `(kind, value, prior, difference)`.
fn bests(app: &Engine, model: &Model) -> Vec<Option<(BestKind, String, String, String)>> {
    app.view(model)
        .lifts
        .into_iter()
        .map(|l| {
            l.best
                .map(|b| (b.kind, b.value.text, b.prior.text, b.difference))
        })
        .collect()
}

fn some(
    kind: BestKind,
    value: &str,
    prior: &str,
    diff: &str,
) -> Option<(BestKind, String, String, String)> {
    Some((kind, value.into(), prior.into(), diff.into()))
}

/// After 100 days off, a set above the last 90 days' (empty) best but under the
/// all-time one: no surface calls it a new best.
#[test]
fn a_gain_on_the_last_90_days_is_no_new_best_below_the_all_time_one() {
    let (app, model) = logged(&[
        ("Back squat", 140.0, 5, None, 400),
        ("Back squat", 100.0, 5, None, 590),
        ("Back squat", 115.0, 5, None, 600),
    ]);
    assert_eq!(bests(&app, &model), [None, None, None]);
    let fb = app.view(&model).feedback.expect("the gain is named");
    assert!(fb.message.starts_with("Gain"), "{}", fb.message);
    assert!(!fb.message.contains("New best"), "{}", fb.message);
}

/// The set card and the takeaway agree on the gain that is a best on both
/// counts.
#[test]
fn an_all_time_best_is_a_new_best_on_the_set_and_in_the_takeaway() {
    let (app, model) = logged(&[
        ("Back squat", 100.0, 5, None, 590),
        ("Back squat", 110.0, 5, None, 600),
    ]);
    assert_eq!(
        bests(&app, &model),
        [
            None,
            some(BestKind::EstimatedMax, "135.7", "123.3", "12.4 kg")
        ]
    );
    let vm = app.view(&model);
    let b = vm.lifts[1].best.as_ref().unwrap();
    assert_eq!(b.prior_observed_at, vm.lifts[0].observed_at);
    assert_eq!(b.set, "110 kg × 5, 2 reps left");
    assert!(vm.feedback.unwrap().message.contains("New best"));
}

/// Isolation lifts and sets of more than 10 effective reps have no reliable
/// max (strength-006): they are compared by weight, then by reps.
#[test]
fn a_lift_without_a_reliable_max_has_weight_and_rep_bests() {
    let (app, model) = logged(&[
        ("Biceps curl", 12.5, 10, None, 10),
        ("Biceps curl", 12.5, 12, None, 12),
        ("Biceps curl", 15.0, 12, None, 14),
        ("Biceps curl", 17.5, 5, None, 16),
        ("Biceps curl", 12.5, 12, None, 18),
    ]);
    assert_eq!(
        bests(&app, &model),
        [
            None,
            some(BestKind::Reps, "12", "10", "2 reps"),
            some(BestKind::Weight, "15", "12.5", "2.5 kg"),
            None,
            None,
        ]
    );
}

/// Without external load: reps, hold time and a harder variant done for its
/// floor. An attempt under the floor and an easier variant are none.
#[test]
fn bodyweight_work_has_bests() {
    let (app, model) = logged(&[
        ("Knee push-up", 0.0, 10, None, 10),
        ("Push-ups", 0.0, 3, None, 12),
        ("Push-ups", 0.0, 6, None, 14),
        ("Full push-up", 0.0, 15, None, 16),
        ("Knee push-up", 0.0, 30, None, 18),
        ("Front plank", 0.0, 1, Some(40), 18),
        ("Plank (front)", 0.0, 1, Some(50), 20),
        ("Burpee", 0.0, 20, None, 20),
        ("Burpee", 0.0, 22, None, 21),
    ]);
    assert_eq!(
        bests(&app, &model),
        [
            None,
            None,
            some(BestKind::Variant, "Full push-up", "Knee push-up", ""),
            some(BestKind::Reps, "15", "6", "9 reps"),
            None,
            None,
            some(BestKind::Hold, "50", "40", "10 s"),
            None,
            some(BestKind::Reps, "22", "20", "2 reps"),
        ]
    );
    let msg = app.view(&model).feedback.unwrap().message;
    assert_eq!(
        msg,
        "New best on Burpee: 22 reps, 2 reps left. Up from 20 reps."
    );
}

/// The added weight of a pull-up is not its load (CAL-E1RM-001), so it has a
/// weight best and no estimated max, whatever the profile trains with.
#[test]
fn a_weighted_pull_up_has_a_weight_best_and_no_estimated_max() {
    let (app, model) = logged(&[
        ("Pull-up", 5.0, 5, None, 10),
        ("Pull-up", 10.0, 5, None, 12),
    ]);
    assert_eq!(
        bests(&app, &model),
        [None, some(BestKind::Weight, "10", "5", "5 kg")]
    );
}

/// A warm-up with more reps than any heavier set is no best.
#[test]
fn a_warm_up_is_no_rep_best() {
    let (app, model) = logged(&[
        ("Back squat", 60.0, 5, None, 10),
        ("Back squat", 140.0, 5, None, 10),
        ("Back squat", 60.0, 8, None, 12),
    ]);
    assert_eq!(bests(&app, &model)[2], None);
}

/// Training held today: today's sets carry no best, earlier ones keep theirs.
/// Under 18 none do.
#[test]
fn no_best_during_a_hold_or_under_18() {
    let sets = [
        ("Back squat", 100.0, 5, None, 590),
        ("Back squat", 110.0, 5, None, 598),
        ("Back squat", 120.0, 5, None, 600),
    ];
    let marks = |app: &Engine, model: &Model| -> Vec<bool> {
        let lifts = app.view(model).lifts;
        lifts.iter().map(|l| l.best.is_some()).collect()
    };
    let (app, mut model) = logged(&sets);
    assert_eq!(marks(&app, &model), [false, true, true]);
    app.update(
        Event::SubmitReadiness(ReadinessInput {
            observed_at: local_at(600, 19, 0, 0),
            ..input(ReadinessSignal::Illness, 2.0)
        }),
        &mut model,
    )
    .expect_only_render();
    assert!(app.view(&model).hold_reason.is_some());
    assert_eq!(marks(&app, &model), [false, true, false]);

    let (app, mut model) = logged(&sets);
    app.update(
        Event::SetProfile(Profile {
            age_years: Some(16.0),
            ..strength_profile()
        }),
        &mut model,
    )
    .expect_only_render();
    assert_eq!(marks(&app, &model), [false; 3]);
}

/// Pounds: figures and the gain between them read in the profile's unit.
#[test]
fn a_best_reads_in_pounds() {
    let (app, mut model) = logged(&[
        ("Back squat", 100.0, 5, None, 590),
        ("Back squat", 110.0, 5, None, 600),
    ]);
    app.update(
        Event::SetProfile(Profile {
            weight_lb: true,
            ..strength_profile()
        }),
        &mut model,
    )
    .expect_only_render();
    let b = app.view(&model).lifts[1].best.clone().unwrap();
    assert_eq!(
        (
            b.value.text.as_str(),
            b.prior.text.as_str(),
            b.difference.as_str()
        ),
        ("299", "272", "27 lb")
    );
    assert_eq!(b.value.unit, "lb");
    assert_eq!(b.set, "242.5 lb × 5, 2 reps left");
}

/// The records as `(exercise, kind, value with its unit, day, points)`.
fn records(app: &Engine, model: &Model) -> Vec<(String, BestKind, String, i64, Vec<f64>)> {
    app.view(model)
        .lift_records
        .into_iter()
        .map(|r| {
            (
                r.exercise,
                r.kind,
                format!("{} {}", r.value.text, r.value.unit),
                r.observed_at.div_euclid(DAY_SEC),
                r.series.iter().map(|p| p.value).collect(),
            )
        })
        .collect()
}

/// Every exercise has one record in the figure it can be compared by, dated by
/// the set that reached it first, with one point per day. Spellings of one name
/// are one exercise, and one left behind for 12 weeks comes last.
#[test]
fn each_exercise_has_its_record_and_a_point_per_day() {
    let (app, model) = logged(&[
        ("Overhead press", 60.0, 5, None, 400),
        ("Overhead press", 60.0, 5, None, 401),
        ("Overhead press", 60.0, 5, None, 402),
        ("Back squat", 60.0, 5, None, 590),
        ("Back squat", 110.0, 5, None, 590),
        ("Lateral raise", 10.0, 12, None, 590),
        ("Lateral raise", 12.0, 10, None, 595),
        ("Dip", 0.0, 9, None, 590),
        ("Plank", 0.0, 0, Some(45), 595),
        ("Plank", 0.0, 0, Some(40), 600),
        ("back squat", 110.0, 5, None, 600),
        ("back squat", 100.0, 5, None, 600),
    ]);
    let squat = 135.7;
    assert_eq!(
        records(&app, &model),
        [
            (
                "back squat".to_string(),
                BestKind::EstimatedMax,
                "135.7 kg".to_string(),
                590,
                vec![squat, squat]
            ),
            (
                "Lateral raise".to_string(),
                BestKind::Weight,
                "12 kg".to_string(),
                595,
                vec![10.0, 12.0]
            ),
            (
                "Plank".to_string(),
                BestKind::Hold,
                "45 s".to_string(),
                595,
                vec![45.0, 40.0]
            ),
            (
                "Dip".to_string(),
                BestKind::Reps,
                "9 reps".to_string(),
                590,
                vec![9.0]
            ),
            (
                "Overhead press".to_string(),
                BestKind::EstimatedMax,
                "74 kg".to_string(),
                400,
                vec![74.0; 3]
            ),
        ]
    );
}

/// The records follow the rule of the bests: today's sets don't count while
/// training is held, and an athlete under 18 has none.
#[test]
fn a_held_day_sets_no_record_and_under_18_there_is_none() {
    let sets = [
        ("Back squat", 100.0, 5, None, 590),
        ("Back squat", 120.0, 5, None, 600),
    ];
    let (app, mut model) = logged(&sets);
    assert_eq!(records(&app, &model)[0].3, 600);
    app.update(
        Event::SubmitReadiness(ReadinessInput {
            observed_at: local_at(600, 19, 0, 0),
            ..input(ReadinessSignal::Illness, 2.0)
        }),
        &mut model,
    )
    .expect_only_render();
    let held = records(&app, &model);
    assert_eq!((held[0].3, held[0].4.len()), (590, 1));

    let (app, mut model) = logged(&sets);
    app.update(
        Event::SetProfile(Profile {
            age_years: Some(16.0),
            ..strength_profile()
        }),
        &mut model,
    )
    .expect_only_render();
    assert!(app.view(&model).lift_records.is_empty());
}

/// 112 kg × 5 estimates a max 0.1 kg over the best that 115 kg × 4 set minutes
/// before: too little for a best of its own, and still the all-time best.
#[test]
fn a_set_just_over_the_days_new_best_is_called_a_new_best() {
    let at = |day: i64, min: i64| local_at(day, 17, min, 0);
    let (app, model) = replay(&[
        set_today_ev(600),
        log_set("Bench press", 100.0, 5, 8.0, at(597, 0)),
        log_set("Bench press", 115.0, 4, 8.0, at(600, 0)),
        log_set("Bench press", 112.0, 5, 8.0, at(600, 4)),
    ]);
    let message = app.view(&model).feedback.unwrap().message;
    assert!(message.starts_with("New best"), "{message}");
}

/// A harder version names its movement, then the version, never the version
/// twice.
#[test]
fn a_harder_version_names_the_movement_once() {
    let (app, model) = logged(&[
        ("Knee push-up", 0.0, 10, None, 10),
        ("Full push-up", 0.0, 6, None, 14),
    ]);
    let b = app.view(&model).lifts[1].best.clone().unwrap();
    assert_eq!(
        (
            b.exercise.as_str(),
            b.measure.as_str(),
            b.value.text.as_str()
        ),
        ("Push-up", "hardest version", "Full push-up")
    );
    assert_eq!(b.prior.text, "Knee push-up");
}

/// The everyday names of one exercise are one exercise for the records as they
/// are for the bests; another variant of its ladder is not.
#[test]
fn records_group_the_names_the_bests_group() {
    let (app, model) = logged(&[
        ("Plank", 0.0, 1, Some(45), 10),
        ("Front plank", 0.0, 1, Some(60), 12),
        ("Hollow hold", 0.0, 1, Some(20), 12),
    ]);
    assert_eq!(
        bests(&app, &model)[1],
        some(BestKind::Hold, "60", "45", "15 s")
    );
    let vm = app.view(&model);
    let planks: Vec<_> = vm
        .lift_records
        .iter()
        .filter(|r| r.key == vm.lifts[0].exercise_key)
        .collect();
    assert_eq!(vm.lifts[0].exercise_key, vm.lifts[1].exercise_key);
    assert_eq!((planks.len(), vm.lift_records.len()), (1, 2));
    assert_eq!(planks[0].exercise, "Front plank");
    assert_eq!(planks[0].value.text, "60");
    let days: Vec<f64> = planks[0].series.iter().map(|p| p.value).collect();
    assert_eq!(days, [45.0, 60.0]);
}
