use crate::geo::Point;
use serde::{Deserialize, Serialize};

pub const MAX_POINTS: usize = 50_000;
#[derive(Debug, Copy, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Mode {
    Fixed,
    Route,
    Stick,
}

#[derive(Debug, Serialize)]
pub struct Sample {
    #[serde(flatten)]
    pub point: Point,
    pub mode: Mode,
    pub speed: f64,
    pub bearing: f64,
    pub distance: f64,
    pub total: f64,
    pub elapsed: u64,
    pub paused: bool,
    pub completed: bool,
    pub index: usize,
    pub locked: bool,
    pub strength: f64,
}

#[derive(Debug)]
struct Segment {
    from: Point,
    target: Point,
    start: f64,
    end: f64,
    course: f64,
    index: usize,
}

#[derive(Debug)]
pub struct Path {
    legs: Vec<Segment>,
    pub total: f64,
}

impl Path {
    pub fn build(points: &[Point], repeat: bool) -> Result<Self, String> {
        if points.is_empty() || points.len() > MAX_POINTS {
            return Err("请选定位置，路线最多支持 50,000 个节点".into());
        }
        for point in points {
            point.checked()?;
        }
        let mut legs = Vec::new();
        let mut total = 0.;
        let count = points.len() - 1 + usize::from(repeat && points.len() > 1);
        for i in 0..count {
            let from = points[i];
            let target = points[(i + 1) % points.len()];
            let len = from.distance(target);
            if len < 0.001 {
                continue;
            }
            legs.push(Segment {
                from,
                target,
                start: total,
                end: total + len,
                course: from.bearing(target),
                index: i,
            });
            total += len;
        }
        Ok(Path { legs, total })
    }

    fn at(&self, d: f64) -> (Point, f64, usize) {
        let i = self.legs.partition_point(|leg| leg.end <= d);
        if let Some(leg) = self.legs.get(i) {
            let p = leg.from.offset(leg.course, d - leg.start);
            (p, p.bearing(leg.target), leg.index)
        } else {
            let leg = self.legs.last().expect("nonempty validated route");
            (leg.target, leg.course, leg.index + 1)
        }
    }
}

#[derive(Debug)]
pub struct Engine {
    path: Path,
    state: Sample,
    last_ms: u64,
    repeat: bool,
    pace: f64,
}

fn speed_checked(speed: f64) -> Result<f64, String> {
    if !(0.1..=100.).contains(&speed) {
        Err("速度须在 0.1–100 米/秒之间".into())
    } else {
        Ok(speed)
    }
}

impl Engine {
    pub fn new(
        mode: Mode,
        points: &[Point],
        speed: f64,
        repeat: bool,
        now: u64,
    ) -> Result<Self, String> {
        let repeat = repeat && mode == Mode::Route;
        let pace = speed_checked(speed)?;
        let path = Path::build(points, repeat)?;
        if mode == Mode::Route && path.legs.is_empty() {
            return Err("至少选择两个不同的路线节点".into());
        }
        if mode != Mode::Route && points.len() != 1 {
            return Err("请选择单个位置".into());
        }
        let mut state = Sample {
            point: points[0],
            mode,
            speed: 0.,
            bearing: 0.,
            distance: 0.,
            total: path.total,
            elapsed: 0,
            paused: false,
            completed: false,
            index: 0,
            locked: false,
            strength: 0.,
        };
        if mode == Mode::Route {
            state.bearing = path.legs[0].course;
            state.speed = pace;
        }
        Ok(Self {
            path,
            state,
            last_ms: now,
            repeat,
            pace,
        })
    }

    fn refresh_speed(&mut self) {
        let s = &mut self.state;
        s.speed = if s.paused || s.completed {
            0.
        } else {
            match s.mode {
                Mode::Fixed => 0.,
                Mode::Route => self.pace,
                Mode::Stick => self.pace * s.strength,
            }
        };
    }

