use crate::error::{Result, SourceError};
use crate::model::{ImageData, Page};
use aes::cipher::{block_padding::Pkcs7, BlockDecryptMut, KeyIvInit};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Mutex, OnceLock, RwLock};
use std::time::{Duration, Instant};
use tokio::sync::Semaphore;
use url::Url;
use wreq::header::{HeaderMap, HeaderName, HeaderValue, ACCEPT, ACCEPT_LANGUAGE, COOKIE, REFERER, USER_AGENT};
use wreq::{Client, Response};
use wreq_util::Emulation;

const CFSOLVE_SAFARI_UA: &str = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.6.3 Mobile/15E148 Safari/604.1";

static CF_SOLVE_SEM: OnceLock<Semaphore> = OnceLock::new();
static CF_SOLVE_COUNTER: AtomicU64 = AtomicU64::new(1);

fn cfsolve_paths() -> Option<(PathBuf, PathBuf)> {
    if let (Ok(bin), Ok(prof)) = (
        std::env::var("KUROHA_CFSOLVE_BIN"),
        std::env::var("KUROHA_CFSOLVE_PROFILE"),
    ) {
        let b = PathBuf::from(bin);
        let p = PathBuf::from(prof);
        if b.is_file() && p.is_file() {
            return Some((b, p));
        }
    }
    let candidates = [
        PathBuf::from("_reference_repos/cfsolve"),
        // The build machine's checkout is never available on an Android device.
        #[cfg(not(target_os = "android"))]
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("../../_reference_repos/cfsolve"),
    ];
    for root in candidates {
        let bin = root.join("target/release/challenge");
        let prof = root.join("profiles/safari-26-ios.json");
        if bin.is_file() && prof.is_file() {
            return Some((bin, prof));
        }
    }
    None
}

/// Per-host concurrency gate. Source catalogs contain many language variants of
/// the same website; verifying them all at once makes those sites return 429.
/// Two in-flight requests per host keeps parity behavior realistic.
struct HostGate {
    sem: Arc<Semaphore>,
    cooldown: Mutex<Option<(Instant, u64)>>,
}

static HOST_GATES: OnceLock<Mutex<HashMap<String, Arc<HostGate>>>> = OnceLock::new();

fn host_gate(url: &str) -> Arc<HostGate> {
    let key = Url::parse(url)
        .ok()
        .and_then(|u| u.host_str().map(str::to_string))
        .unwrap_or_default();
    let gates = HOST_GATES.get_or_init(|| Mutex::new(HashMap::new()));
    let mut gates = gates.lock().unwrap();
    gates
        .entry(key)
        .or_insert_with(|| {
            Arc::new(HostGate {
                sem: Arc::new(Semaphore::new(2)),
                cooldown: Mutex::new(None),
            })
        })
        .clone()
}

// Convert the server's wall-clock deadline once, then use monotonic elapsed
// time. Returning whole seconds rounded up prevents an early Android retry.
fn retry_seconds(header: Option<&str>, now: i64) -> u64 {
    let Some(value) = header.map(str::trim).filter(|v| !v.is_empty()) else { return 60 };
    if value.bytes().all(|c| c.is_ascii_digit()) {
        return value.parse::<u64>().unwrap_or(u64::MAX).max(1);
    }
    time::OffsetDateTime::parse(value, &time::format_description::well_known::Rfc2822)
        .map(|date| date.unix_timestamp().saturating_sub(now).max(1) as u64)
        .unwrap_or(60)
}

impl HostGate {
    // Let the app queue handle waiting. A 429 on one connection must also stop
    // already queued native calls to the same host, even from other clients.
    fn check(&self, url: &str, new_wait: Option<u64>) -> Result<()> {
        let mut cooldown = self.cooldown.lock().unwrap();
        let remaining = cooldown.map_or(0, |(start, delay)| delay.saturating_sub(start.elapsed().as_secs()));
        let wait = new_wait.unwrap_or(0).max(remaining);
        if wait == 0 {
            *cooldown = None;
            return Ok(());
        }
        if new_wait.is_some_and(|secs| secs >= remaining) {
            *cooldown = Some((Instant::now(), wait));
        }
        Err(SourceError::HttpStatus {
            status: 429, url: url.to_owned(), cloudflare: false, retry_after: Some(wait),
        })
    }
}

#[derive(Clone)]
pub struct HttpClient {
    pub(crate) gallery: Arc<Mutex<Option<crate::tier1::galleryadults::GalleryPreview>>>,
    client: Client,
    fallback_client: Client,
    insecure_client: Client,
    image_recovery: Client,
    reader_retry: Arc<Semaphore>,
    slow_origins: Arc<Mutex<HashMap<String, std::time::Instant>>>,
    /// Per-host `(cookie_header, user_agent)` injected by cfsolve / external CF solver.
    clearance: Arc<RwLock<HashMap<String, (String, String)>>>,
    /// Hosts already attempted with cfsolve in this client instance.
    cf_attempted: Arc<RwLock<HashSet<String>>>,
    /// Per-host mutex to serialize concurrent cfsolve attempts for the same host.
    cf_locks: Arc<Mutex<HashMap<String, Arc<tokio::sync::Mutex<()>>>>>,
}

