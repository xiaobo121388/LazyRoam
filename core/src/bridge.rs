use crate::{
    geo::Point,
    gpx, library,
    motion::{Engine, Path},
    poi, release,
};
use serde::de::DeserializeOwned;
use serde_json::{json, Value};
use std::sync::Mutex;

static RUN: Mutex<Option<Engine>> = Mutex::new(None);

fn parse<T: DeserializeOwned>(v: &Value, key: &str) -> Result<T, String> {
    serde_json::from_value(v[key].clone()).map_err(|_| format!("缺少参数或格式不正确：{key}"))
}

fn execute(req: Value) -> Result<Value, String> {
    let op = req["op"].as_str().ok_or("请求缺少操作类型")?;
    let now = req["now"].as_u64().unwrap_or_default();
    match op {
        "checkRelease" => release::check(&req),
        "convert" => {
            let p: Point = parse(&req, "point")?;
            Ok(json!(p.wgs84(req["source"].as_str().unwrap_or("WGS84"))?))
        }
        "measure" => {
            let points: Vec<Point> = parse(&req, "points")?;
            let path = Path::build(&points, req["repeat"].as_bool().unwrap_or(false))?;
            Ok(json!({"distance":path.total}))
        }
        "start" => {
            let points: Vec<Point> = parse(&req, "points")?;
            let mut engine = Engine::new(
                parse(&req, "mode")?,
                &points,
                parse(&req, "speed")?,
                req["repeat"].as_bool().unwrap_or(false),
                now,
            )?;
            if req["locked"].as_bool().unwrap_or(false) {
                engine.set_lock(now, true)?;
            }
            let out = json!(engine.advance(now));
            *RUN.lock().map_err(|_| "运动引擎异常")? = Some(engine);
            Ok(out)
        }
        "stop" => {
            *RUN.lock().map_err(|_| "运动引擎异常")? = None;
            Ok(json!({}))
        }
        "tick" | "pause" | "resume" | "steer" | "releaseStick" | "lockStick" | "speed" => {
            let mut guard = RUN.lock().map_err(|_| "运动引擎异常")?;
            let engine = guard.as_mut().ok_or("模拟尚未启动")?;
            let state = match op {
                "steer" => engine.steer(now, parse(&req, "bearing")?, parse(&req, "strength")?)?,
                "releaseStick" => {
                    engine.release_stick(now, parse(&req, "bearing")?, parse(&req, "strength")?)?
                }
                "lockStick" => engine.set_lock(now, parse(&req, "locked")?)?,
                "speed" => engine.set_speed(now, parse(&req, "speed")?)?,
                "pause" | "resume" => engine.pause(now, op == "pause"),
                _ => engine.advance(now),
            };
            Ok(json!(state))
        }
        "search" => poi::search(&req),
        "cancelSearch" => {
            poi::cancel();
            Ok(json!({}))
        }
        "checkPoi" => poi::verify(req["file"].as_str().ok_or("地点库路径为空")?),
        "export" => Ok(
            json!({"xml":gpx::export(&serde_json::from_value(req).map_err(|_|"轨迹格式错误")?)?}),
        ),
        _ => library::manage(&req, op),
    }
}

/// No Android object is retained. Database calls never hold the motion mutex.
pub fn request(input: &str) -> String {
    let result = std::panic::catch_unwind(|| {
        let req: Value = serde_json::from_str(input).map_err(|_| "输入数据格式错误")?;
        execute(req)
    })
    .unwrap_or_else(|_| Err("本地引擎无法处理该数据".into()));
    result
        .unwrap_or_else(|error| json!({"error":error}))
        .to_string()
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_app_letang_location_Native_call(
    mut env: jni::JNIEnv,
    _this: jni::objects::JObject,
    input: jni::objects::JString,
) -> jni::sys::jstring {
    let input = match env.get_string(&input) {
        Ok(s) => String::from(s),
        Err(_) => return std::ptr::null_mut(),
    };
    match env.new_string(request(&input)) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn handles_missing_params_and_states() {
        assert!(request("bad json").contains("error"));
        assert!(
            request(r#"{"op":"start","mode":"fixed","points":[],"speed":1}"#).contains("error")
        );
        let sample = request(
            r#"{"op":"start","mode":"fixed","points":[{"lat":35.2,"lon":108}],"speed":3,"now":50}"#,
        );
        assert_eq!(serde_json::from_str::<Value>(&sample).unwrap()["lat"], 35.2);
        request(r#"{"op":"stop"}"#);
        assert!(request(r#"{"op":"tick"}"#).contains("error"));
    }
    #[test]
    fn import_transaction_and_history() {
        let tmp = std::env::temp_dir().join(format!(
            "lazyroam-test-{}-{}.sqlite",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        let mut req = json!({"op":"import","db":tmp,"xml":"<gpx><wpt lat='25' lon='105'/></gpx>"});
        let id = execute(req.clone()).unwrap()["id"].as_i64().unwrap();
        req["op"] = json!("list");
        req["favorite"] = json!(true);
        assert_eq!(execute(req.clone()).unwrap()["items"][0]["folder"], "GPX");
        req["op"] = json!("load");
        req["id"] = json!(id);
        let row = execute(req.clone()).unwrap();
        assert_eq!(row["points"][0]["lat"], 25.);
        req["op"] = json!("remove");
        execute(req.clone()).unwrap();
        req["op"] = json!("list");
        assert_eq!(execute(req.clone()).unwrap()["items"], json!([]));
        std::fs::remove_file(tmp).unwrap();
    }
}