    // Integrate using the previous input, before applying a new speed or joystick event.
    pub fn advance(&mut self, now: u64) -> &Sample {
        let dt = now.saturating_sub(self.last_ms);
        self.last_ms = self.last_ms.max(now);
        let s = &mut self.state;
        if dt == 0 || s.paused || s.completed {
            return s;
        }
        s.elapsed += dt;
        let delta = dt as f64 * 0.001 * s.speed;
        match s.mode {
            Mode::Fixed => (),
            Mode::Stick => {
                s.point = s.point.offset(s.bearing, delta);
                s.distance += delta;
            }
            Mode::Route => {
                s.distance += delta;
                let d = if self.repeat {
                    s.distance.rem_euclid(s.total)
                } else if s.distance >= s.total {
                    s.elapsed = s
                        .elapsed
                        .saturating_sub(((s.distance - s.total) * 1000. / s.speed).round() as u64);
                    s.completed = true;
                    s.speed = 0.;
                    s.distance = s.total;
                    s.total
                } else {
                    s.distance
                };
                (s.point, s.bearing, s.index) = self.path.at(d);
            }
        }
        s
    }
    pub fn pause(&mut self, now: u64, paused: bool) -> &Sample {
        self.advance(now);
        self.state.paused = paused;
        if paused && !self.state.locked {
            self.state.strength = 0.;
        }
        self.refresh_speed();
        &self.state
    }
    pub fn steer(&mut self, now: u64, bearing: f64, amount: f64) -> Result<&Sample, String> {
        if self.state.mode != Mode::Stick || !bearing.is_finite() || !amount.is_finite() {
            return Err("摇杆未启用或方向无效".into());
        }
        self.advance(now);
        if !self.state.paused {
            if amount > 0. {
                self.state.bearing = bearing.rem_euclid(360.);
            }
            self.state.strength = amount.clamp(0., 1.);
        }
        self.refresh_speed();
        Ok(&self.state)
    }
    /// A finger lift carries the final vector, even if the preceding move event was throttled.
    pub fn release_stick(
        &mut self,
        now: u64,
        bearing: f64,
        amount: f64,
    ) -> Result<&Sample, String> {
        self.steer(now, bearing, if self.state.locked { amount } else { 0. })
    }

    pub fn set_lock(&mut self, now: u64, enabled: bool) -> Result<&Sample, String> {
        if self.state.mode != Mode::Stick {
            return Err("仅摇杆模式可锁定移动".into());
        }
        self.advance(now);
        self.state.locked = enabled;
        if !enabled {
            self.state.strength = 0.;
        }
        self.refresh_speed();
        Ok(&self.state)
    }