impl HttpClient {
    pub fn new(timeout_secs: u64) -> Result<Self> {
        let client = Client::builder()
            .emulation(Emulation::Chrome137)
            .cookie_store(true)
            .timeout(Duration::from_secs(timeout_secs))
            .connect_timeout(Duration::from_secs(10))
            .redirect(wreq::redirect::Policy::limited(8))
            .build()
            .map_err(|e| SourceError::Config(format!("failed to build wreq client: {e}")))?;

        let fallback_client = Client::builder()
            .emulation(Emulation::SafariIos26_2)
            .cookie_store(false)
            .timeout(Duration::from_secs(timeout_secs))
            .connect_timeout(Duration::from_secs(10))
            .redirect(wreq::redirect::Policy::limited(8))
            .build()
            .map_err(|e| SourceError::Config(format!("failed to build fallback wreq client: {e}")))?;

        let insecure_client = Client::builder()
            .emulation(Emulation::Chrome137)
            .cookie_store(true)
            .tls_cert_verification(false)
            .timeout(Duration::from_secs(timeout_secs))
            .connect_timeout(Duration::from_secs(10))
            .redirect(wreq::redirect::Policy::limited(8))
            .build()
            .map_err(|e| {
                SourceError::Config(format!("failed to build insecure wreq client: {e}"))
            })?;

        // Independent connections prevent a stalled multiplexed connection from
        // holding up every subsequent page.
        let image_recovery = Client::builder()
            .http1_only()
            .connect_timeout(Duration::from_secs(8))
            .pool_idle_timeout(Duration::from_secs(15))
            .redirect(wreq::redirect::Policy::limited(8))
            .build()
            .map_err(|e| SourceError::Config(format!("image recovery client: {e}")))?;

        Ok(Self {
            image_recovery,
            reader_retry: Arc::new(Semaphore::new(1)),
            slow_origins: Arc::default(),
            gallery: Arc::default(),
            client,
            fallback_client,
            insecure_client,
            clearance: Arc::new(RwLock::new(HashMap::new())),
            cf_attempted: Arc::new(RwLock::new(HashSet::new())),
            cf_locks: Arc::new(Mutex::new(HashMap::new())),
        })
    }

    /// Injects cookies and User-Agent obtained from an in-app WebView for a given host.
    pub fn inject_clearance(&self, host: &str, cookie: String, user_agent: String) {
        let normalized = host.trim().to_ascii_lowercase();
        if normalized.is_empty() || cookie.trim().is_empty() {
            return;
        }
        if let Ok(mut guard) = self.clearance.write() {
            guard.insert(normalized, (cookie, user_agent));
        }
    }

    fn has_clearance(&self, url: &str) -> bool {
        let Some(host) = Url::parse(url)
            .ok()
            .and_then(|u| u.host_str().map(|s| s.to_ascii_lowercase()))
        else {
            return false;
        };
        let Ok(guard) = self.clearance.read() else {
            return false;
        };
        if guard.contains_key(&host) {
            return true;
        }
        let mut candidate = host.as_str();
        while let Some((_, parent)) = candidate.split_once('.') {
            if parent.contains('.') && guard.contains_key(parent) {
                return true;
            }
            candidate = parent;
        }
        false
    }

    fn active_client(&self, url: &str) -> &Client {
        if self.has_clearance(url) {
            &self.fallback_client
        } else {
            &self.client
        }
    }

    async fn try_solve_cloudflare(&self, url: &str) -> bool {
        if std::env::var("KUROHA_DISABLE_CFSOLVE").is_ok() {
            return false;
        }
        let Some((bin, prof)) = cfsolve_paths() else {
            return false;
        };
        let Some(host) = Url::parse(url)
            .ok()
            .and_then(|u| u.host_str().map(|s| s.to_ascii_lowercase()))
        else {
            return false;
        };
        if self.has_clearance(url) {
            return true;
        }
        let lock = {
            let mut map = self.cf_locks.lock().unwrap();
            map.entry(host.clone())
                .or_insert_with(|| Arc::new(tokio::sync::Mutex::new(())))
                .clone()
        };
        let _guard = lock.lock().await;
        if self.has_clearance(url) {
            return true;
        }
        {
            let mut att = self.cf_attempted.write().unwrap();
            if !att.insert(host.clone()) {
                return false;
            }
        }
        let sem = CF_SOLVE_SEM.get_or_init(|| Semaphore::new(4));
        let Ok(_permit) = sem.acquire().await else {
            return false;
        };
        let id = CF_SOLVE_COUNTER.fetch_add(1, Ordering::Relaxed);
        let work_dir = std::env::temp_dir().join(format!("kuroha_cfsolve_{}_{}", std::process::id(), id));
        let _ = std::fs::remove_dir_all(&work_dir);
        let target_url = url.to_string();
        let output = tokio::time::timeout(
            Duration::from_secs(18),
            tokio::process::Command::new(&bin)
                .arg("--page")
                .arg(&target_url)
                .arg(&work_dir)
                .arg("--solve")
                .arg("--fingerprint")
                .arg(&prof)
                .output(),
        )
        .await;
        let _ = std::fs::remove_dir_all(&work_dir);
        let Ok(Ok(out)) = output else {
            return false;
        };
        if !out.status.success() {
            return false;
        }
        let stdout = String::from_utf8_lossy(&out.stdout);
        for line in stdout.lines() {
            let trimmed = line.trim();
            if trimmed.starts_with("cf_clearance=") {
                self.set_domain_clearance(&host, trimmed.to_string(), CFSOLVE_SAFARI_UA.to_string());
                return true;
            }
        }
        false
    }

