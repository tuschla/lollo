//! A lift session that crosses midnight is one session: the load anchors, the
//! readiness e1RM gate, the lift audit and the new-best check read the day
//! [`LoggedDays::sets`](crate::app::logged_days::LoggedDays) gives each set.

use super::*;
use crate::app::view_ctx::ViewCtx;

/// Top set at 23:50, a lighter back-off set at 00:10: one session. The same
/// two sets twenty minutes earlier leave the next load alone.
#[test]
fn a_back_off_set_after_midnight_does_not_cut_the_next_load() {
    let d = POS_MON + 7;
    let squat_load = |start_min: i64| {
        let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
        app.update(set_today_ev(d + 2), &mut model)
            .expect_only_render();
        for (kg, min) in [(100.0, start_min), (80.0, start_min + 20)] {
            app.update(
                log_set("Back Squat", kg, 5, 8.0, local_at(d, 0, 0, 0) + min * 60),
                &mut model,
            )
            .expect_only_render();
        }
        let cx = ViewCtx::new(&model);
        cx.lift_anchors_now()
            .load_frac_for("Back Squat")
            .map(|x| (x.frac, x.cause))
    };
    let evening = squat_load(22 * 60);
    let midnight = squat_load(23 * 60 + 50);
    assert_eq!(evening, midnight, "same session, 110 minutes later");
}

/// A squat session from 23:00 to 00:05 local is one session (the plan's
/// completion chains it to the evening's day), but the lift audit judges the
/// set logged after midnight alone.
#[test]
fn lift_audit_judges_a_session_across_midnight_as_one_day() {
    let app = Engine;
    let mut model = Model::default();
    let d = 20_400;
    app.update(Event::SetProfile(strength_profile()), &mut model)
        .expect_only_render();
    app.update(set_today_ev(d + 1), &mut model)
        .expect_only_render();
    // 4 × 5 @ RPE 8 (~81 %1RM, Prilepin 80-89: 10-20 total reps): 20 reps,
    // the last one five minutes past midnight.
    for (day, h, m) in [(d, 23, 0), (d, 23, 20), (d, 23, 40), (d + 1, 0, 5)] {
        app.update(
            log_set("Barbell back squat", 100.0, 5, 8.0, local_at(day, h, m, 0)),
            &mut model,
        )
        .expect_only_render();
    }
    let audit = app.view(&model).lift_audit;
    let prilepin: Vec<&String> = audit
        .iter()
        .map(|r| &r.summary)
        .filter(|s| s.contains("of your max is"))
        .collect();
    assert!(
        prilepin.is_empty(),
        "the session's 20 reps are inside the band: {prilepin:?}"
    );
}

/// A squat best at 23:50 and a back-off set at 00:10: the card praises the
/// best when the session ends before midnight.
#[test]
fn a_new_best_survives_a_back_off_set_after_midnight() {
    let d = POS_MON + 7;
    let feedback = |start_min: i64| {
        let app = Engine;
        let mut model = Model::default();
        app.update(set_today_ev(d + 1), &mut model)
            .expect_only_render();
        app.update(
            log_set("Back Squat", 90.0, 5, 8.0, local_at(d - 7, 18, 0, 0)),
            &mut model,
        )
        .expect_only_render();
        for (kg, min) in [(110.0, start_min), (80.0, start_min + 20)] {
            app.update(
                log_set("Back Squat", kg, 5, 8.0, local_at(d, 0, 0, 0) + min * 60),
                &mut model,
            )
            .expect_only_render();
        }
        app.view(&model).feedback.map(|f| f.message)
    };
    assert_eq!(feedback(22 * 60), feedback(23 * 60 + 50));
}

/// The readiness gate scores one session too: the back-off set logged after
/// midnight is not a second, weaker session that eases training.
#[test]
fn a_back_off_set_after_midnight_is_no_readiness_drop() {
    let d = POS_MON + 7;
    let recs = |start_min: i64| {
        let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
        app.update(set_today_ev(d + 1), &mut model)
            .expect_only_render();
        for (kg, at) in [
            (100.0, local_at(d - 7, 18, 0, 0)),
            (100.0, local_at(d, 0, 0, 0) + start_min * 60),
            (80.0, local_at(d, 0, 0, 0) + (start_min + 20) * 60),
        ] {
            app.update(log_set("Back Squat", kg, 5, 8.0, at), &mut model)
                .expect_only_render();
        }
        app.view(&model).adjustments
    };
    assert_eq!(recs(22 * 60), recs(23 * 60 + 50));
}

/// Six good sets from 23:50 are one session, and one session does not move a
/// ladder up (CAL-PROG-TRIGGER-001).
#[test]
fn a_bodyweight_session_across_midnight_counts_once() {
    let next = |start: i64| {
        let rung = Event::SetCalisthenicsRung {
            ladder: Lad::HorizontalPush,
            rung: 2,
            observed_at: (POS_MON - 1) * DAY_SEC,
        };
        let (app, mut model) = planned_on(calisthenics_profile(), [rung], POS_MON);
        let it = cal_item(&app.view(&model), Lad::HorizontalPush).expect("a push item");
        for k in 0..6 {
            let at = POS_MON * DAY_SEC + start + k * 200;
            let set = log_set(&it.exercise, 0.0, u32::from(it.reps_high), 8.0, at);
            app.update(set, &mut model).expect_only_render();
        }
        set_today(&app, &mut model, POS_MON + 1);
        app.view(&model)
            .week_plan
            .iter()
            .filter(|s| s.epoch_day > POS_MON)
            .flat_map(|s| &s.items)
            .find(|i| {
                crate::calisthenics::tier_by_name(&i.exercise)
                    .is_some_and(|(l, _)| l == Lad::HorizontalPush)
            })
            .map(|i| i.summary.clone())
            .expect("the next push session")
    };
    assert_eq!(next(24 * HOUR - 600), next(18 * HOUR));
}