    pub fn set_speed(&mut self, now: u64, speed: f64) -> Result<&Sample, String> {
        speed_checked(speed)?;
        self.advance(now);
        self.pace = speed;
        self.refresh_speed();
        Ok(&self.state)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn exact_stop_pause_and_resume() {
        let a = Point::default();
        let b = a.offset(90., 100.);
        let c = b.offset(0., 100.);
        let mut m = Engine::new(Mode::Route, &[a, a, b, c], 2., false, 5).unwrap();
        assert!((m.advance(12_505).distance - 25.).abs() < 0.001);
        m.pause(25_005, true);
        assert_eq!(m.advance(90_005).speed, 0.);
        assert!((m.advance(95_005).distance - 50.).abs() < 0.01);
        m.pause(100_005, false);
        m.set_speed(125_005, 4.).unwrap();
        let s = m.advance(200_005);
        assert!(s.completed && s.point == c);
        assert_eq!(s.elapsed, 75000);
        assert_eq!(s.speed, 0.);
    }
    #[test]
    fn closed_loop_no_jump() {
        let a = Point::default();
        let mut m = Engine::new(Mode::Route, &[a, a.offset(90., 50.)], 2., true, 0).unwrap();
        let s = m.advance(151000);
        assert!(!s.completed);
        assert!((a.distance(s.point) - 2.).abs() < 0.001);
        assert!((s.distance - 302.).abs() < 0.001);
    }
    #[test]
    fn joystick_release_and_invalid_input() {
        let a = Point::default();
        assert!(Engine::new(Mode::Route, &[a, a], 3., false, 0).is_err());
        assert!(Engine::new(Mode::Fixed, &[], 2., false, 0).is_err());
        let mut m = Engine::new(Mode::Stick, &[a], 2., false, 0).unwrap();
        m.steer(1000, 90., 0.5).unwrap();
        let p = m.steer(3000, 0., 0.).unwrap().point;
        assert!((p.distance(a) - 2.).abs() < 1e-6 && p.lon > 0.);
        assert_eq!(m.advance(9000).point, p);
        assert_eq!(m.advance(8000).elapsed, 9000);
    }

    #[test]
    fn stick_lock_holds_the_final_vector_until_retarget_or_unlock() {
        let mut m = Engine::new(Mode::Stick, &[Point::default()], 4., false, 0).unwrap();
        assert!(m.set_lock(1000, true).unwrap().locked);
        assert_eq!(m.advance(2000).distance, 0.);
        m.steer(2000, 0., 1.).unwrap();
        let f = m.release_stick(3000, -90., 0.5).unwrap();
        assert_eq!((f.bearing, f.speed, f.strength), (270., 2., 0.5));
        let start = f.point;
        let f = m.advance(7000);
        assert!((f.distance - 12.).abs() < 1e-8);
        assert!(f.point.lon < start.lon);
        m.set_speed(7000, 6.).unwrap();
        let f = m.release_stick(8000, 180., 1.).unwrap();
        assert_eq!((f.speed, f.distance), (6., 15.));
        let f = m.set_lock(9000, false).unwrap();
        assert_eq!((f.speed, f.strength, f.distance), (0., 0., 21.));
        assert!(!f.locked);
        assert_eq!(m.advance(20000).distance, 21.);
        m.steer(20000, 90., 1.).unwrap();
        assert_eq!(m.release_stick(21000, 90., 1.).unwrap().speed, 0.);
    }

    #[test]
    fn pause_freezes_lock_and_center_stops_without_disarming() {
        let mut m = Engine::new(Mode::Stick, &[Point::default()], 3., false, 0).unwrap();
        m.set_lock(0, true).unwrap();
        m.release_stick(0, 90., 0.75).unwrap();
        assert_eq!(m.pause(1000, true).speed, 0.);
        m.release_stick(1500, 180., 1.).unwrap();
        assert_eq!(m.advance(30000).distance, 2.25);
        let f = m.pause(30000, false);
        assert_eq!((f.speed, f.bearing), (2.25, 90.));
        let f = m.release_stick(31000, 0., 0.).unwrap();
        assert!(f.locked && f.speed == 0.);
        assert_eq!(m.advance(50000).distance, 4.5);
        m.release_stick(50000, 180., 1.).unwrap();
        m.pause(51000, true);
        m.set_lock(52000, false).unwrap();
        assert_eq!(m.pause(53000, false).speed, 0.);
        assert_eq!(m.advance(60000).distance, 7.5);
    }

    #[test]
    fn movement_lock_is_local_to_one_stick_session() {
        let p = Point::default();
        let mut a = Engine::new(Mode::Stick, &[p], 1., false, 0).unwrap();
        a.set_lock(0, true).unwrap();
        a.release_stick(0, 0., 1.).unwrap();
        let mut b = Engine::new(Mode::Stick, &[p], 1., false, 0).unwrap();
        let f = b.advance(10000);
        assert!(!f.locked && f.speed == 0. && f.strength == 0.);
        let mut fixed = Engine::new(Mode::Fixed, &[p], 1., false, 0).unwrap();
        assert!(fixed.set_lock(0, true).is_err());
        assert!(fixed.release_stick(0, 0., 1.).is_err());
        let mut route = Engine::new(Mode::Route, &[p, p.offset(0., 100.)], 1., false, 0).unwrap();
        assert!(route.set_lock(0, true).is_err());
        assert_eq!(route.advance(1000).speed, 1.);
    }
}