    /// Inject external CF clearance cookies & User-Agent for a host (e.g. from WebView, kuroha-wry, or FlareSolverr).
    pub fn set_domain_clearance(&self, url_or_host: &str, cookie_header: String, user_agent: String) {
        let host = url::Url::parse(url_or_host)
            .ok()
            .and_then(|u| u.host_str().map(|s| s.to_ascii_lowercase()))
            .unwrap_or_else(|| url_or_host.to_ascii_lowercase());
        if let Ok(mut guard) = self.clearance.write() {
            guard.insert(host, (cookie_header, user_agent));
        }
    }

    fn build_headers(
        &self,
        url: &str,
        base_headers: &HashMap<String, String>,
        referer: Option<&str>,
    ) -> HeaderMap {
        let mut map = HeaderMap::new();
        map.insert(
            ACCEPT,
            HeaderValue::from_static(
                "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
            ),
        );
        map.insert(ACCEPT_LANGUAGE, HeaderValue::from_static("en-US,en;q=0.9"));
        if let Some(r) = referer
            && let Ok(hv) = HeaderValue::from_str(r)
        {
            map.insert(REFERER, hv);
        }
        if let Some(host) = url::Url::parse(url)
            .ok()
            .and_then(|u| u.host_str().map(|s| s.to_ascii_lowercase()))
        {
            if let Ok(guard) = self.clearance.read() {
                let mut lookup = guard.get(&host);
                if lookup.is_none() {
                    // Cloudflare clearance cookies are normally scoped to the
                    // registrable domain; reuse a parent-host clearance for CDNs.
                    let mut candidate = host.as_str();
                    while let Some((_, parent)) = candidate.split_once('.') {
                        if parent.contains('.') {
                            if let Some(found) = guard.get(parent) {
                                lookup = Some(found);
                                break;
                            }
                        }
                        candidate = parent;
                    }
                }
                if let Some((cookie, ua)) = lookup {
                    if let Ok(hv) = HeaderValue::from_str(cookie) {
                        map.insert(COOKIE, hv);
                    }
                    if !ua.is_empty()
                        && let Ok(hv) = HeaderValue::from_str(ua)
                    {
                        map.insert(USER_AGENT, hv);
                    }
                    // Match iOS Safari document Accept header when using cfsolve clearance
                    map.insert(
                        ACCEPT,
                        HeaderValue::from_static(
                            "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
                        ),
                    );
                }
            }
        }
        for (k, v) in base_headers {
            if let (Ok(hn), Ok(hv)) = (
                HeaderName::from_bytes(k.to_ascii_lowercase().as_bytes()),
                HeaderValue::from_str(v),
            ) {
                map.insert(hn, hv);
            }
        }
        map
    }

    pub async fn get_text(
        &self,
        url: &str,
        headers: &HashMap<String, String>,
        referer: Option<&str>,
    ) -> Result<String> {
        let resp = self.send_get(url, headers, referer).await?;
        resp.text().await.map_err(|e| SourceError::Network {
            url: url.to_string(),
            message: e.to_string(),
            is_dns: false,
        })
    }

    pub async fn get_bytes(
        &self,
        url: &str,
        headers: &HashMap<String, String>,
        referer: Option<&str>,
    ) -> Result<Vec<u8>> {
        let resp = self.send_get(url, headers, referer).await?;
        resp.bytes()
            .await
            .map(|b| b.to_vec())
            .map_err(|e| SourceError::Network {
                url: url.to_string(),
                message: e.to_string(),
                is_dns: false,
            })
    }

    pub async fn get_json<T: serde::de::DeserializeOwned>(
        &self,
        url: &str,
        headers: &HashMap<String, String>,
        referer: Option<&str>,
    ) -> Result<T> {
        let mut hdrs = headers.clone();
        hdrs.entry("Accept".to_string())
            .or_insert_with(|| "application/json, text/plain, */*".to_string());
        let text = self.get_text(url, &hdrs, referer).await?;
        serde_json::from_str(&text).map_err(|e| {
            let preview: String = text.chars().take(120).collect();
            SourceError::ParseMismatch(format!("JSON decode error for {url}: {e} (body: {preview})"))
        })
    }

