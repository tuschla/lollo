//! Overtraining escalations carried by the review, and the unscheduled deload
//! row they raise.

use super::*;
use crate::app::view_types::HoldReason;

#[test]
fn nfor_cluster_review_defers_at_medical_referral_tier() {
    // autoreg-042: ≥2 wk decrement + ≥2 wellness domains → mandatory
    // recovery + professional referral, visible and blocking.
    let app = Engine;
    let mut model = Model::default();
    let review = SessionReview {
        decline_weeks: Some(2),
        suppressed_wellness_domains: Some(2),
        ..Default::default()
    };
    app.update(Event::SubmitReview(review), &mut model)
        .expect_only_render();

    let vm = app.view(&model);
    assert_eq!(vm.safety_tier, Some(SafetyTier::MedicalReferral));
    assert!(vm.hold_reason.is_some());
    assert!(
        vm.review_adjustments
            .iter()
            .any(|a| a.summary.contains("recovery") && a.evidence.safety_critical)
    );
    // A routine session review never lifts it…
    app.update(Event::SubmitReview(SessionReview::default()), &mut model)
        .expect_only_render();
    assert!(app.view(&model).hold_reason.is_some());
    // …ClearWeeklyCheckin does.
    app.update(Event::ClearWeeklyCheckin, &mut model)
        .expect_only_render();
    assert!(app.view(&model).hold_reason.is_none());
}

#[test]
fn decline_despite_deload_uses_the_strong_rule() {
    // safety-042 outranks the ExpertOpinion cluster when the decline
    // survived a deload: one deferral, graded Strong (Meeusen).
    let app = Engine;
    let mut model = Model::default();
    let review = SessionReview {
        decline_weeks: Some(2),
        suppressed_wellness_domains: Some(2),
        despite_deload: true,
        ..Default::default()
    };
    app.update(Event::SubmitReview(review), &mut model)
        .expect_only_render();
    let vm = app.view(&model);
    let defers: Vec<_> = vm
        .review_adjustments
        .iter()
        .filter(|a| a.summary.contains("defer") || a.summary.contains("see a doctor"))
        .collect();
    assert_eq!(defers.len(), 1, "exactly one escalation fires");
    assert_eq!(defers[0].evidence.grade, Some(EvidenceGrade::Strong));
}

#[test]
fn sub_threshold_decline_reviews_add_nothing() {
    let app = Engine;
    let mut model = Model::default();
    let review = SessionReview {
        decline_weeks: Some(1),
        suppressed_wellness_domains: Some(1),
        ..Default::default()
    };
    app.update(Event::SubmitReview(review), &mut model)
        .expect_only_render();
    let vm = app.view(&model);
    assert!(vm.review_adjustments.is_empty());
    assert!(vm.hold_reason.is_none());
    assert_eq!(vm.safety_tier, None);
}

#[test]
fn mrv_cluster_and_threshold_retest_surface_in_review() {
    let app = Engine;
    let mut model = Model::default();
    let review = SessionReview {
        mrv_sign_cluster: true,
        pace_at_hr_improved_weeks: Some(2),
        ..Default::default()
    };
    app.update(Event::SubmitReview(review), &mut model)
        .expect_only_render();
    let vm = app.view(&model);
    assert!(
        vm.review_adjustments
            .iter()
            .any(|a| a.summary.starts_with("Lighter week")),
        "autoreg-025 MRV deload surfaces"
    );
    assert!(
        vm.review_adjustments
            .iter()
            .any(|a| a.summary.contains("Re-test")),
        "autoreg-032 threshold re-test cue surfaces"
    );
    assert!(vm.hold_reason.is_none());
    // One week of improvement is below the autoreg-032 bound → no cue.
    let review = SessionReview {
        pace_at_hr_improved_weeks: Some(1),
        ..Default::default()
    };
    app.update(Event::SubmitReview(review), &mut model)
        .expect_only_render();
    assert!(app.view(&model).review_adjustments.is_empty());
}

