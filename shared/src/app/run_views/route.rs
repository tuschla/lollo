//! A run's route as a small drawing: its shape without its place.

use crate::gps::GpsPoint;

/// The most points of a thumbnail.
const ROUTE_POINTS: usize = 40;

/// The side of the square a route is drawn in.
pub(in crate::app) const ROUTE_BOX: f64 = 1000.0;

/// The detail a thumbnail keeps, in box units: a deviation under it is less
/// than a pixel at the size the shells draw.
const ROUTE_DETAIL: f64 = 5.0;

/// The route of a QC'd track as `[x0, y0, x1, y1, …]` in a [`ROUTE_BOX`] square,
/// north up, y down, the longer side filling the box and the shorter one
/// centered. At most [`ROUTE_POINTS`] points, the ones that shape the line.
/// Empty for a track that covers no ground. No position, scale or direction of
/// travel beyond the point order can be read back from it.
pub(super) fn route_thumb(track: &[GpsPoint]) -> Vec<u16> {
    let Some(origin) = track.first() else {
        return Vec::new();
    };
    // Equirectangular around the start: exact enough at the length of a run.
    let shrink = origin.lat.to_radians().cos();
    let flat: Vec<(f64, f64)> = track
        .iter()
        .map(|p| {
            // The short way round, so a run over the date line stays whole.
            let lon = (p.lon - origin.lon + 540.0).rem_euclid(360.0) - 180.0;
            (lon * shrink, origin.lat - p.lat)
        })
        .collect();
    let bounds = |pick: fn(&(f64, f64)) -> f64| {
        flat.iter()
            .map(pick)
            .fold((f64::INFINITY, f64::NEG_INFINITY), |(lo, hi), v| {
                (lo.min(v), hi.max(v))
            })
    };
    let ((x0, x1), (y0, y1)) = (bounds(|p| p.0), bounds(|p| p.1));
    let side = (x1 - x0).max(y1 - y0);
    if !(side.is_finite() && side > 0.0) {
        return Vec::new();
    }
    let scale = ROUTE_BOX / side;
    let inset = |span: f64| (ROUTE_BOX - span * scale) / 2.0;
    let (left, top) = (inset(x1 - x0), inset(y1 - y0));
    let boxed: Vec<(f64, f64)> = flat
        .iter()
        .map(|(x, y)| ((x - x0) * scale + left, (y - y0) * scale + top))
        .collect();
    shape_points(&boxed)
        .into_iter()
        .flat_map(|i| [boxed[i].0, boxed[i].1])
        .map(|v| v.round().clamp(0.0, ROUTE_BOX) as u16)
        .collect()
}

/// The indices of the points that shape `line`, ascending: the ends, then
/// again and again the point farthest from the line drawn so far
/// (Douglas-Peucker, the largest deviation first), until [`ROUTE_POINTS`] are
/// kept or no point is [`ROUTE_DETAIL`] off.
fn shape_points(line: &[(f64, f64)]) -> Vec<usize> {
    let farthest = |a: usize, b: usize| -> (f64, usize) {
        let ((ax, ay), (bx, by)) = (line[a], line[b]);
        let (dx, dy) = (bx - ax, by - ay);
        let len2 = dx * dx + dy * dy;
        let mut top = (0.0, a);
        for (i, &(x, y)) in line.iter().enumerate().take(b).skip(a + 1) {
            // Distance to the segment, so a loop's far side counts too.
            let t = if len2 > 0.0 {
                (((x - ax) * dx + (y - ay) * dy) / len2).clamp(0.0, 1.0)
            } else {
                0.0
            };
            let (ex, ey) = (x - ax - t * dx, y - ay - t * dy);
            let d2 = ex * ex + ey * ey;
            if d2 > top.0 {
                top = (d2, i);
            }
        }
        top
    };
    let last = line.len() - 1;
    let mut kept = vec![0, last];
    // The pieces between kept points, each with its farthest point.
    let mut pieces = vec![(farthest(0, last), 0, last)];
    while kept.len() < ROUTE_POINTS {
        let Some(top) = (0..pieces.len()).max_by(|&a, &b| pieces[a].0.0.total_cmp(&pieces[b].0.0))
        else {
            break;
        };
        let ((d2, i), a, b) = pieces.swap_remove(top);
        if d2 < ROUTE_DETAIL * ROUTE_DETAIL {
            break;
        }
        kept.push(i);
        pieces.push((farthest(a, i), a, i));
        pieces.push((farthest(i, b), i, b));
    }
    kept.sort_unstable();
    kept.dedup();
    kept
}