    pub async fn post_form_bytes(
        &self,
        url: &str,
        form: &[(&str, &str)],
        headers: &HashMap<String, String>,
        referer: Option<&str>,
    ) -> Result<Vec<u8>> {
        let mut hdrs = self.build_headers(url, headers, referer);
        hdrs.insert(
            wreq::header::CONTENT_TYPE,
            HeaderValue::from_static("application/x-www-form-urlencoded"),
        );
        let body = {
            let mut ser = url::form_urlencoded::Serializer::new(String::new());
            for (k, v) in form {
                ser.append_pair(k, v);
            }
            ser.finish()
        };
        let resp = match self.active_client(url).post(url).headers(hdrs.clone()).body(body.clone()).send().await {
            Ok(r) => r,
            Err(e) => {
                let dbg = format!("{e:?}").to_ascii_lowercase();
                if dbg.contains("certificate") || dbg.contains("tls") || dbg.contains("verify") {
                    self.insecure_client
                        .post(url)
                        .headers(hdrs)
                        .body(body)
                        .send()
                        .await
                        .map_err(|e2| map_wreq_err(url, e2))?
                } else {
                    return Err(map_wreq_err(url, e));
                }
            }
        };
        let resp = check_response(url, resp).await?;
        resp.bytes()
            .await
            .map(|b| b.to_vec())
            .map_err(|e| SourceError::Network {
                url: url.to_string(),
                message: e.to_string(),
                is_dns: false,
            })
    }

    pub async fn post_form_text(
        &self,
        url: &str,
        form: &[(&str, &str)],
        headers: &HashMap<String, String>,
        referer: Option<&str>,
    ) -> Result<String> {
        let mut hdrs = self.build_headers(url, headers, referer);
        hdrs.insert(
            wreq::header::CONTENT_TYPE,
            HeaderValue::from_static("application/x-www-form-urlencoded"),
        );
        let body = {
            let mut ser = url::form_urlencoded::Serializer::new(String::new());
            for (k, v) in form {
                ser.append_pair(k, v);
            }
            ser.finish()
        };
        let resp = match self.active_client(url).post(url).headers(hdrs.clone()).body(body.clone()).send().await {
            Ok(r) => r,
            Err(e) => {
                let dbg = format!("{e:?}").to_ascii_lowercase();
                if dbg.contains("certificate") || dbg.contains("tls") || dbg.contains("verify") {
                    self.insecure_client
                        .post(url)
                        .headers(hdrs)
                        .body(body)
                        .send()
                        .await
                        .map_err(|e2| map_wreq_err(url, e2))?
                } else {
                    return Err(map_wreq_err(url, e));
                }
            }
        };
        let resp = check_response(url, resp).await?;
        resp.text().await.map_err(|e| SourceError::Network {
            url: url.to_string(),
            message: e.to_string(),
            is_dns: false,
        })
    }

    pub async fn post_json_text(
        &self,
        url: &str,
        body: &str,
        headers: &HashMap<String, String>,
        referer: Option<&str>,
    ) -> Result<String> {
        let mut hdrs = self.build_headers(url, headers, referer);
        hdrs.insert(
            wreq::header::CONTENT_TYPE,
            HeaderValue::from_static("application/json"),
        );
        if !hdrs.contains_key(wreq::header::ACCEPT) {
            hdrs.insert(
                wreq::header::ACCEPT,
                HeaderValue::from_static("application/json, text/plain, */*"),
            );
        }
        let resp = match self.active_client(url).post(url).headers(hdrs.clone()).body(body.to_string()).send().await {
            Ok(r) => r,
            Err(e) => {
                let dbg = format!("{e:?}").to_ascii_lowercase();
                if dbg.contains("certificate") || dbg.contains("tls") || dbg.contains("verify") {
                    self.insecure_client
                        .post(url)
                        .headers(hdrs)
                        .body(body.to_string())
                        .send()
                        .await
                        .map_err(|e2| map_wreq_err(url, e2))?
                } else {
                    return Err(map_wreq_err(url, e));
                }
            }
        };
        let resp = check_response(url, resp).await?;
        resp.text().await.map_err(|e| SourceError::Network {
            url: url.to_string(),
            message: e.to_string(),
            is_dns: false,
        })
    }

    pub async fn fetch_image(
        &self,
        page: &Page,
        source_headers: &HashMap<String, String>,
        base_url: &str,
    ) -> Result<ImageData> {
        self.fetch_image_inner(page, source_headers, base_url, None, false).await
    }

    pub(crate) async fn fetch_reader_image(
        &self,
        page: &Page,
        alternate: Option<String>,
        headers: &HashMap<String, String>,
        base_url: &str,
    ) -> Result<ImageData> {
        let responded = AtomicBool::new(false);
        let primary = self.fetch_image_inner(page, headers, base_url, Some(&responded), false);
        let retry = async {
            // A different host must be explicitly advertised for this exact page.
            // Never forward source-specific headers to the alternate host.
            if let Some(url) = alternate {
                let other = Page { image_url: url, headers: HashMap::new(), ..page.clone() };
                self.fetch_image_inner(&other, &HashMap::new(), base_url, None, true).await
            } else {
                self.fetch_image_inner(page, headers, base_url, None, true).await
            }
        };
        reader_request(primary, retry, &responded, &self.reader_retry, Duration::from_millis(2200)).await
    }

