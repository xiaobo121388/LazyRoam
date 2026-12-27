//! Private user library. Downloaded POIs never share the writable database.
use crate::{gpx::Item, motion::Path};
use rusqlite::{params, Connection, OptionalExtension};
use serde_json::{json, Value};

fn err(_e: rusqlite::Error) -> String {
    "本地资料库操作失败，请检查可用空间".into()
}

pub fn open(path: &str) -> Result<Connection, String> {
    let db = Connection::open(path).map_err(err)?;
    db.execute_batch("PRAGMA trusted_schema=OFF;
        CREATE TABLE IF NOT EXISTS entry(
          id INTEGER PRIMARY KEY,name TEXT NOT NULL, points TEXT NOT NULL,
          n INTEGER NOT NULL, length REAL NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL,
          favorite INTEGER NOT NULL DEFAULT 0, pinned INTEGER NOT NULL DEFAULT 0,
          folder TEXT NOT NULL DEFAULT '', history INTEGER NOT NULL DEFAULT 0, modified INTEGER NOT NULL
        );
        CREATE INDEX IF NOT EXISTS library_sort ON entry(favorite,pinned,modified);
        CREATE INDEX IF NOT EXISTS entry_position ON entry(lat,lon,n);
        CREATE TABLE IF NOT EXISTS queries(term TEXT PRIMARY KEY,used INTEGER NOT NULL);
        PRAGMA user_version=1;").map_err(err)?;
    Ok(db)
}

fn text(v: &Value, k: &str) -> String {
    v[k].as_str()
        .unwrap_or_default()
        .trim()
        .chars()
        .take(120)
        .collect()
}

fn flag(v: &Value, k: &str) -> bool {
    v[k].as_bool().unwrap_or(false)
}

fn save(db: &Connection, row: &Item, req: &Value, now: i64, history: bool) -> Result<i64, String> {
    let name: String = row.name.trim().chars().take(128).collect();
    if name.is_empty() {
        return Err("请填写名称".into());
    }
    let path = Path::build(&row.points, false)?;
    let first = row.points[0];
    let count = row.points.len() as i64;
    let data = serde_json::to_string(&row.points).map_err(|_| "轨迹写入失败")?;
    let id = req["id"].as_i64().unwrap_or(0);
    let folder = text(req, "folder");
    let pinned = flag(req, "pinned");
    if history {
        let existing=db.query_row("SELECT id FROM entry WHERE lat=? AND lon=? AND n=? AND points=? ORDER BY favorite DESC,modified DESC LIMIT 1",
            params![first.lat,first.lon,count,data],|r|r.get::<_,i64>(0)).optional().map_err(err)?;
        if let Some(id) = existing {
            db.execute("UPDATE entry SET history=? WHERE id=?", params![now, id])
                .map_err(err)?;
            return Ok(id);
        }
    } else if id > 0 {
        let n=db.execute("UPDATE entry SET name=?, points=?, n=?,length=?,lat=?,lon=?,favorite=1,pinned=?,folder=?,modified=? WHERE id=?",
            params![name,data,count,path.total,first.lat,first.lon,pinned,folder,now,id]).map_err(err)?;
        if n > 0 {
            return Ok(id);
        }
    }
    db.execute(
        "INSERT INTO entry(name,points,n,length,lat,lon,favorite,pinned,folder,history,modified)
        VALUES(?,?,?,?,?,?,?,?,?,?,?)",
        params![
            name,
            data,
            count,
            path.total,
            first.lat,
            first.lon,
            !history,
            pinned,
            folder,
            if history { now } else { 0 },
            now
        ],
    )
    .map_err(err)?;
    Ok(db.last_insert_rowid())
}

pub fn manage(req: &Value, op: &str) -> Result<Value, String> {
    let path = req["db"].as_str().ok_or("资料库路径为空")?;
    let mut db = open(path)?;
    let id = req["id"].as_i64().unwrap_or(0);
    let now = req["time"].as_i64().unwrap_or(1).max(1);
    match op {
        "save" | "record"=>{
            let item:Item=serde_json::from_value(req.clone()).map_err(|_|"地点格式错误")?;
            let tx=db.transaction().map_err(err)?;
            let id=save(&tx,&item,req,now,op=="record")?;
            if op=="record"{
                tx.execute_batch("UPDATE entry SET history=0 WHERE id IN
                   (SELECT id FROM entry WHERE history>0 ORDER BY history DESC,id DESC LIMIT -1 OFFSET 200);
                   DELETE FROM entry WHERE favorite=0 AND history=0;").map_err(err)?;
            }
            tx.commit().map_err(err)?;
            Ok(json!({"id":id}))
        }
        "import"=>{
            let rows=crate::gpx::parse(req["xml"].as_str().ok_or("GPX 内容为空")?)?;
            let tx=db.transaction().map_err(err)?;
            let mut first=0;
            for row in &rows {
                let new_id=save(&tx,row,&json!({"folder":"GPX"}),now,false)?;
                if first==0{first=new_id;}
            }
            tx.commit().map_err(err)?;
            Ok(json!({"count":rows.len(),"id":first}))
        }
        "list"=>{
            let favorite=flag(req,"favorite");
            let sql=if favorite {
                "SELECT id,name,n,length,lat,lon,favorite,pinned,folder,modified FROM entry WHERE favorite=1 ORDER BY pinned DESC,modified DESC,id DESC"
            } else {
                "SELECT id,name,n,length,lat,lon,favorite,pinned,folder,history FROM entry WHERE history>0 ORDER BY history DESC,id DESC"
            };
            let mut st=db.prepare(sql).map_err(err)?;
            let entries=st.query_map([],|r|Ok(json!({
                "id":r.get::<_,i64>(0)?, "name":r.get::<_,String>(1)?,"count":r.get::<_,i64>(2)?,"distance":r.get::<_,f64>(3)?,
                "lat":r.get::<_,f64>(4)?,"lon":r.get::<_,f64>(5)?,"favorite":r.get::<_,bool>(6)?,"pinned":r.get::<_,bool>(7)?,
                "folder":r.get::<_,String>(8)?,"time":r.get::<_,i64>(9)?
            }))).map_err(err)?.collect::<Result<Vec<_>,_>>().map_err(err)?;
            Ok(json!({"items":entries}))
        }
        "load"=>{
            db.query_row("SELECT name,points,favorite,pinned,folder FROM entry WHERE id=?",params![id],|r|{
                Ok(json!({"id":id,"name":r.get::<_,String>(0)?,"points":serde_json::from_str::<Value>(&r.get::<_,String>(1)?).unwrap_or(Value::Null),
                    "favorite":r.get::<_,bool>(2)?,"pinned":r.get::<_,bool>(3)?,"folder":r.get::<_,String>(4)?}))
            }).map_err(|_|"该记录已不存在".into())
        }
        "remove"|"clearHistory"=>{
            let tx=db.transaction().map_err(err)?;
            if op=="clearHistory"{
                tx.execute_batch("UPDATE entry SET history=0;DELETE FROM queries;").map_err(err)?;
            } else if flag(req,"favorite") {
                tx.execute("UPDATE entry SET favorite=0,pinned=0,folder='' WHERE id=?",[id]).map_err(err)?;
            } else {
                tx.execute("UPDATE entry SET history=0 WHERE id=?",[id]).map_err(err)?;
            }
            tx.execute("DELETE FROM entry WHERE favorite=0 AND history=0",[]).map_err(err)?;
            tx.commit().map_err(err)?;
            Ok(json!({}))
        }
        "queries"=>{
            let query=text(req,"query");
            if !query.is_empty(){
                db.execute("INSERT OR REPLACE INTO queries VALUES(?,?)",params![query,now]).map_err(err)?;
                db.execute("DELETE FROM queries WHERE term IN (SELECT term FROM queries ORDER BY used DESC LIMIT -1 OFFSET 12)",[]).map_err(err)?;
            }
            if flag(req,"clear"){ db.execute("DELETE FROM queries",[]).map_err(err)?; }
            let mut stmt=db.prepare("SELECT term FROM queries ORDER BY used DESC").map_err(err)?;
            let items=stmt.query_map([],|r|r.get::<_,String>(0)).map_err(err)?.collect::<Result<Vec<_>,_>>().map_err(err)?;
            Ok(json!({"items":items}))
        }
        _=> Err("未知资料库操作".into())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn history_preserves_favorites() {
        let db = open(":memory:").unwrap();
        let a = Item {
            name: "散步".into(),
            points: vec![crate::geo::Point {
                lat: 22.,
                lon: 110.,
            }],
        };
        let id = save(&db, &a, &json!({"folder":"常用","pinned":true}), 100, false).unwrap();
        assert_eq!(save(&db, &a, &json!({}), 200, true).unwrap(), id);
        let data = db
            .query_row(
                "SELECT folder,history,favorite,pinned FROM entry",
                [],
                |r| {
                    Ok((
                        r.get::<_, String>(0)?,
                        r.get::<_, i64>(1)?,
                        r.get::<_, bool>(2)?,
                        r.get::<_, bool>(3)?,
                    ))
                },
            )
            .unwrap();
        assert_eq!(data, ("常用".into(), 200, true, true));
    }
}
