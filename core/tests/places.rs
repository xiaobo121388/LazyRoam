//! Set LETANG_POI_FIXTURE to a real Mapsforge Shanghai .poi file to exercise this offline.
use lazyroam::request;
use serde_json::{json, Value};

fn call(body: Value) -> Value {
    let out: Value = serde_json::from_str(&request(&body.to_string())).unwrap();
    assert!(out.get("error").is_none(), "{out}");
    out
}

#[test]
#[ignore = "requires a separately downloaded Shanghai Mapsforge POI v5 file"]
fn shanghai_real_places() {
    let file = std::env::var("LETANG_POI_FIXTURE").expect("set LETANG_POI_FIXTURE to shanghai.poi");
    let metadata = call(json!({"op":"checkPoi","file":file}));
    assert!(!metadata["bounds"].as_str().unwrap().is_empty());
    for q in ["上海", "人民广场", "上海博物馆", ""] {
        let result = call(
            json!({"op":"search","query":q,"center":{"lat":31.2304,"lon":121.4737},"files":[file]}),
        );
        let rows = result["items"].as_array().unwrap();
        assert!(!rows.is_empty(), "No results for {q}");
        assert!(rows.iter().all(|e| e["name"].as_str().unwrap().contains(q)));
        assert_eq!(result["failed"], 0);
        println!(
            "query={q:?}, {} hits, first {}",
            rows.len(),
            rows[0]["name"]
        );
    }
}

#[test]
fn bad_packages_fail_locally_without_creating_files() {
    let dir = std::env::temp_dir().join(format!("lazyroam-poi-{}", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let missing = dir.join("missing.poi");
    let corrupt = dir.join("corrupt.poi");
    std::fs::write(&corrupt, b"not a database").unwrap();
    let result = call(
        json!({"op":"search","query":"test","center":{"lat":1,"lon":1},"files":[missing,corrupt]}),
    );
    assert_eq!(result["failed"], 2);
    assert_eq!(result["items"], json!([]));
    assert!(!missing.exists());
    let check = request(&json!({"op":"checkPoi","file":corrupt}).to_string());
    assert!(check.contains("error"));
    std::fs::remove_file(corrupt).unwrap();
    std::fs::remove_dir(dir).unwrap();
}
