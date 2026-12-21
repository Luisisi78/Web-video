use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use scraper::{Html, Selector};
use std::collections::HashSet;
use url::Url;

fn media_url(candidate: &str, base: &Url) -> Option<String> {
    let parsed = base.join(candidate.trim()).ok()?;
    if parsed.scheme() != "https" && parsed.scheme() != "http" { return None; }
    let value = parsed.to_string();
    let lower = value.to_ascii_lowercase();
    let path = lower.split('?').next().unwrap_or(&lower);
    // La extensión puede ir en la query (secure_hls.php?path=.../index.m3u8&sig=...)
    let valid = [".m3u8", ".mpd", ".mp4", ".webm", ".m4v", ".mov"]
        .iter().any(|ext| path.ends_with(ext) || lower.contains(ext));
    if valid { Some(value) } else { None }
}

fn extract(page_url: &str) -> Result<String, String> {
    let base = Url::parse(page_url).map_err(|e| e.to_string())?;
    if base.scheme() != "https" && base.scheme() != "http" {
        return Err("Only HTTP(S) supported".into());
    }
    let client = reqwest::blocking::Client::builder()
        .user_agent("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36 StreamRust/2")
        .redirect(reqwest::redirect::Policy::limited(8))
        .timeout(std::time::Duration::from_secs(18))
        .build().map_err(|e| e.to_string())?;
    let response = client.get(base.clone()).send().map_err(|e| e.to_string())?;
    if !response.status().is_success() { return Err(format!("HTTP {}", response.status())); }
    let html = response.text().map_err(|e| e.to_string())?;
    let document = Html::parse_document(&html);
    let selectors = [
        "video[src]", "video source[src]", "source[src]",
        "meta[property='og:video'][content]",
        "meta[property='og:video:url'][content]",
        "meta[name='twitter:player:stream'][content]"
    ];
    let mut found = Vec::new();
    let mut seen = HashSet::new();
    for selector_text in selectors {
        if let Ok(selector) = Selector::parse(selector_text) {
            for node in document.select(&selector) {
                let raw = node.value().attr("src").or_else(|| node.value().attr("content"));
                if let Some(raw) = raw {
                    if let Some(url) = media_url(raw, &base) {
                        if seen.insert(url.clone()) { found.push(url); }
                    }
                }
            }
        }
    }
    // Escaneo crudo: media embebido en scripts, con escapes \u0026 y \/.
    let unescaped = html
        .replace("\\u0026", "&")
        .replace("\\/", "/")
        .replace("&amp;", "&");
    for token in unescaped.split(|c: char| {
        c.is_whitespace() || matches!(c, '"' | '\'' | '<' | '>' | '\\' | '(' | ')' | '[' | ']')
    }) {
        let cleaned = token.trim_end_matches([';', ',', '}']);
        if let Some(url) = media_url(cleaned, &base) {
            if seen.insert(url.clone()) { found.push(url); }
        }
    }
    Ok(found.join("\n"))
}

#[no_mangle]
pub extern "system" fn Java_com_streamrust_player_RustExtractor_extractCandidates(
    mut env: JNIEnv, _class: JClass, page_url: JString
) -> jstring {
    let input: String = match env.get_string(&page_url) {
        Ok(value) => value.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let output = extract(&input).unwrap_or_default();
    match env.new_string(output) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
