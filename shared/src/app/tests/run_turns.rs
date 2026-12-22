//! Runs that come back over their own route keep their distance, and real stops
//! still add none. The tracks are simulated: 1 Hz fixes on a known route plus
//! position noise that drifts the way a receiver's does. Noise adds distance to
//! any track, so each bound is read beside a straight run in the same noise
//! ([`the_error_that_remains`] lists both).

use super::*;

const LAT: f64 = 47.0;

/// How a phone or a file reports its position: the stated accuracy (m), the
/// size of the noise on each axis (m) and how long it stays correlated (s).
#[derive(Clone, Copy)]
struct Gps {
    accuracy_m: f32,
    noise_m: f64,
    drift_sec: f64,
}

/// Good sky: 5 m stated, about 5 m off two times in three.
const GPS_5M: Gps = Gps {
    accuracy_m: 5.0,
    noise_m: 3.0,
    drift_sec: 30.0,
};
const GPS_10M: Gps = Gps {
    accuracy_m: 10.0,
    noise_m: 6.0,
    drift_sec: 30.0,
};
/// As bad as a kept fix gets, drifting as slowly as a filtered position does.
const GPS_30M: Gps = Gps {
    accuracy_m: 30.0,
    noise_m: 18.0,
    drift_sec: 120.0,
};
/// A file that names no accuracy is read as 30 m, however good its fixes are.
const FILE_WITHOUT_ACCURACY: Gps = Gps {
    accuracy_m: 30.0,
    ..GPS_5M
};

/// Every accuracy and drift time a standing runner is measured at; the noise is
/// 0.6 of the accuracy, about what a receiver states.
const ACCURACIES_M: [f32; 4] = [5.0, 10.0, 20.0, 30.0];
const DRIFTS_SEC: [f64; 5] = [5.0, 10.0, 20.0, 30.0, 120.0];

fn drifting(accuracy_m: f32, drift_sec: f64) -> Gps {
    Gps {
        accuracy_m,
        noise_m: 0.6 * f64::from(accuracy_m),
        drift_sec,
    }
}

/// A route walked at 1 Hz, before noise.
struct Route {
    at: (f64, f64),
    fixes: Vec<(f64, f64)>,
    metres: f64,
}

impl Route {
    fn new() -> Self {
        Route {
            at: (0.0, 0.0),
            fixes: vec![(0.0, 0.0)],
            metres: 0.0,
        }
    }

    /// Straight to `(x, y)` at `speed` m/s; the last step is cut short there.
    fn to(mut self, x: f64, y: f64, speed: f64) -> Self {
        let (x0, y0) = self.at;
        let len = (x - x0).hypot(y - y0);
        let steps = (len / speed).ceil() as usize;
        self.fixes.extend((1..=steps).map(|k| {
            let f = (k as f64 * speed / len).min(1.0);
            (x0 + (x - x0) * f, y0 + (y - y0) * f)
        }));
        self.metres += len;
        self.at = (x, y);
        self
    }

    fn stand(mut self, secs: usize) -> Self {
        self.fixes.extend(std::iter::repeat_n(self.at, secs));
        self
    }

    fn straight(metres: f64) -> Self {
        Self::new().to(metres, 0.0, 3.0)
    }

    /// `reps` times `half_m` out at `out` m/s and back at `back` m/s.
    fn out_and_back(half_m: f64, reps: usize, out: f64, back: f64) -> Self {
        (0..reps).fold(Self::new(), |r, _| {
            r.to(half_m, 0.0, out).to(0.0, 0.0, back)
        })
    }

    /// Laps of a 400 m track: 84.4 m straights joined by half circles.
    fn track_laps(laps: usize) -> Self {
        let r = 36.5;
        let bend = |route: Self, cx: f64, from: f64| {
            (1..=24).fold(route, |route, k| {
                let a = from + std::f64::consts::PI * f64::from(k) / 24.0;
                route.to(cx + r * a.cos(), r + r * a.sin(), 3.5)
            })
        };
        let quarter = std::f64::consts::FRAC_PI_2;
        (0..laps).fold(Self::new(), |route, _| {
            let route = bend(route.to(84.4, 0.0, 3.5), 84.4, -quarter);
            bend(route.to(0.0, 2.0 * r, 3.5), 0.0, quarter)
        })
    }

    /// Six 500 m legs with a stop of `secs` between them.
    fn with_stops(secs: usize) -> Self {
        (1..=6).fold(Self::new(), |r, k| {
            let r = r.to(500.0 * f64::from(k), 0.0, 3.0);
            if k < 6 { r.stand(secs) } else { r }
        })
    }

