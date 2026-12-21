use adblock::{Engine, Request};
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jstring};
use jni::JNIEnv;
use once_cell::sync::Lazy;
use std::sync::Mutex;
use url::Url;

static ENGINE: Lazy<Mutex<Option<Engine>>> = Lazy::new(|| Mutex::new(None));

fn init_engine(text: &str) -> bool {
    let engine = Engine::new_with_list_text(text.to_owned());
    if let Ok(mut slot) = ENGINE.lock() {
        *slot = Some(engine);
        true
    } else {
        false
    }
}

fn request_type(url: &str, accept: &str, is_main_frame: bool, is_subframe: bool) -> &'static str {
    if is_main_frame { return "document"; }
    if is_subframe { return "subdocument"; }
    let a = accept.to_ascii_lowercase();
    let u = url.to_ascii_lowercase();
    if a.contains("text/css") || u.contains(".css?") || u.ends_with(".css") { "stylesheet" }
    else if a.contains("javascript") || u.contains(".js?") || u.ends_with(".js") { "script" }
    else if a.contains("image/") || [".png", ".jpg", ".jpeg", ".gif", ".webp", ".svg"].iter().any(|e| u.contains(e)) { "image" }
    else if a.contains("video/") || a.contains("audio/") || u.contains(".m3u8") || u.contains(".mp4") || u.contains(".ts?") { "media" }
    else if a.contains("font/") || [".woff", ".woff2", ".ttf", ".otf"].iter().any(|e| u.contains(e)) { "font" }
    else if a.contains("application/json") || a.contains("text/plain") { "xmlhttprequest" }
    else { "other" }
}

fn check(url: &str, source: &str, accept: &str, main: bool, subframe: bool) -> bool {
    let parsed = match Url::parse(url) { Ok(v) => v, Err(_) => return false };
    if parsed.scheme() != "http" && parsed.scheme() != "https" { return false; }
    let kind = request_type(url, accept, main, subframe);
    let request = match Request::new(url, source, kind, "GET") { Ok(v) => v, Err(_) => return false };
    let guard = match ENGINE.lock() { Ok(v) => v, Err(_) => return false };
    match guard.as_ref() {
        Some(engine) => engine.check_network_request(&request).should_block(),
        None => false
    }
}

#[no_mangle]
pub extern "system" fn Java_com_streamrust_player_NativeAdblock_init(
    mut env: JNIEnv, _class: JClass, rules: JString
) -> jboolean {
    let text: String = match env.get_string(&rules) { Ok(v) => v.into(), Err(_) => return 0 };
    if init_engine(&text) { 1 } else { 0 }
}

#[no_mangle]
pub extern "system" fn Java_com_streamrust_player_NativeAdblock_shouldBlock(
    mut env: JNIEnv, _class: JClass, url: JString, source: JString,
    accept: JString, main: jboolean, subframe: jboolean
) -> jboolean {
    let u: String = match env.get_string(&url) { Ok(v) => v.into(), Err(_) => return 0 };
    let s: String = match env.get_string(&source) { Ok(v) => v.into(), Err(_) => return 0 };
    let a: String = match env.get_string(&accept) { Ok(v) => v.into(), Err(_) => return 0 };
    if check(&u, &s, &a, main != 0, subframe != 0) { 1 } else { 0 }
}