#[test]
fn unscheduled_deload_row_rides_on_sustained_overtraining_signals() {
    // Two signs lasting a week or more (feedback-036 duration condition): one
    // easier-week row carries the action. Under a week:
    // `feedback_loop::single_week_two_signals_under_one_week_does_not_fire_concern`.
    let app = Engine;
    let mut model = Model::default();
    app.update(
        Event::SubmitWeeklyCheckin(SessionReview {
            safety: crate::feedback::SafetyScreen {
                overtraining_signal_count: 2,
                overtraining_signal_weeks: Some(1.0),
                ..Default::default()
            },
            ..SessionReview::default()
        }),
        &mut model,
    )
    .expect_only_render();
    let vm = app.view(&model);
    let rows: Vec<_> = vm
        .review_adjustments
        .iter()
        .filter(|a| a.summary.contains("Lighter week"))
        .collect();
    assert_eq!(rows.len(), 1, "{:#?}", vm.review_adjustments);
}

/// A weekly check-in as the sheet sends its decline question: `weeks` the
/// answer (0 = no), `domains` of tiredness, low mood and worse sleep beside it.
fn decline_checkin(weeks: u8, domains: u8, after_lighter_week: bool, day: i64) -> Event {
    Event::SubmitWeeklyCheckin(SessionReview {
        decline_weeks: Some(weeks),
        suppressed_wellness_domains: (weeks > 0).then_some(domains),
        despite_deload: after_lighter_week,
        observed_at: day * DAY_SEC + 12 * 3_600,
        ..Default::default()
    })
}

/// The hold on Today: its reason and the grade of the claim its headline cites.
fn hold(app: &Engine, model: &Model) -> Option<(HoldReason, Option<EvidenceGrade>)> {
    let vm = app.view(model);
    let reason = vm.hold_reason?;
    assert_eq!(vm.today_headline.kind, HeadlineKind::SafetyHold);
    let text = &vm.today_headline.summary;
    assert!(
        text.contains("no clear cause") && text.contains("see a doctor"),
        "{text}"
    );
    assert!(
        text.contains("Training is paused until you answer no to this in a weekly check-in."),
        "{text}"
    );
    Some((reason, vm.today_headline.evidence.grade))
}

#[test]
fn the_weekly_decline_question_raises_each_referral_at_its_threshold() {
    let strong = Some((HoldReason::Overtraining, Some(EvidenceGrade::Strong)));
    let opinion = Some((HoldReason::Overtraining, Some(EvidenceGrade::ExpertOpinion)));
    for (weeks, domains, after_lighter_week, expected) in [
        (0, 0, false, None),
        (2, 0, false, None),
        (2, 1, false, None),
        (2, 2, false, opinion),
        (2, 0, true, None),
        (2, 1, true, strong),
        (2, 3, true, strong),
    ] {
        let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
        app.update(
            decline_checkin(weeks, domains, after_lighter_week, POS_MON),
            &mut model,
        )
        .expect_only_render();
        assert_eq!(
            hold(&app, &model),
            expected,
            "{weeks} weeks, {domains} domains, after a lighter week {after_lighter_week}"
        );
    }
}