    fn recorded(&self, gps: Gps, seed: u64) -> Vec<GpsPoint> {
        let mut rng = SplitMix(seed);
        let mut unit = || (rng.next() >> 11) as f64 / (1u64 << 53) as f64;
        let mut normal =
            || (-2.0 * (1.0 - unit()).ln()).sqrt() * (std::f64::consts::TAU * unit()).cos();
        let keep = (-1.0 / gps.drift_sec).exp();
        let step = gps.noise_m * (1.0 - keep * keep).sqrt();
        let mut off = (gps.noise_m * normal(), gps.noise_m * normal());
        self.fixes
            .iter()
            .zip(1_760_000_000..)
            .map(|(&(x, y), t)| {
                off = (
                    keep * off.0 + step * normal(),
                    keep * off.1 + step * normal(),
                );
                GpsPoint {
                    lat: LAT + (y + off.1) / M_PER_DEG,
                    lon: 8.0 + (x + off.0) / (M_PER_DEG * LAT.to_radians().cos()),
                    observed_at: t,
                    accuracy_m: gps.accuracy_m,
                }
            })
            .collect()
    }

    /// The error of the saved distance in % of the true one: the mean and the
    /// lowest of ten recordings.
    fn error_pct(&self, gps: Gps) -> (f64, f64) {
        let errors: Vec<f64> = (0..10)
            .map(|seed| {
                let km = preview_track_figures(self.recorded(gps, 77 + seed), &[]).0;
                (km * 1000.0 / self.metres - 1.0) * 100.0
            })
            .collect();
        let low = errors.iter().copied().fold(f64::INFINITY, f64::min);
        (errors.iter().sum::<f64>() / errors.len() as f64, low)
    }
}

/// Metres saved while standing for `secs`: the mean of ten recordings.
fn standing_m(secs: usize, gps: Gps) -> f64 {
    let still = Route::new().stand(secs);
    (0..10)
        .map(|seed| preview_track_figures(still.recorded(gps, 77 + seed), &[]).0 * 100.0)
        .sum()
}

