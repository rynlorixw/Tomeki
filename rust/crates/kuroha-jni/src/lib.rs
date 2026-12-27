use jni::objects::{JClass, JString};
use jni::sys::{jbyteArray, jint, jlong, jstring};
use jni::JNIEnv;
use kuroha_sources::error::SourceError;
use kuroha_sources::model::{CmsEngine, Page, SearchFilters, SignedIndex};
use kuroha_sources::{ConfiguredSource, MangaSource, SourceRegistry};
use serde::Serialize;
use std::collections::HashMap;
use std::sync::{Arc, OnceLock, RwLock};
use tokio::runtime::Runtime;

static RUNTIME: OnceLock<Runtime> = OnceLock::new();
static REGISTRY: OnceLock<RwLock<Option<Arc<SourceRegistry>>>> = OnceLock::new();

fn runtime() -> &'static Runtime {
    RUNTIME.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(4)
            .enable_all()
            .build()
            .expect("failed to create tokio runtime")
    })
}

fn registry_lock() -> &'static RwLock<Option<Arc<SourceRegistry>>> {
    REGISTRY.get_or_init(|| RwLock::new(None))
}

fn current_registry() -> Result<Arc<SourceRegistry>, String> {
    let guard = registry_lock()
        .read()
        .map_err(|_| "registry lock poisoned".to_string())?;
    guard
        .as_ref()
        .cloned()
        .ok_or_else(|| "no verified source repository loaded".to_string())
}

fn instantiate_source(source_id: &str) -> Result<ConfiguredSource, String> {
    let reg = current_registry()?;
    reg.instantiate(source_id)
        .ok_or_else(|| format!("source not found: {source_id}"))
}

#[derive(Serialize)]
struct SourceSummary {
    id: String,
    name: String,
    lang: String,
    base_url: String,
    nsfw: bool,
    requires_webview: bool,
    engine: Option<CmsEngine>,
    headers: HashMap<String, String>,
}

#[derive(Serialize)]
struct OkEnvelope<T: Serialize> {
    ok: bool,
    data: T,
}

#[derive(Serialize)]
struct ErrEnvelope {
    ok: bool,
    error: String,
    category: String,
    status: Option<u16>,
    retry_after: Option<String>,
    url: Option<String>,
    cloudflare: bool,
}

fn ok_json<T: Serialize>(data: T) -> String {
    serde_json::to_string(&OkEnvelope { ok: true, data })
        .unwrap_or_else(|e| err_plain(&format!("serialization failed: {e}")))
}