/// The hold lasts until a later weekly check-in answers no (or the check-in is
/// deleted), and the plan is back that day. A blank answer, or a yes with fewer
/// signs, keeps it with the day it was first reported.
#[test]
fn only_a_no_or_deleting_the_check_in_ends_the_decline_referral() {
    let blank = Event::SubmitWeeklyCheckin(SessionReview {
        failed_key_sessions: Some(1),
        observed_at: (POS_MON + 14) * DAY_SEC,
        ..Default::default()
    });
    for (name, end) in [
        ("answered no", decline_checkin(0, 0, false, POS_MON + 14)),
        ("deleted", Event::ClearWeeklyCheckin),
    ] {
        let events = [
            Event::SetProfile(strength_profile()),
            Event::GeneratePlan {
                start_epoch_day: POS_MON,
            },
            set_today_ev(POS_MON),
            decline_checkin(2, 2, false, POS_MON),
            // A session review never touches the weekly answers.
            Event::SubmitReview(SessionReview {
                bad_day: true,
                observed_at: (POS_MON + 7) * DAY_SEC,
                ..Default::default()
            }),
            set_today_ev(POS_MON + 14),
            blank.clone(),
            decline_checkin(2, 1, false, POS_MON + 14),
        ];
        let (app, mut model) = replay_rendering(&events);
        assert!(
            hold(&app, &model).is_some(),
            "{name}: still held after 2 weeks"
        );
        assert_eq!(
            app.view(&model).decline_reported_epoch_day,
            Some(POS_MON),
            "{name}"
        );
        assert!(
            app.view(&model)
                .next_session
                .is_none_or(|s| s.items.is_empty())
        );
        assert_compaction_equivalent(name, events.to_vec());

        app.update(end.clone(), &mut model).expect_only_render();
        assert_eq!(hold(&app, &model), None, "{name}");
        assert_eq!(app.view(&model).decline_reported_epoch_day, None);
        assert!(
            app.view(&model)
                .next_session
                .is_some_and(|s| !s.items.is_empty()),
            "{name}: the plan is back"
        );
        // Once ended, a blank answer does not bring it back, compacted or not.
        let ended: Vec<Event> = events.into_iter().chain([end, blank.clone()]).collect();
        let (app, model) = replay(&ended);
        assert_eq!(hold(&app, &model), None, "{name}, then a blank answer");
        assert_compaction_equivalent(name, ended);
    }
}

/// A check-in logged before the question existed reports no decline.
#[test]
fn a_weekly_check_in_without_the_decline_answer_raises_no_referral() {
    let old = r#"{"SubmitWeeklyCheckin":{"bone_pain_red_flag":false,"compulsive_flag":false,"overtraining_signal_count":0,"overtraining_signs":{"worse_performance":true,"low_mood":false,"higher_resting_hr":false,"worse_sleep":false},"failed_key_sessions":0,"bad_day":false,"observed_at":1758528000}}"#;
    let ev: Event = serde_json::from_str(old).expect("an older check-in decodes");
    let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
    app.update(ev, &mut model).expect_only_render();
    assert_eq!(hold(&app, &model), None);
}

/// Bone-stress signs (safety-040, urgent) and RED-S (safety-049) lead over the
/// decline, whose row says that its own no does not end the pause.
#[test]
fn a_more_urgent_referral_leads_over_the_decline() {
    for (bone, reds, reason) in [
        (true, false, HoldReason::MedicalSignal),
        (false, true, HoldReason::Reds),
    ] {
        let screened = |weeks: u8, day: i64| {
            let Event::SubmitWeeklyCheckin(mut r) = decline_checkin(weeks, 2, false, day) else {
                unreachable!()
            };
            r.safety.bone_pain_red_flag = bone;
            r.safety.reds_signal_reported = reds;
            Event::SubmitWeeklyCheckin(r)
        };
        let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
        app.update(screened(2, POS_MON), &mut model)
            .expect_only_render();
        let vm = app.view(&model);
        assert_eq!(vm.hold_reason, Some(reason));
        assert!(!vm.today_headline.summary.contains("no clear cause"));
        let screens = vm.standing_screens.expect("a standing answer");
        assert_eq!((screens.bone_pain, screens.reds), (bone, reds));
        let decline = vm
            .review_adjustments
            .iter()
            .find(|a| a.summary.contains("no clear cause"))
            .expect("the decline row");
        assert!(
            decline
                .summary
                .contains("also stays paused for your other answers")
                && !decline.summary.contains("until you answer no"),
            "{}",
            decline.summary
        );
        // A no to the decline alone leaves the other pause.
        app.update(screened(0, POS_MON + 1), &mut model)
            .expect_only_render();
        let vm = app.view(&model);
        assert_eq!(vm.hold_reason, Some(reason));
        assert_eq!(vm.decline_reported_epoch_day, None);
    }
}