    async fn fetch_image_inner(
        &self,
        page: &Page,
        source_headers: &HashMap<String, String>,
        base_url: &str,
        responded: Option<&AtomicBool>,
        recovery: bool,
    ) -> Result<ImageData> {
        let mut merged = source_headers.clone();
        for (k, v) in &page.headers {
            merged.insert(k.clone(), v.clone());
        }
        let referer = page.referer.as_deref().or(Some(base_url));
        let req_url = page.image_url.split('#').next().unwrap_or(&page.image_url).to_string();
        host_gate(&req_url).check(&req_url, None)?;
        let mut hdrs = self.build_headers(&req_url, &merged, referer);
        hdrs.insert(
            ACCEPT,
            HeaderValue::from_static("image/avif,image/webp,image/png,image/jpeg,*/*;q=0.8"),
        );

        // Large images can make steady progress beyond the normal API deadline.
        // Bound stalled reads separately so the download queue can retry promptly.
        let image_timeout = Duration::from_secs(90);
        let idle_timeout = Duration::from_secs(15);
        let origin = Url::parse(&req_url).ok().filter(|u| {
            matches!(u.scheme(), "http" | "https") &&
                Url::parse(base_url).is_ok_and(|base| base.origin() != u.origin())
        }).map(|u| u.origin().ascii_serialization());
        let recovering = origin.as_ref().is_some_and(|key| {
            self.slow_origins.lock().is_ok_and(|m| m.get(key).is_some_and(|t| t.elapsed().as_secs() < 120))
        });
        let record_error = |e: wreq::Error| {
            if e.is_timeout() || e.to_string().contains("timed out") {
                if let (Some(key), Ok(mut m)) = (&origin, self.slow_origins.lock()) {
                    m.retain(|_, t| t.elapsed().as_secs() < 120);
                    m.insert(key.clone(), std::time::Instant::now());
                }
            }
            map_wreq_err(&req_url, e)
        };
        let request = |client: &Client| client.get(&req_url)
            .timeout(image_timeout).read_timeout(idle_timeout).headers(hdrs.clone());
        let normal = self.active_client(&req_url);
        let mut resp = if recovery {
            request(&self.image_recovery).send().await.map_err(&record_error)?
        } else if recovering && responded.is_none() {
            match request(&self.image_recovery).send().await {
                Ok(r) if r.status().is_success() || r.status().as_u16() == 429 => r,
                Err(e) if e.is_timeout() => return Err(record_error(e)),
                _ => {
                    if let (Some(key), Ok(mut m)) = (&origin, self.slow_origins.lock()) {
                        m.remove(key);
                    }
                    request(normal).send().await.map_err(&record_error)?
                }
            }
        } else {
            request(normal).send().await.map_err(&record_error)?
        };
        if let Some(flag) = responded {
            flag.store(true, Ordering::Release);
        }
        if (responded.is_some() || recovery) && !resp.status().is_success() {
            resp = check_response(&req_url, resp).await?;
        }
        if matches!(resp.status().as_u16(), 401 | 403) && req_url.starts_with("http://") {
            let https_url = req_url.replacen("http://", "https://", 1);
            if let Ok(r_https) = self.active_client(&https_url).get(&https_url).timeout(image_timeout).read_timeout(idle_timeout).headers(hdrs.clone()).send().await {
                if r_https.status().is_success() || r_https.status().as_u16() == 429 {
                    resp = r_https;
                }
            }
        }
        if matches!(resp.status().as_u16(), 401 | 403) {
            // Retry 1: exact base_url origin with trailing slash (e.g. 2xstorage / Cloudflare hotlink rules)
            let base_slash = format!("{}/", base_url.trim_end_matches('/'));
            let mut base_hdrs = hdrs.clone();
            if let Ok(hv) = HeaderValue::from_str(&base_slash) {
                base_hdrs.insert(REFERER, hv);
            }
            if let Ok(r_base) = self.active_client(&req_url).get(&req_url).timeout(image_timeout).read_timeout(idle_timeout).headers(base_hdrs).send().await {
                if r_base.status().is_success() || r_base.status().as_u16() == 429 {
                    resp = r_base;
                }
            }
        }
        if matches!(resp.status().as_u16(), 401 | 403) {
            // Retry 2: without Referer (many CDNs reject cross-origin referers)
            let mut no_ref = hdrs.clone();
            no_ref.remove(REFERER);
            if let Ok(r2) = self.client.get(&req_url).timeout(image_timeout).read_timeout(idle_timeout).headers(no_ref).send().await {
                if r2.status().is_success() || r2.status().as_u16() == 429 {
                    resp = r2;
                } else if matches!(r2.status().as_u16(), 401 | 403) {
                    // Retry 3: same-origin Referer + fallback browser emulation
                    if let Ok(parsed) = Url::parse(&req_url) {
                        let origin_ref = format!(
                            "{}://{}/",
                            parsed.scheme(),
                            parsed.host_str().unwrap_or_default()
                        );
                        let mut orig_hdrs = hdrs.clone();
                        if let Ok(hv) = HeaderValue::from_str(&origin_ref) {
                            orig_hdrs.insert(REFERER, hv);
                        }
                        if let Ok(r3) = self.fallback_client.get(&req_url).timeout(image_timeout).read_timeout(idle_timeout).headers(orig_hdrs).send().await {
                            if r3.status().is_success() || r3.status().as_u16() == 429 {
                                resp = r3;
                            }
                        }
                    }
                }
            }
        }
        let resp = check_response(&req_url, resp).await?;
        let content_type = resp
            .headers()
            .get(wreq::header::CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .map(|s| s.to_string());
        let mut bytes = resp
            .bytes()
            .await
            .map_err(record_error)?
            .to_vec();

        if let Some(plain) = decrypt_fragment_payload(&page.image_url, &bytes) {
            bytes = plain;
        }

        if bytes.is_empty() {
            return Err(SourceError::InvalidImage {
                url: page.image_url.clone(),
                reason: "empty body".into(),
            });
        }
        let format = ImageData::detect_format(&bytes).ok_or_else(|| SourceError::InvalidImage {
            url: page.image_url.clone(),
            reason: format!(
                "unrecognized magic bytes (content-type={:?}, len={})",
                content_type,
                bytes.len()
            ),
        })?;

        Ok(ImageData {
            bytes,
            format,
            content_type,
        })
    }

    /// Probe a URL and return `(final_url, status_code, is_cloudflare)`.
    pub async fn probe_url(
        &self,
        url: &str,
        headers: &HashMap<String, String>,
    ) -> Result<(String, u16, bool)> {
        let hdrs = self.build_headers(url, headers, Some(url));
        let resp = match self.client.get(url).headers(hdrs.clone()).send().await {
            Ok(r) => r,
            Err(e) => {
                let dbg = format!("{e:?}").to_ascii_lowercase();
                if dbg.contains("certificate") || dbg.contains("tls") || dbg.contains("verify") {
                    self.insecure_client
                        .get(url)
                        .headers(hdrs)
                        .send()
                        .await
                        .map_err(|e2| map_wreq_err(url, e2))?
                } else {
                    return Err(map_wreq_err(url, e));
                }
            }
        };
        let final_url = resp.uri().to_string();
        let status = resp.status().as_u16();
        let cf_hdr = resp.headers().contains_key("cf-mitigated");
        let body = resp.text().await.unwrap_or_default();
        let cf_body = is_cloudflare_body(&body);
        Ok((final_url, status, cf_hdr || cf_body))
    }

    async fn send_get(
        &self,
        url: &str,
        headers: &HashMap<String, String>,
        referer: Option<&str>,
    ) -> Result<Response> {
        let gate = host_gate(url);
        let _permit = gate.sem.acquire().await.unwrap();
        gate.check(url, None)?;
        let hdrs = self.build_headers(url, headers, referer);
        let sent = self.active_client(url).get(url).headers(hdrs.clone()).send().await;
        let resp = match sent {
            Ok(resp) if matches!(resp.status().as_u16(), 403 | 503) => {
                let is_cf_hdr = resp.headers().contains_key("cf-mitigated")
                    || resp
                        .headers()
                        .get("server")
                        .and_then(|v| v.to_str().ok())
                        .is_some_and(|s| s.to_ascii_lowercase().contains("cloudflare"));
                if !self.has_clearance(url) {
                    // First try Safari26_2 fallback client (fast, often passes soft CF rules)
                    let mut fb_hdrs = hdrs.clone();
                    fb_hdrs.remove(REFERER);
                    if let Ok(r2) = self.fallback_client.get(url).headers(fb_hdrs).send().await {
                        if r2.status().is_success() || r2.status().as_u16() == 429 {
                            return check_response(url, r2).await;
                        }
                    }
                    // If Cloudflare challenge, invoke native pure-Rust cfsolve solver
                    if is_cf_hdr && self.try_solve_cloudflare(url).await {
                        let solved_hdrs = self.build_headers(url, headers, referer);
                        if let Ok(r3) = self.fallback_client.get(url).headers(solved_hdrs).send().await {
                            return check_response(url, r3).await;
                        }
                    }
                }
                resp
            }
            Ok(resp) => resp,
            Err(e) => {
                let dbg = format!("{e:?}").to_ascii_lowercase();
                if dbg.contains("certificate") || dbg.contains("tls") || dbg.contains("verify") {
                    self.insecure_client
                        .get(url)
                        .headers(hdrs)
                        .send()
                        .await
                        .map_err(|e2| map_wreq_err(url, e2))?
                } else {
                    return Err(map_wreq_err(url, e));
                }
            }
        };
        check_response(url, resp).await
    }
}

// Keep the primary transfer alive while trying one independent connection.
// Only one page per client may do this at a time. Dropping the losing future
// cancels it without spawning a detached download.
async fn reader_request<T>(
    primary: impl std::future::Future<Output = Result<T>>,
    retry: impl std::future::Future<Output = Result<T>>,
    responded: &AtomicBool,
    limit: &Semaphore,
    delay: Duration,
) -> Result<T> {
    tokio::pin!(primary);
    let spare = async {
        tokio::time::sleep(delay).await;
        // Give a transfer that already has headers another window for its body.
        // The original keeps running even while another page uses the spare.
        if responded.load(Ordering::Acquire) {
            tokio::time::sleep(delay).await;
        }
        limit.acquire().await
    };
    let Ok(_permit) = (tokio::select! {
        biased;
        result = &mut primary => {
            if !matches!(result, Err(SourceError::Network { .. })) {
                return result;
            }
            let Ok(_permit) = limit.try_acquire() else { return result };
            return retry.await;
        }
        permit = spare => permit,
    }) else { return primary.await };
    tokio::pin!(retry);
    tokio::select! {
        biased;
        result = &mut primary => match result {
            Err(SourceError::Network { .. }) => retry.await,
            other => other,
        },
        result = &mut retry => match result {
            Err(SourceError::Network { .. } | SourceError::InvalidImage { .. }) => primary.await,
            other => other,
        }
    }
}

#[cfg(test)]
mod reader_tests {
    use super::*;
    use std::future::pending;

