use crate::geo::Point;
use rusqlite::{params, Connection, OpenFlags};
use serde_json::{json, Value};
use std::{
    path::Path,
    sync::atomic::{AtomicU64, Ordering},
};

static GENERATION: AtomicU64 = AtomicU64::new(0);
pub fn cancel() {
    GENERATION.fetch_add(1, Ordering::Relaxed);
}

fn open(path: &str) -> Result<Connection, String> {
    let db = Connection::open_with_flags(
        Path::new(path),
        OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_NO_MUTEX,
    )
    .map_err(|_| "无法读取地点搜索包")?;
    db.execute_batch("PRAGMA trusted_schema=OFF;PRAGMA query_only=ON;PRAGMA cache_size=-2048;")
        .map_err(|_| "地点库无法打开")?;
    Ok(db)
}
fn validate(db: &Connection) -> Result<String, String> {
    let version: String = db
        .query_row("SELECT value FROM metadata WHERE name='version'", [], |r| {
            r.get(0)
        })
        .map_err(|_| "未找到搜索包版本")?;
    if !matches!(version.as_str(), "4" | "5") {
        return Err("仅支持 Mapsforge v4 / v5 地点库".into());
    }
    db.query_row("SELECT p.data,i.minLat,i.minLon FROM poi_data_fts p JOIN poi_index i ON i.id=p.rowid LIMIT 1",[],|_|Ok(()))
        .map_err(|_|"搜索包缺少地点或空间索引")?;
    db.query_row("SELECT value FROM metadata WHERE name='bounds'", [], |r| {
        r.get(0)
    })
    .map_err(|_| "搜索包缺少地理范围".into())
}
pub fn verify(path: &str) -> Result<Value, String> {
    let db = open(path)?;
    let bounds = validate(&db)?;
    let ok: String = db
        .query_row("PRAGMA quick_check(1)", [], |r| r.get(0))
        .map_err(|_| "地点数据校验失败")?;
    if ok != "ok" {
        return Err("地点数据已损坏".into());
    }
    Ok(json!({"bounds":bounds}))
}

fn tag<'a>(data: &'a str, key: &str) -> Option<&'a str> {
    data.split('\r')
        .find_map(|item| item.strip_prefix(key))
        .filter(|t| !t.trim().is_empty())
}

fn lookup(
    db: &Connection,
    q: &str,
    center: Point,
    results: &mut Vec<(f64, String, Point)>,
) -> rusqlite::Result<()> {
    // LIKE works for one- and two-character Chinese place names as well as longer FTS trigrams.
    let mut st = if q.is_empty() {
        db.prepare(
            "SELECT p.data,i.minLat,i.minLon FROM poi_index i JOIN poi_data p ON p.id=i.id
         WHERE i.minLat BETWEEN ?1 AND ?2 AND i.minLon BETWEEN ?3 AND ?4
         ORDER BY (i.minLat-?5)*(i.minLat-?5)+(i.minLon-?6)*(i.minLon-?6) LIMIT 90",
        )?
    } else {
        db.prepare(
            "SELECT p.data,i.minLat,i.minLon FROM poi_data_fts p JOIN poi_index i ON i.id=p.rowid
        WHERE p.data LIKE ?1 LIMIT 220",
        )?
    };
    let mut rows = if q.is_empty() {
        st.query(params![
            center.lat - 0.06,
            center.lat + 0.06,
            center.lon - 0.08,
            center.lon + 0.08,
            center.lat,
            center.lon
        ])?
    } else {
        st.query([format!("%{}%", q)])?
    };
    while let Some(row) = rows.next()? {
        let data: String = row.get(0)?;
        let p = Point {
            lat: row.get(1)?,
            lon: row.get(2)?,
        };
        if p.checked().is_err() {
            continue;
        }
        let names = [
            tag(&data, "name:zh="),
            tag(&data, "name="),
            tag(&data, "name:en="),
        ];
        if let Some(name) = names
            .into_iter()
            .flatten()
            .find(|s| s.to_lowercase().contains(q))
        {
            results.push((center.distance(p), name.chars().take(120).collect(), p));
        };
    }
    Ok(())
}

pub fn search(req: &Value) -> Result<Value, String> {
    let generation = GENERATION.load(Ordering::Relaxed);
    let center = serde_json::from_value::<Point>(req["center"].clone())
        .map_err(|_| "缺少中心点")?
        .checked()?;
    let q = req["query"].as_str().unwrap_or("").trim().to_lowercase();
    if q.chars().count() > 100 {
        return Err("搜索内容过长".into());
    }
    let mut results = Vec::new();
    let mut failed = 0;
    for file in req["files"].as_array().ok_or("缺少地点库")? {
        if GENERATION.load(Ordering::Relaxed) != generation {
            break;
        }
        let Ok(db) = open(file.as_str().unwrap_or("")) else {
            failed += 1;
            continue;
        };
        db.progress_handler(
            3000,
            Some(move || GENERATION.load(Ordering::Relaxed) != generation),
        )
        .map_err(|_| "搜索取消处理初始化失败")?;
        if lookup(&db, &q, center, &mut results).is_err() {
            failed += 1;
        }
    }
    results.sort_by(|a, b| {
        let score = |s: &str| {
            if s == q {
                0
            } else if s.starts_with(&q) {
                1
            } else {
                2
            }
        };
        score(&a.1.to_lowercase())
            .cmp(&score(&b.1.to_lowercase()))
            .then(a.0.total_cmp(&b.0))
    });
    results.dedup_by(|a, b| a.1 == b.1 && a.2.distance(b.2) < 2.);
    let items: Vec<_> = results
        .into_iter()
        .take(40)
        .map(|(d, name, p)| json!({"name":name,"distance":d,"lat":p.lat,"lon":p.lon}))
        .collect();
    Ok(json!({"items":items,"failed":failed}))
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn short_chinese_names_and_nearby() {
        let db = Connection::open_in_memory().unwrap();
        db.execute_batch("CREATE TABLE metadata(name TEXT,value TEXT);
            INSERT INTO metadata VALUES('version','5'),('bounds','30,110,48,130');
            CREATE TABLE poi_data(id INTEGER PRIMARY KEY,data TEXT);
            CREATE VIRTUAL TABLE poi_index USING rtree(id,minLat,maxLat,minLon,maxLon);
            CREATE VIRTUAL TABLE poi_data_fts USING fts5(data,content='poi_data',content_rowid='id',tokenize='trigram',detail='none');
            INSERT INTO poi_index VALUES(1,39.9,39.9,116.4,116.4);
            INSERT INTO poi_data VALUES(1,'name=故宫博物院');
            INSERT INTO poi_data_fts(poi_data_fts) VALUES('rebuild');PRAGMA trusted_schema=OFF;").unwrap();
        assert!(validate(&db).is_ok());
        for q in ["故宫", "博物院", ""] {
            let mut res = vec![];
            lookup(
                &db,
                q,
                Point {
                    lat: 39.9,
                    lon: 116.4,
                },
                &mut res,
            )
            .unwrap();
            assert_eq!(res[0].1, "故宫博物院");
        }
    }
}