/// A check-in filled in later for an earlier day says nothing about a decline
/// reported since.
#[test]
fn a_no_dated_before_the_yes_does_not_end_the_decline_referral() {
    let blank = Event::SubmitWeeklyCheckin(SessionReview {
        failed_key_sessions: Some(1),
        observed_at: (POS_MON + 15) * DAY_SEC,
        ..Default::default()
    });
    for (no_day, held) in [(POS_MON + 7, true), (POS_MON + 14, false)] {
        let mut events = vec![
            Event::SetProfile(strength_profile()),
            Event::GeneratePlan {
                start_epoch_day: POS_MON,
            },
            set_today_ev(POS_MON + 15),
            decline_checkin(2, 2, false, POS_MON + 14),
            decline_checkin(0, 0, false, no_day),
        ];
        let (app, model) = replay(&events);
        assert_eq!(hold(&app, &model).is_some(), held, "no on {no_day}");
        assert_eq!(
            app.view(&model).decline_reported_epoch_day,
            held.then_some(POS_MON + 14)
        );
        let next = app.view(&model).next_session.expect("a next session");
        assert_eq!(next.status == SessionStatus::Blocked, held);
        assert_compaction_equivalent("no before yes", events.clone());
        // A clear ends it for good, also in the compacted log.
        events.extend([Event::ClearWeeklyCheckin, blank.clone()]);
        let (app, model) = replay(&events);
        assert_eq!(hold(&app, &model), None);
        assert_compaction_equivalent("no before yes, deleted", events);
    }
}

/// The view says whether the hold it names is the weekly check-in's, so a shell
/// offers the action that ends it. A reading or a profile answer is named first.
#[test]
fn the_view_says_when_the_weekly_check_in_holds_training() {
    let screen = |set: fn(&mut crate::feedback::SafetyScreen)| {
        let mut r = SessionReview {
            observed_at: POS_MON * DAY_SEC,
            ..Default::default()
        };
        set(&mut r.safety);
        Event::SubmitWeeklyCheckin(r)
    };
    for (weekly, reason) in [
        (
            screen(|s| s.bone_pain_red_flag = true),
            HoldReason::MedicalSignal,
        ),
        (screen(|s| s.reds_signal_reported = true), HoldReason::Reds),
        (screen(|s| s.compulsive_flag = true), HoldReason::Reds),
        (
            decline_checkin(2, 2, false, POS_MON),
            HoldReason::Overtraining,
        ),
    ] {
        let (app, mut model) = planned_on(strength_profile(), [], POS_MON);
        let source = |model: &Model| {
            let vm = app.view(model);
            (vm.hold_reason, vm.hold_from_weekly_checkin)
        };
        assert_eq!(source(&model), (None, false));
        app.update(weekly, &mut model).expect_only_render();
        assert_eq!(source(&model), (Some(reason), true));
        // Bone-stress signs entered as a reading as well.
        let reading = crate::schema::ReadinessInput {
            observed_at: POS_MON * DAY_SEC,
            ..input(ReadinessSignal::BoneStress, 1.0)
        };
        app.update(Event::SubmitReadiness(reading), &mut model)
            .expect_only_render();
        assert_eq!(
            source(&model),
            (Some(HoldReason::MedicalSignal), false),
            "{reason:?}"
        );
        app.update(Event::ClearReadiness, &mut model)
            .expect_only_render();
        assert_eq!(source(&model), (Some(reason), true));
        app.update(Event::ClearWeeklyCheckin, &mut model)
            .expect_only_render();
        assert_eq!(source(&model), (None, false));
    }
}