/// Every turn-around case, in the order the table prints them.
fn turns() -> [(&'static str, Route); 5] {
    [
        (
            "out and back, 2.5 km",
            Route::out_and_back(2500.0, 1, 3.0, 3.0),
        ),
        (
            "out and back, 5 x 500 m",
            Route::out_and_back(500.0, 5, 3.0, 3.0),
        ),
        (
            "hill repeats, 12 x 200 m",
            Route::out_and_back(200.0, 12, 2.5, 3.5),
        ),
        (
            "reps on one straight, 20 x 100 m",
            Route::out_and_back(100.0, 20, 3.0, 3.0),
        ),
        ("track, 12 laps", Route::track_laps(12)),
    ]
}

/// Turn-arounds against a straight run in the same noise: how far each may
/// fall short of it, in points of a percent (mean, and the worst recording).
#[test]
fn a_turn_costs_no_more_than_its_corner() {
    for (gps, mean_short, worst_short) in [
        (GPS_5M, 3.0, 5.0),
        (GPS_10M, 4.0, 8.0),
        (FILE_WITHOUT_ACCURACY, 3.0, 5.0),
        (GPS_30M, 25.0, 50.0),
    ] {
        let straight = Route::straight(5000.0).error_pct(gps).0;
        for (name, route) in turns() {
            // 100 m reps in noise of 30 m look like a runner standing still.
            if gps.noise_m > 10.0 && name.starts_with("reps") {
                continue;
            }
            let (mean, low) = route.error_pct(gps);
            assert!(
                mean > straight - mean_short && low > straight - worst_short,
                "{name} at {} m: {mean:.1}% (worst {low:.1}%), a straight run {straight:.1}%",
                gps.accuracy_m
            );
        }
    }
}

/// Five stops add at most this much distance over the same run without them.
#[test]
fn a_real_stop_still_ends() {
    for (gps, metres_per_stop) in [
        (GPS_5M, 5.0),
        (GPS_10M, 15.0),
        (FILE_WITHOUT_ACCURACY, 5.0),
        (GPS_30M, 60.0),
    ] {
        let straight = Route::straight(3000.0).error_pct(gps).0;
        for secs in [10, 20, 60, 300] {
            let extra_pct = Route::with_stops(secs).error_pct(gps).0 - straight;
            let extra_m = extra_pct / 100.0 * 3000.0 / 5.0;
            assert!(
                extra_m <= metres_per_stop,
                "a {secs} s stop at {} m adds {extra_m:.1} m",
                gps.accuracy_m
            );
        }
    }
}

/// Ten minutes of standing and five stops in a run save no more distance than
/// they did before turns were told apart from stops: the figures of that
/// version, per accuracy (rows) and drift time (columns).
#[test]
fn telling_turns_apart_adds_no_distance_to_a_stop() {
    const STANDING_M: [[f64; 5]; 4] = [
        [9.1, 4.3, 3.8, 1.4, 0.0],
        [41.6, 10.8, 9.3, 4.4, 0.0],
        [198.8, 103.7, 59.2, 29.9, 3.2],
        [343.7, 226.2, 103.7, 61.2, 7.5],
    ];
    const FIVE_STOPS_PCT: [(usize, [[f64; 5]; 4]); 2] = [
        (
            20,
            [
                [14.8, 7.5, 3.7, 2.4, 0.4],
                [52.8, 30.3, 15.8, 10.5, 2.4],
                [100.7, 71.2, 47.1, 33.8, 10.3],
                [123.3, 93.6, 65.3, 51.5, 18.9],
            ],
        ),
        (
            60,
            [
                [14.5, 7.2, 3.4, 2.1, 0.2],
                [53.1, 29.2, 15.2, 9.8, 2.0],
                [98.1, 72.4, 45.2, 33.8, 8.4],
                [123.2, 92.7, 66.4, 51.5, 16.2],
            ],
        ),
    ];
    for (a, accuracy) in ACCURACIES_M.into_iter().enumerate() {
        for (t, drift) in DRIFTS_SEC.into_iter().enumerate() {
            let gps = drifting(accuracy, drift);
            let stood = standing_m(600, gps);
            assert!(
                stood < STANDING_M[a][t] + 0.1,
                "standing at {accuracy} m, {drift} s: {stood:.1} m"
            );
            for (secs, before) in &FIVE_STOPS_PCT {
                let error = Route::with_stops(*secs).error_pct(gps).0;
                assert!(
                    error < before[a][t] + 0.1,
                    "5 stops of {secs} s at {accuracy} m, {drift} s: {error:.1}%"
                );
            }
        }
    }
}

/// The table behind the bounds: run with `--ignored --nocapture`.
#[test]
#[ignore = "prints the error of every case"]
fn the_error_that_remains() {
    let cases = [("straight, 5 km", Route::straight(5000.0))]
        .into_iter()
        .chain(turns())
        .chain([
            ("stops, 5 x 20 s", Route::with_stops(20)),
            ("stops, 5 x 60 s", Route::with_stops(60)),
            ("stops, 5 x 300 s", Route::with_stops(300)),
            (
                "shuttle, 30 x 50 m",
                Route::out_and_back(50.0, 30, 3.0, 3.0),
            ),
            (
                "shuttle, 40 x 20 m",
                Route::out_and_back(20.0, 40, 3.0, 3.0),
            ),
            ("walk, 5 x 200 m", Route::out_and_back(200.0, 5, 1.2, 1.2)),
        ]);
    for (name, route) in cases {
        let row: Vec<String> = [GPS_5M, GPS_10M, FILE_WITHOUT_ACCURACY, GPS_30M]
            .iter()
            .map(|&gps| {
                let (mean, low) = route.error_pct(gps);
                format!("{mean:+7.1} ({low:+7.1})")
            })
            .collect();
        println!("{name:34}{}", row.join("  "));
    }
    println!("standing 10 min, metres by drift time {DRIFTS_SEC:?}");
    for accuracy in ACCURACIES_M {
        let row = DRIFTS_SEC.map(|t| format!("{:7.1}", standing_m(600, drifting(accuracy, t))));
        println!("{accuracy:3} m {}", row.concat());
    }
}

/// The tracker's live distance sums the moving legs of every fix; the saved
/// figure must not fall away from it on a run without stops.
#[test]
fn the_live_distance_agrees_with_the_saved_one() {
    for (name, route) in turns() {
        let pts = route.recorded(GPS_5M, 77);
        let live = crate::gps::track_distance_km(&pts, &[]);
        let saved = preview_track_figures(pts, &[]).0;
        assert!(
            (saved / live - 1.0).abs() < 0.03,
            "{name}: live {live:.2} km, saved {saved:.2} km"
        );
    }
}

/// A stop at the turn: the time standing there must not make the way back read
/// as part of the stop, which cost the whole run on an exact retrace. A long
/// stop may take the metres nearest the turn with it.
#[test]
fn a_stop_at_the_turn_keeps_the_way_back() {
    let still = Gps {
        noise_m: 0.0,
        ..GPS_5M
    };
    for gps in [still, GPS_5M, GPS_10M, FILE_WITHOUT_ACCURACY] {
        for secs in [10, 30, 120] {
            let route = Route::new()
                .to(1000.0, 0.0, 3.0)
                .stand(secs)
                .to(1006.0, 0.0, 3.0)
                .stand(secs)
                .to(0.0, 0.0, 3.0);
            let (mean, low) = route.error_pct(gps);
            assert!(
                mean > -3.0 && low > -4.0,
                "{secs} s at the turn, {} m: {mean:.1}% (worst {low:.1}%)",
                gps.accuracy_m
            );
        }
    }
}

/// `route` with a fix every other second, as a phone with the screen off
/// records.
fn every_other_second(mut route: Route) -> Vec<GpsPoint> {
    route.fixes = route.fixes.into_iter().step_by(2).collect();
    let mut pts = route.recorded(
        Gps {
            noise_m: 0.3,
            ..GPS_5M
        },
        77,
    );
    for (k, p) in (0..).zip(&mut pts) {
        p.observed_at += k;
    }
    pts
}

/// A runner leaves the route for 20 m, turns and comes back without stopping.
#[test]
fn a_short_detour_and_back_is_distance() {
    let route = Route::new()
        .to(300.0, 0.0, 2.5)
        .to(300.0, 20.0, 2.0)
        .to(300.0, 0.0, 2.0)
        .to(600.0, 0.0, 2.5);
    let metres = route.metres;
    let km = preview_track_figures(every_other_second(route), &[]).0;
    assert!(
        (km * 1000.0 - metres).abs() < 8.0,
        "ran {metres} m, saved {:.0} m",
        km * 1000.0
    );
}

/// Walking to a spot, standing there and walking back: the 26 s of standing do
/// not count, and the slow walk loses at most the 10 m nearest the spot each
/// way.
#[test]
fn a_stop_at_the_end_of_a_short_walk_costs_only_its_time() {
    let route = Route::new()
        .to(300.0, 0.0, 2.5)
        .to(320.0, 0.0, 1.0)
        .stand(26)
        .to(300.0, 0.0, 1.0)
        .to(0.0, 0.0, 2.5);
    let metres = route.metres;
    let walked_sec = 2.0 * (300.0 / 2.5 + 20.0);
    let (km, min) = preview_track_figures(every_other_second(route), &[]);
    assert!(
        (km * 1000.0 - metres).abs() < 20.0 && (min * 60.0 - walked_sec).abs() < 20.0,
        "ran {metres} m in {walked_sec} s, saved {:.0} m in {:.0} s",
        km * 1000.0,
        min * 60.0
    );
}

/// The first fixes after a cold start jump about at 20 to 30 m accuracy while
/// the runner still stands. Some of it is counted: a known error, here at its
/// worst.
#[test]
fn a_position_settling_at_the_start_adds_a_bounded_distance() {
    let unsettled = Gps {
        accuracy_m: 22.0,
        noise_m: 9.0,
        drift_sec: 6.0,
    };
    let mut worst = 0.0_f64;
    for seed in 0..10 {
        let mut pts = Route::new().stand(26).recorded(unsettled, seed);
        let from = pts[pts.len() - 1].observed_at + 1;
        let run = Route::straight(600.0).recorded(GPS_5M, seed);
        let alone = preview_track_figures(run.clone(), &[]).0;
        pts.extend(run.into_iter().zip(from..).map(|(p, t)| GpsPoint {
            observed_at: t,
            ..p
        }));
        let extra_m = (preview_track_figures(pts, &[]).0 - alone) * 1000.0;
        worst = worst.max(extra_m);
    }
    assert!(worst < 120.0, "up to {worst:.0} m added while standing");
}

/// A GPX with no `hdop`, imported and logged: the run keeps its distance, and
/// so does the record set on it.
#[test]
fn an_imported_out_and_back_run_keeps_its_distance_and_record() {
    let pts = Route::out_and_back(500.0, 6, 3.0, 3.0).recorded(FILE_WITHOUT_ACCURACY, 77);
    let bare: Vec<GpsPoint> = pts
        .into_iter()
        .map(|p| GpsPoint {
            accuracy_m: 0.0,
            ..p
        })
        .collect();
    let gpx = crate::gps::export_gpx(&bare, "run", &[], None);
    assert!(!gpx.contains("<hdop>"));
    let verdict = crate::import::import_run_file(gpx.as_bytes());
    let run = verdict.runs.into_iter().next().expect("an importable run");
    let app = Engine;
    let mut model = Model::default();
    let end = run.observed_at;
    app.update(
        log_run_track_seg(run.points, 0.0, 0.0, end, 7, run.segment_starts),
        &mut model,
    )
    .expect_only_render();
    app.update(set_today_ev(end / DAY_SEC), &mut model)
        .expect_only_render();
    let vm = app.view(&model);
    let km = vm.runs[0].distance_km;
    assert!((km / 6.0 - 1.0).abs() < 0.05, "ran 6.0 km: {km:.2} km");
    let five = vm
        .run_progress
        .expect("progress")
        .best_efforts
        .into_iter()
        .find(|b| b.distance_m == 5000)
        .expect("a 5 km effort");
    let sec = five.time_sec as f64;
    assert!((sec / (5000.0 / 3.0) - 1.0).abs() < 0.06, "5 km in {sec} s");
}