    fn network_error() -> SourceError {
        SourceError::Network { url: String::new(), message: "timeout".into(), is_dns: false }
    }

    #[tokio::test]
    async fn stalled_request_uses_one_spare_connection() {
        let slots = Semaphore::new(1);
        let result = tokio::time::timeout(Duration::from_secs(1), reader_request(
            pending(), async { Ok(42) }, &AtomicBool::new(false), &slots, Duration::ZERO,
        )).await.unwrap().unwrap();
        assert_eq!(result, 42);
        assert_eq!(slots.available_permits(), 1);
    }

    #[tokio::test]
    async fn no_duplicate_for_normal_body_or_when_spare_is_busy() {
        for (responded, permits) in [(true, 1), (false, 0)] {
            let result = reader_request(
                async { tokio::time::sleep(Duration::from_millis(12)).await; Ok(9) },
                async { panic!("unnecessary request") },
                &AtomicBool::new(responded), &Semaphore::new(permits),
                if responded { Duration::from_millis(100) } else { Duration::ZERO },
            ).await.unwrap();
            assert_eq!(result, 9);
        }
    }

    #[tokio::test]
    async fn stalled_body_can_recover_after_receiving_headers() {
        let result = tokio::time::timeout(Duration::from_secs(1), reader_request(
            pending(), async { Ok(17) }, &AtomicBool::new(true), &Semaphore::new(1), Duration::ZERO,
        )).await.unwrap().unwrap();
        assert_eq!(result, 17);
    }

