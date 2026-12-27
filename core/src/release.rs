//! GitHub provides the latest stable release. Never follow URLs supplied in release notes.
use serde::Deserialize;
use serde_json::{json, Value};

#[derive(Deserialize)]
struct Release {
    tag_name: String,
    draft: bool,
    prerelease: bool,
    body: Option<String>,
    #[serde(default)]
    assets: Vec<Asset>,
}

#[derive(Deserialize)]
struct Asset {
    name: String,
    state: String,
    size: u64,
}

fn version(tag: &str) -> Option<[u32; 3]> {
    let number = tag.strip_prefix(['v', 'V']).unwrap_or(tag);
    let mut result = [0; 3];
    let mut parts = number.split('.');
    for part in &mut result {
        let token = parts.next()?;
        if !token.bytes().all(|b| b.is_ascii_digit()) || (token.starts_with('0') && token.len() > 1)
        {
            return None;
        }
        *part = token.parse().ok()?;
    }
    parts.next().is_none().then_some(result)
}

pub fn check(req: &Value) -> Result<Value, String> {
    let current = req["current"]
        .as_str()
        .and_then(version)
        .ok_or("当前版本号无效")?;
    let release = match req["metadata"].as_str() {
        Some(body) => serde_json::from_str::<Release>(body).map_err(|_| "发布信息格式无效")?,
        // A redirect from this project's /releases/latest endpoint can confirm the tag
        // during API rate limiting. Without asset metadata we only offer the release page.
        None => Release {
            tag_name: req["tag"].as_str().ok_or("缺少版本号")?.to_owned(),
            draft: false,
            prerelease: false,
            body: None,
            assets: vec![],
        },
    };
    if release.draft || release.prerelease {
        return Err("该版本尚未正式发布".into());
    }
    let latest = version(&release.tag_name).ok_or("发布版本号无效")?;
    if latest <= current {
        return Ok(json!({"available": false}));
    }
    let suffix = match req["abi"].as_str() {
        Some("arm64-v8a") => Some(""),
        Some("x86_64") => Some("-x86_64"),
        _ => None,
    };
    let name = format!("LazyRoam-v{}.{}.{}", latest[0], latest[1], latest[2]);
    let asset = suffix.and_then(|suffix| {
        let expected = format!("{name}{suffix}.apk");
        release
            .assets
            .iter()
            .find(|a| a.state == "uploaded" && a.size > 0 && a.name == expected)
    });
    Ok(json!({
        "available": true,
        "tag": release.tag_name,
        "body": release.body.unwrap_or_default().chars().take(2000).collect::<String>(),
        "file": asset.map(|a| &a.name),
        "size": asset.map(|a| a.size),
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn from_tag(current: &str, tag: &str) -> Result<Value, String> {
        check(&json!({"current":current, "tag":tag, "abi":"arm64-v8a"}))
    }

    #[test]
    fn stable_versions_are_compared_numerically() {
        for (local, tag, available) in [
            ("1.0.2", "v1.0.2", false),
            ("1.0.2", "1.0.1", false),
            ("1.0.9", "v1.0.10", true),
            ("1.9.15", "V1.10.0", true),
            ("1.10.0", "v1.9.99", false),
            ("1.20.99", "2.0.0", true),
        ] {
            let result = from_tag(local, tag).unwrap();
            assert_eq!(result["available"], available);
            if available {
                assert_eq!(result["tag"], tag);
                assert!(result["file"].is_null());
            }
        }
    }

    #[test]
    fn skip_unsafe_or_non_stable_tags_and_invalid_json() {
        for tag in [
            "",
            "v1.3",
            "v2.1.0-beta.1",
            "v1.20.0/..",
            "2.0.0?x",
            "V02.0.0",
            "v4294967296.0.0",
            "3.0.0.1",
            "v+3.0.0",
            "v2..0",
            "https://example.org",
        ] {
            assert!(from_tag("1.0.2", tag).is_err(), "{tag}");
        }
        for meta in [
            "not JSON",
            r#"{"tag_name":"v2.0.0"}"#,
            r#"{"tag_name":"v2.0.0","draft":true,"prerelease":false}"#,
            r#"{"tag_name":"v2.0.0","draft":false,"prerelease":true}"#,
        ] {
            assert!(check(&json!({"current":"1.0.2","metadata":meta})).is_err());
        }
    }

    #[test]
    fn only_use_uploaded_apks_for_the_installed_abi() {
        let data = json!({
            "tag_name":"v1.2.3","draft":false,"prerelease":false,
            "body":"更新说明".repeat(1000),
            "assets":[
                {"name":"LazyRoam-v1.2.3.apk.sha256","size":234,"state":"uploaded"},
                {"name":"other.apk","size":321,"state":"uploaded"},
                {"name":"LazyRoam-v1.2.3-x86_64.apk","size":21,"state":"uploaded"},
                {"name":"LazyRoam-v1.2.3.apk","size":222,"state":"new"},
                {"name":"LazyRoam-v1.2.3.apk","size":0,"state":"uploaded"},
                {"name":"LazyRoam-v1.2.3.apk","size":42,"state":"uploaded",
                 "browser_download_url":"https://example.org/untrusted.apk"}
            ]
        });
        for (abi, file, size) in [
            ("arm64-v8a", "LazyRoam-v1.2.3.apk", 42),
            ("x86_64", "LazyRoam-v1.2.3-x86_64.apk", 21),
        ] {
            let result =
                check(&json!({"current":"1.2.2","metadata":data.to_string(),"abi":abi})).unwrap();
            assert_eq!(result["file"], file);
            assert_eq!(result["size"], size);
            assert_eq!(result["body"].as_str().unwrap().chars().count(), 2000);
            assert!(!result.to_string().contains("example.org"));
        }
        let result =
            check(&json!({"current":"1.2.2","metadata":data.to_string(),"abi":"unknown"})).unwrap();
        assert!(result["file"].is_null());
        assert_eq!(result["available"], true);
    }

    #[test]
    fn no_asset_still_offers_the_release_page() {
        let metadata = r#"{"tag_name":"v1.1.0","draft":false,"prerelease":false,"body":null}"#;
        let result = check(&json!({"current":"1.0.2","metadata":metadata,"abi":"x86_64"})).unwrap();
        assert_eq!(result["tag"], "v1.1.0");
        assert_eq!(result["body"], "");
        assert!(result["file"].is_null());
    }
}
