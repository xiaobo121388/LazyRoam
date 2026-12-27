use serde::{Deserialize, Serialize};
use std::f64::consts::PI;

pub const RADIUS: f64 = 6_371_008.8;
const X_PI: f64 = PI * 3000. / 180.;

#[derive(Copy, Clone, Debug, Default, Serialize, Deserialize, PartialEq)]
pub struct Point {
    pub lat: f64,
    pub lon: f64,
}

impl Point {
    pub fn checked(self) -> Result<Self, String> {
        if (-90.0..=90.0).contains(&self.lat) && (-180.0..=180.0).contains(&self.lon) {
            Ok(self)
        } else {
            Err("纬度须在 ±90° 内，经度须在 ±180° 内".into())
        }
    }

    pub fn distance(self, dest: Self) -> f64 {
        let a = ((dest.lat - self.lat).to_radians() * 0.5).sin().powi(2)
            + self.lat.to_radians().cos()
                * dest.lat.to_radians().cos()
                * ((dest.lon - self.lon).to_radians() * 0.5).sin().powi(2);
        2. * RADIUS * a.clamp(0., 1.).sqrt().asin()
    }

    pub fn bearing(self, dest: Self) -> f64 {
        let a = self.lat.to_radians();
        let b = dest.lat.to_radians();
        let d = (dest.lon - self.lon).to_radians();
        (d.sin() * b.cos())
            .atan2(a.cos() * b.sin() - a.sin() * b.cos() * d.cos())
            .to_degrees()
            .rem_euclid(360.)
    }

    pub fn offset(self, degrees: f64, metres: f64) -> Self {
        if metres == 0. {
            return self;
        }
        let a = self.lat.to_radians();
        let angle = degrees.to_radians();
        let arc = metres / RADIUS;
        let b = (a.sin() * arc.cos() + a.cos() * arc.sin() * angle.cos())
            .clamp(-1., 1.)
            .asin();
        let dlon = (angle.sin() * arc.sin() * a.cos()).atan2(arc.cos() - a.sin() * b.sin());
        Self {
            lat: b.to_degrees(),
            lon: (self.lon + dlon.to_degrees() + 180.).rem_euclid(360.) - 180.,
        }
    }

    // Common GCJ-02 approximation. Use only for explicitly selected input coordinates.
    fn gcj(self) -> Self {
        if !(72.004..=137.8347).contains(&self.lon) || !(0.8293..=55.8271).contains(&self.lat) {
            return self;
        }
        let (x, y) = (self.lon - 105., self.lat - 35.);
        let wave = |v: f64| (PI * v).sin();
        let common = 20. * (wave(6. * x) + wave(2. * x));
        let lat = -100.
            + 2. * x
            + 3. * y
            + 0.2 * y * y
            + 0.1 * x * y
            + 0.2 * x.abs().sqrt()
            + (common
                + 20. * wave(y)
                + 40. * wave(y / 3.)
                + 160. * wave(y / 12.)
                + 320. * wave(y / 30.))
                * 2.
                / 3.;
        let lon = 300.
            + x
            + 2. * y
            + 0.1 * x * x
            + 0.1 * x * y
            + 0.1 * x.abs().sqrt()
            + (common
                + 20. * wave(x)
                + 40. * wave(x / 3.)
                + 150. * wave(x / 12.)
                + 300. * wave(x / 30.))
                * 2.
                / 3.;
        let r = self.lat.to_radians();
        let e = 0.006_693_421_622_965_943;
        let m = 1. - e * r.sin().powi(2);
        Self {
            lat: self.lat + (lat * m * m.sqrt() / (6378245. * (1. - e))).to_degrees(),
            lon: self.lon + (lon * m.sqrt() / (6378245. * r.cos())).to_degrees(),
        }
    }

    pub fn wgs84(self, source: &str) -> Result<Self, String> {
        self.checked()?;
        let target = match source {
            "WGS84" => return Ok(self),
            "GCJ02" => self,
            "BD09" => {
                let (x, y) = (self.lon - 0.0065, self.lat - 0.006);
                let dist = x.hypot(y) - 0.00002 * (y * X_PI).sin();
                let angle = y.atan2(x) - 0.000003 * (x * X_PI).cos();
                Self {
                    lat: dist * angle.sin(),
                    lon: dist * angle.cos(),
                }
            }
            _ => return Err("不支持的坐标系".into()),
        };
        let mut guess = target;
        for _ in 0..6 {
            let projected = guess.gcj();
            guess.lat += target.lat - projected.lat;
            guess.lon += target.lon - projected.lon;
        }
        guess.checked()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn coordinate_reference() {
        let a = Point {
            lat: 39.908823,
            lon: 116.397470,
        };
        let b = a.gcj();
        assert!((b.lat - 39.910226).abs() < 0.00001);
        assert!((b.lon - 116.403714).abs() < 0.00001);
        assert!(b.wgs84("GCJ02").unwrap().distance(a) < 0.02);
        let bd = Point {
            lat: 39.916565,
            lon: 116.410086,
        };
        assert!(bd.wgs84("BD09").unwrap().distance(a) < 5.);
        assert!(Point { lat: 91., lon: 0. }.checked().is_err());
        assert!(Point {
            lat: f64::NAN,
            lon: 0.
        }
        .checked()
        .is_err());
    }
    #[test]
    fn across_dateline() {
        let a = Point {
            lat: -1.,
            lon: 179.999,
        };
        let b = a.offset(90., 500.);
        assert!(b.lon < 0.);
        assert!((b.distance(a) - 500.).abs() < 0.00001);
        assert!((a.bearing(b) - 90.).abs() < 0.0001);
    }
}