    #[tokio::test]
    async fn busy_spare_becomes_available_during_a_stall() {
        let slots = Semaphore::new(0);
        let release = async {
            tokio::time::sleep(Duration::from_millis(12)).await;
            slots.add_permits(1);
        };
        let responded = AtomicBool::new(false);
        let request = reader_request(pending(), async { Ok(5) }, &responded, &slots, Duration::ZERO);
        let (result, ()) = tokio::join!(tokio::time::timeout(Duration::from_secs(1), request), release);
        assert_eq!(result.unwrap().unwrap(), 5);
    }

    #[tokio::test]
    async fn rate_limits_and_denials_do_not_retry() {
        for status in [401, 403, 429] {
            let result: Result<()> = reader_request(
                async { Err(SourceError::HttpStatus { status, url: String::new(), cloudflare: false, retry_after: None }) },
                async { panic!("HTTP status must be respected") },
                &AtomicBool::new(false), &Semaphore::new(1), Duration::ZERO,
            ).await;
            assert!(matches!(result, Err(SourceError::HttpStatus { status: s, .. }) if s == status));
        }
    }

    #[tokio::test]
    async fn failed_recovery_preserves_original_transfer() {
        let result = reader_request(
            async { tokio::time::sleep(Duration::from_millis(12)).await; Ok(11) },
            async { Err(network_error()) },
            &AtomicBool::new(false), &Semaphore::new(1), Duration::ZERO,
        ).await.unwrap();
        assert_eq!(result, 11);
    }