fn err_source(e: &SourceError) -> String {
    let (status, url, cloudflare, retry_after) = match e {
        SourceError::HttpStatus {
            status,
            url,
            cloudflare,
            retry_after,
        } => (Some(*status), Some(url.clone()), *cloudflare, retry_after.map(|s| s.to_string())),
        SourceError::Network { url, .. } | SourceError::InvalidImage { url, .. } =>
            (None, Some(url.clone()), false, None),
        _ => (None, None, false, None),
    };
    serde_json::to_string(&ErrEnvelope {
        ok: false,
        error: e.to_string(),
        category: e.category().to_string(),
        status,
        retry_after,
        url,
        cloudflare,
    })
    .unwrap_or_else(|_| r#"{"ok":false,"error":"internal error","category":"config_error","cloudflare":false}"#.to_string())
}

fn err_plain(msg: &str) -> String {
    serde_json::to_string(&ErrEnvelope {
        ok: false,
        error: msg.to_string(),
        category: "config_error".to_string(),
        status: None,
        retry_after: None,
        url: None,
        cloudflare: false,
    })
    .unwrap_or_else(|_| r#"{"ok":false,"error":"internal error","category":"config_error","cloudflare":false}"#.to_string())
}

fn get_string(env: &mut JNIEnv, s: &JString) -> Result<String, String> {
    env.get_string(s)
        .map(|js| js.into())
        .map_err(|e| format!("failed to read JNI string: {e}"))
}

fn to_jstring(env: &mut JNIEnv, s: String) -> jstring {
    match env.new_string(s) {
        Ok(js) => js.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_koitharu_kotatsu_core_parser_rust_KurohaRustBridge_nativeLoadSignedIndex(
    mut env: JNIEnv,
    _class: JClass,
    signed_json: JString,
    public_key_b64: JString,
    timeout_secs: jlong,
) -> jstring {
    let result = (|| -> Result<String, String> {
        let signed_str = get_string(&mut env, &signed_json)?;
        let pk_str = get_string(&mut env, &public_key_b64)?;
        let signed: SignedIndex = serde_json::from_str(&signed_str)
            .map_err(|e| format!("invalid signed index JSON: {e}"))?;
        let timeout = if timeout_secs > 0 {
            timeout_secs as u64
        } else {
            30
        };
        let reg = SourceRegistry::from_signed_index(&signed, &pk_str, timeout)
            .map_err(|e| err_source(&e))?;
        let summaries: Vec<SourceSummary> = reg
            .configs()
            .iter()
            .map(|c| SourceSummary {
                id: c.id.clone(),
                name: c.name.clone(),
                lang: c.lang.clone(),
                base_url: c.base_url.clone(),
                nsfw: c.nsfw,
                requires_webview: c.requires_webview,
                engine: c.engine,
                headers: c.headers.clone(),
            })
            .collect();
        let mut guard = registry_lock()
            .write()
            .map_err(|_| err_plain("registry lock poisoned"))?;
        *guard = Some(Arc::new(reg));
        Ok(ok_json(summaries))
    })();

    let out = match result {
        Ok(s) => s,
        Err(e) if e.starts_with('{') => e,
        Err(e) => err_plain(&e),
    };
    to_jstring(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_koitharu_kotatsu_core_parser_rust_KurohaRustBridge_nativeClearIndex(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Ok(mut guard) = registry_lock().write() {
        *guard = None;
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_koitharu_kotatsu_core_parser_rust_KurohaRustBridge_nativeInjectCookies(
    mut env: JNIEnv,
    _class: JClass,
    host: JString,
    cookie_header: JString,
    user_agent: JString,
) {
    let Ok(host_str) = get_string(&mut env, &host) else {
        return;
    };
    let Ok(cookie_str) = get_string(&mut env, &cookie_header) else {
        return;
    };
    let Ok(ua_str) = get_string(&mut env, &user_agent) else {
        return;
    };
    if let Ok(reg) = current_registry() {
        reg.http_client().inject_clearance(&host_str, cookie_str, ua_str);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_koitharu_kotatsu_core_parser_rust_KurohaRustBridge_nativePopular(
    mut env: JNIEnv,
    _class: JClass,
    source_id: JString,
    page: jint,
) -> jstring {
    let out = match get_string(&mut env, &source_id).and_then(|id| instantiate_source(&id)) {
        Ok(src) => {
            let p = if page < 1 { 1 } else { page as u32 };
            match runtime().block_on(src.popular(p)) {
                Ok(list) => ok_json(list),
                Err(e) => err_source(&e),
            }
        }
        Err(e) => err_plain(&e),
    };
    to_jstring(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_koitharu_kotatsu_core_parser_rust_KurohaRustBridge_nativeSearch(
    mut env: JNIEnv,
    _class: JClass,
    source_id: JString,
    query: JString,
    page: jint,
    filters_json: JString,
) -> jstring {
    let out = (|| -> Result<String, String> {
        let id = get_string(&mut env, &source_id)?;
        let q = get_string(&mut env, &query)?;
        let f_str = get_string(&mut env, &filters_json)?;
        let filters: SearchFilters = if f_str.trim().is_empty() {
            SearchFilters::default()
        } else {
            serde_json::from_str(&f_str).unwrap_or_default()
        };
        let src = instantiate_source(&id)?;
        let p = if page < 1 { 1 } else { page as u32 };
        match runtime().block_on(src.search(&q, p, &filters)) {
            Ok(list) => Ok(ok_json(list)),
            Err(e) => Ok(err_source(&e)),
        }
    })();
    let out = out.unwrap_or_else(|e| err_plain(&e));
    to_jstring(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_koitharu_kotatsu_core_parser_rust_KurohaRustBridge_nativeDetails(
    mut env: JNIEnv,
    _class: JClass,
    source_id: JString,
    url: JString,
) -> jstring {
    let out = (|| -> Result<String, String> {
        let id = get_string(&mut env, &source_id)?;
        let u = get_string(&mut env, &url)?;
        let src = instantiate_source(&id)?;
        match runtime().block_on(src.details(&u)) {
            Ok(manga) => Ok(ok_json(manga)),
            Err(e) => Ok(err_source(&e)),
        }
    })();
    let out = out.unwrap_or_else(|e| err_plain(&e));
    to_jstring(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_koitharu_kotatsu_core_parser_rust_KurohaRustBridge_nativeChapters(
    mut env: JNIEnv,
    _class: JClass,
    source_id: JString,
    url: JString,
) -> jstring {
    let out = (|| -> Result<String, String> {
        let id = get_string(&mut env, &source_id)?;
        let u = get_string(&mut env, &url)?;
        let src = instantiate_source(&id)?;
        match runtime().block_on(src.chapters(&u)) {
            Ok(list) => Ok(ok_json(list)),
            Err(e) => Ok(err_source(&e)),
        }
    })();
    let out = out.unwrap_or_else(|e| err_plain(&e));
    to_jstring(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_koitharu_kotatsu_core_parser_rust_KurohaRustBridge_nativePages(
    mut env: JNIEnv,
    _class: JClass,
    source_id: JString,
    url: JString,
) -> jstring {
    let out = (|| -> Result<String, String> {
        let id = get_string(&mut env, &source_id)?;
        let u = get_string(&mut env, &url)?;
        let src = instantiate_source(&id)?;
        match runtime().block_on(src.pages(&u)) {
            Ok(list) => Ok(ok_json(list)),
            Err(e) => Ok(err_source(&e)),
        }
    })();
    let out = out.unwrap_or_else(|e| err_plain(&e));
    to_jstring(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_org_koitharu_kotatsu_core_parser_rust_KurohaRustBridge_nativeFetchImage(
    mut env: JNIEnv,
    _class: JClass,
    source_id: JString,
    page_json: JString,
) -> jbyteArray {
    let res = (|| -> Result<Vec<u8>, String> {
        let id = get_string(&mut env, &source_id)?;
        let p_str = get_string(&mut env, &page_json)?;
        let page: Page =
            serde_json::from_str(&p_str).map_err(|e| format!("ERR|invalid page JSON: {e}"))?;
        let src = instantiate_source(&id).map_err(|e| format!("ERR|{e}"))?;
        match runtime().block_on(src.fetch_image(&page)) {
            Ok(img) => Ok(img.bytes),
            Err(SourceError::HttpStatus { status: 429, url, retry_after, .. }) => {
                Err(format!("HTTP|429|{url}|{}", retry_after.unwrap_or(60)))
            }
            Err(SourceError::HttpStatus {
                status,
                url,
                cloudflare: true,
                ..
            }) => Err(format!("CLOUDFLARE|{url}|HTTP {status} Cloudflare challenge")),
            Err(SourceError::HttpStatus {
                status: 403,
                url,
                cloudflare: false,
                ..
            }) => Err(format!("CLOUDFLARE|{url}|HTTP 403 Forbidden")),
            Err(SourceError::HttpStatus { status, url, .. }) => {
                Err(format!("HTTP|{status}|{url}|HTTP {status}"))
            }
            Err(e) => Err(format!("ERR|{e}")),
        }
    })();

    match res {
        Ok(bytes) => match env.byte_array_from_slice(&bytes) {
            Ok(arr) => arr.into_raw(),
            Err(e) => {
                let _ = env.throw_new("java/io/IOException", format!("ERR|JNI byte array failed: {e}"));
                std::ptr::null_mut()
            }
        },
        Err(msg) => {
            let _ = env.throw_new("java/io/IOException", msg);
            std::ptr::null_mut()
        }
    }
}
