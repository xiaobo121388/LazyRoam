use crate::{geo::Point, motion::MAX_POINTS};
use quick_xml::{
    events::{BytesStart, Event},
    Reader,
};
use serde::{Deserialize, Serialize};
use std::fmt::Write;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Item {
    pub name: String,
    pub points: Vec<Point>,
}

fn location(tag: &BytesStart<'_>) -> Result<Point, String> {
    let mut p = Point {
        lat: f64::NAN,
        lon: f64::NAN,
    };
    for attr in tag.attributes() {
        let a = attr.map_err(|_| "GPX 点属性有误")?;
        let output = match a.key.as_ref() {
            b"lat" => &mut p.lat,
            b"lon" => &mut p.lon,
            _ => continue,
        };
        *output = std::str::from_utf8(a.value.as_ref())
            .map_err(|_| "坐标编码有误")?
            .parse()
            .map_err(|_| "GPX 坐标必须是数字")?;
    }
    p.checked()
}

/// Read tracks as independent segments. Never connect a discontinuity across a GPS recording gap.
pub fn parse(xml: &str) -> Result<Vec<Item>, String> {
    if xml.len() > 12 * 1024 * 1024 {
        return Err("GPX 文件超过 12 MB".into());
    }
    let mut reader = Reader::from_str(xml.trim_start_matches('\u{feff}'));
    reader.config_mut().expand_empty_elements = true;
    let mut stack = Vec::<Vec<u8>>::new();
    let mut data = Vec::new();
    let mut pts = Vec::new();
    let mut name = String::new();
    let mut reading_name = false;
    let mut count = 0;
    let mut root = false;
    let mut segment = 0;
    loop {
        match reader
            .read_event()
            .map_err(|_| "GPX 格式不完整，请检查文件")?
        {
            Event::Start(e) => {
                let key = e.local_name().as_ref().to_vec();
                if stack.len() > 48 {
                    return Err("GPX 内容嵌套过深".into());
                }
                let parent = stack.last().map(Vec::as_slice).unwrap_or_default();
                if stack.is_empty() {
                    if key != b"gpx" || root {
                        return Err("请选择 GPX 格式文件".into());
                    }
                    root = true;
                }
                let mut point = false;
                match (stack.len(), parent, key.as_slice()) {
                    (1, b"gpx", b"rte" | b"trk" | b"wpt") => {
                        name.clear();
                        pts.clear();
                        segment = 0;
                        point = key == b"wpt";
                    }
                    (2, b"rte" | b"trk" | b"wpt", b"name") => reading_name = true,
                    (2, b"trk", b"trkseg") => {
                        segment += 1;
                        pts.clear();
                    }
                    (2, b"rte", b"rtept") | (3, b"trkseg", b"trkpt")
                        if stack[1] == b"rte" || stack[1] == b"trk" =>
                    {
                        point = true
                    }
                    _ => {}
                }
                if point {
                    count += 1;
                    if count > MAX_POINTS {
                        return Err("单次导入最多支持 50,000 个点".into());
                    }
                    pts.push(location(&e)?);
                }
                stack.push(key);
            }
            Event::Text(t) if reading_name => {
                name.push_str(&t.decode().map_err(|_| "名称编码有误")?)
            }
            Event::CData(t) if reading_name => {
                name.push_str(&t.decode().map_err(|_| "名称编码有误")?)
            }
            Event::GeneralRef(r) if reading_name => {
                let s = format!("&{};", r.decode().map_err(|_| "无效文本")?);
                name.push_str(&quick_xml::escape::unescape(&s).map_err(|_| "无效文本引用")?);
            }
            Event::End(_) => {
                let key = stack.pop().ok_or("无效的 GPX 结束标记")?;
                if key == b"name" {
                    reading_name = false;
                }
                let finished = (stack.len() == 1 && (key == b"rte" || key == b"wpt"))
                    || (stack.len() == 2 && stack[1] == b"trk" && key == b"trkseg");
                if finished && !pts.is_empty() {
                    if data.len() >= 2000 {
                        return Err("单次最多导入 2,000 条记录".into());
                    }
                    let mut label = name.trim().chars().take(120).collect::<String>();
                    if label.is_empty() {
                        label = format!(
                            "导入{} {}",
                            if pts.len() == 1 { "地点" } else { "路线" },
                            data.len() + 1
                        );
                    }
                    if segment > 1 {
                        label.push_str(&format!(" · 第 {segment} 段"));
                    }
                    data.push(Item {
                        name: label,
                        points: std::mem::take(&mut pts),
                    });
                }
            }
            Event::DocType(_) => return Err("不支持包含 DTD 的文件".into()),
            Event::Eof => break,
            _ => {}
        }
    }
    if !stack.is_empty() || data.is_empty() {
        return Err("没有读取到完整的地点或线路".into());
    }
    Ok(data)
}

pub fn export(item: &Item) -> Result<String, String> {
    if item.points.is_empty() || item.points.len() > MAX_POINTS {
        return Err("地点或路线为空或过长".into());
    }
    for p in &item.points {
        p.checked()?;
    }
    let mut xml=String::from("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx xmlns=\"http://www.topografix.com/GPX/1/1\" version=\"1.1\" creator=\"LazyRoam\">\n");
    let label = quick_xml::escape::escape(&item.name);
    if item.points.len() == 1 {
        let p = item.points[0];
        writeln!(
            xml,
            "<wpt lat=\"{:.8}\" lon=\"{:.8}\"><name>{label}</name></wpt>",
            p.lat, p.lon
        )
        .unwrap();
    } else {
        writeln!(xml, "<trk><name>{label}</name><trkseg>").unwrap();
        for p in &item.points {
            writeln!(xml, "<trkpt lat=\"{:.8}\" lon=\"{:.8}\"/>", p.lat, p.lon).unwrap();
        }
        xml.push_str("</trkseg></trk>\n");
    }
    xml.push_str("</gpx>\n");
    Ok(xml)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn isolated_segments_and_round_trip() {
        let s = r#"<gpx><wpt lat="20" lon="110"><name>食堂 &amp; 园</name></wpt>
        <trk><name>晨练</name><trkseg><trkpt lat="0" lon="0"/><trkpt lat="1" lon="2"/></trkseg>
        <trkseg><trkpt lat="5" lon="2"/><trkpt lat="6" lon="2"/></trkseg></trk>
        <rte><rtept lat="1" lon="2"/><rtept lat="1.1" lon="2.1"/></rte></gpx>"#;
        let rows = parse(s).unwrap();
        assert_eq!(rows.len(), 4);
        assert_eq!(rows[0].name, "食堂 & 园");
        assert_eq!(rows[2].points[0].lat, 5.);
        assert_eq!(rows[2].name, "晨练 · 第 2 段");
        for row in rows {
            let restored = parse(&export(&row).unwrap()).unwrap();
            assert_eq!(restored[0].name, row.name);
            assert_eq!(restored[0].points, row.points);
        }
    }
    #[test]
    fn reject_invalid() {
        for input in [
            "<gpx/>",
            "<gpx><wpt lat='1' lon='2'/>",
            "<gpx><wpt lat='101' lon='4'/></gpx>",
            "<gpx><wpt lat='NaN' lon='1'/></gpx>",
            "<!DOCTYPE x><gpx/>",
            "<any><wpt lat='0' lon='0'/></any>",
        ] {
            assert!(parse(input).is_err(), "{input}");
        }
    }
}