    #[tokio::test]
    async fn transient_failure_recovers_without_waiting_for_deadline() {
        let result = reader_request(
            async { Err(network_error()) }, async { Ok(7) },
            &AtomicBool::new(false), &Semaphore::new(1), Duration::from_secs(60),
        ).await.unwrap();
        assert_eq!(result, 7);
    }
}

async fn check_response(url: &str, resp: Response) -> Result<Response> {
    let status = resp.status().as_u16();
    if resp.status().is_success() {
        return Ok(resp);
    }
    if status == 429 {
        let header = resp.headers().get("retry-after").and_then(|value| value.to_str().ok());
        let wait = retry_seconds(header, time::OffsetDateTime::now_utc().unix_timestamp());
        host_gate(url).check(url, Some(wait))?;
    }
    let cf_hdr = resp.headers().contains_key("cf-mitigated")
        || resp
            .headers()
            .get("server")
            .and_then(|v| v.to_str().ok())
            .is_some_and(|s| s.to_ascii_lowercase().contains("cloudflare"));
    let body = resp.text().await.unwrap_or_default();
    let cf = cf_hdr && (status == 403 || status == 503 || status == 429) || is_cloudflare_body(&body);
    Err(SourceError::HttpStatus {
        status,
        url: url.to_string(),
        cloudflare: cf,
        retry_after: None,
    })
}

fn is_cloudflare_body(body: &str) -> bool {
    body.contains("cf-browser-verification")
        || body.contains("challenges.cloudflare.com")
        || body.contains("Just a moment...")
        || body.contains("Attention Required! | Cloudflare")
        || body.contains("_cf_chl_opt")
}

/// Decrypt an AES-CBC image payload when the URL carries a `#<hex-key>:<hex-iv>` fragment.
fn decrypt_fragment_payload(url: &str, data: &[u8]) -> Option<Vec<u8>> {
    let fragment = url.split_once('#')?.1;
    if !fragment.contains(':') {
        // MangaPlus-style repeating XOR key, hex encoded.
        let key = hex::decode(fragment.trim()).ok()?;
        if key.is_empty() {
            return None;
        }
        return Some(
            data.iter()
                .enumerate()
                .map(|(i, b)| b ^ key[i % key.len()])
                .collect(),
        );
    }
    let (key_hex, iv_hex) = fragment.split_once(':')?;
    let key = hex::decode(key_hex.trim()).ok()?;
    let iv = hex::decode(iv_hex.trim()).ok()?;
    if iv.len() != 16 {
        return None;
    }
    let mut buf = data.to_vec();
    let plain = match key.len() {
        16 => cbc::Decryptor::<aes::Aes128>::new_from_slices(&key, &iv)
            .ok()?
            .decrypt_padded_mut::<Pkcs7>(&mut buf)
            .ok()?
            .to_vec(),
        24 => cbc::Decryptor::<aes::Aes192>::new_from_slices(&key, &iv)
            .ok()?
            .decrypt_padded_mut::<Pkcs7>(&mut buf)
            .ok()?
            .to_vec(),
        32 => cbc::Decryptor::<aes::Aes256>::new_from_slices(&key, &iv)
            .ok()?
            .decrypt_padded_mut::<Pkcs7>(&mut buf)
            .ok()?
            .to_vec(),
        _ => return None,
    };
    if plain.is_empty() {
        None
    } else {
        Some(plain)
    }
}

fn map_wreq_err(url: &str, e: wreq::Error) -> SourceError {
    let msg = e.to_string();
    let dbg = format!("{e:?}").to_ascii_lowercase();
    let is_dns = dbg.contains("dns error")
        || dbg.contains("failed to lookup address")
        || dbg.contains("name or service not known")
        || dbg.contains("nodename nor servname")
        || dbg.contains("connection refused");
    SourceError::Network {
        url: url.to_string(),
        message: msg,
        is_dns,
    }
}

#[cfg(test)]
mod cooldown_tests {
    use super::*;

    #[test]
    fn understands_retry_after_in_both_http_forms() {
        assert_eq!(retry_seconds(Some(" 47 "), 0), 47);
        assert_eq!(retry_seconds(Some("Thu, 01 Jan 1970 00:00:23 GMT"), 0), 23);
        assert_eq!(retry_seconds(Some("0"), 0), 1);
        assert_eq!(retry_seconds(Some("later"), 0), 60);
        assert_eq!(retry_seconds(None, 0), 60);
    }

    #[tokio::test]
    async fn real_429_blocks_the_next_request_before_connecting() {
        use std::io::{Read, Write};
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}/gallery", listener.local_addr().unwrap());
        let client = HttpClient::new(5).unwrap();
        let server = std::thread::spawn(move || {
            let (mut socket, _) = listener.accept().unwrap();
            let mut buf = [0u8; 4096];
            socket.read(&mut buf).unwrap();
            socket.write_all(b"HTTP/1.1 429 Too Many Requests\r\nRetry-After: 47\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").unwrap();
        });
        let result = client.get_text(&url, &HashMap::new(), None).await;
        server.join().unwrap();
        assert!(matches!(result, Err(SourceError::HttpStatus { status: 429, retry_after: Some(47), .. })));
        // The listener is gone. A second connection would fail with a transport error.
        let second = client.get_text(&url, &HashMap::new(), None).await;
        *host_gate(&url).cooldown.lock().unwrap() = None;
        assert!(matches!(second, Err(SourceError::HttpStatus { status: 429, retry_after: Some(46..=47), .. })));
    }

    #[test]
    fn wait_is_shared_by_host_and_does_not_shorten() {
        let url = "https://cooldown.invalid/first";
        let gate = host_gate(url);
        assert!(gate.check(url, Some(47)).is_err());
        let next = "https://cooldown.invalid/second";
        assert!(matches!(host_gate(next).check(next, Some(1)),
            Err(SourceError::HttpStatus { status: 429, retry_after: Some(46..=47), .. })));
        assert!(host_gate(next).check(next, None).is_err());
        let other = "https://available.invalid/next";
        assert!(host_gate(other).check(other, None).is_ok());
        *gate.cooldown.lock().unwrap() = Some((Instant::now() - Duration::from_secs(3), 2));
        assert!(gate.check(url, None).is_ok());
    }
}
