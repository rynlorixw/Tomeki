use kuroha_sources::http::HttpClient;
use kuroha_sources::model::{ParserTier, SourceConfig};
use kuroha_sources::{ConfiguredSource, MangaSource};
use serde::Serialize;
use std::collections::HashSet;
use std::sync::Arc;
use tokio::io::AsyncWriteExt;
use tokio::sync::{Mutex, Semaphore};
use tokio::time::{timeout, Duration};

#[derive(Serialize)]
struct AuditRow {
    id: String,
    name: String,
    lang: String,
    tier: String,
    base_url: String,
    pop_count: usize,
    dup_urls: usize,
    dup_titles: usize,
    dup_covers: usize,
    empty_titles: usize,
    empty_covers: usize,
    pop0_title: Option<String>,
    pop1_title: Option<String>,
    det1_title: Option<String>,
    title_mismatch: bool,
    ch_count: usize,
    dup_ch_urls: usize,
    page_count: usize,
    img_bytes: usize,
    img_format: Option<String>,
    error: Option<String>,
}

fn norm(s: &str) -> String {
    s.chars()
        .filter(|c| c.is_alphanumeric())
        .flat_map(|c| c.to_lowercase())
        .collect()
}

fn titles_compatible(a: &str, b: &str) -> bool {
    let na = norm(a);
    let nb = norm(b);
    if na.is_empty() || nb.is_empty() {
        return false;
    }
    if na == nb || na.contains(&nb) || nb.contains(&na) {
        return true;
    }
    // Check token overlap (>= 50% of shorter's chars or 2+ common words)
    let wa: HashSet<&str> = a
        .split(|c: char| !c.is_alphanumeric())
        .filter(|w| w.len() >= 2)
        .collect();
    let wb: HashSet<&str> = b
        .split(|c: char| !c.is_alphanumeric())
        .filter(|w| w.len() >= 2)
        .collect();
    if wa.is_empty() || wb.is_empty() {
        return false;
    }
    let common = wa
        .iter()
        .filter(|w| wb.iter().any(|x| x.eq_ignore_ascii_case(w)))
        .count();
    let min_len = wa.len().min(wb.len());
    common * 2 >= min_len
}

async fn audit_one(src: ConfiguredSource) -> AuditRow {
    let cfg = src.config().clone();
    let tier_str = match cfg.tier() {
        ParserTier::Tier1Cms => "cms",
        ParserTier::Tier2Declarative => "decl",
        ParserTier::Tier3QuickJs => "qjs",
    }
    .to_string();

    let mut row = AuditRow {
        id: cfg.id.clone(),
        name: cfg.name.clone(),
        lang: cfg.lang.clone(),
        tier: tier_str,
        base_url: cfg.base_url.clone(),
        pop_count: 0,
        dup_urls: 0,
        dup_titles: 0,
        dup_covers: 0,
        empty_titles: 0,
        empty_covers: 0,
        pop0_title: None,
        pop1_title: None,
        det1_title: None,
        title_mismatch: false,
        ch_count: 0,
        dup_ch_urls: 0,
        page_count: 0,
        img_bytes: 0,
        img_format: None,
        error: None,
    };

    let pop = match timeout(Duration::from_secs(20), src.popular(1)).await {
        Ok(Ok(v)) => v,
        Ok(Err(e)) => {
            row.error = Some(format!("popular: {e}"));
            return row;
        }
        Err(_) => {
            row.error = Some("popular: timeout".into());
            return row;
        }
    };

    row.pop_count = pop.len();
    if pop.is_empty() {
        row.error = Some("popular: 0 items".into());
        return row;
    }

    let mut seen_urls = HashSet::new();
    let mut seen_titles = HashSet::new();
    let mut seen_covers = HashSet::new();
    for m in &pop {
        if !seen_urls.insert(m.url.clone()) {
            row.dup_urls += 1;
        }
        let nt = norm(&m.title);
        if nt.is_empty() {
            row.empty_titles += 1;
        } else if !seen_titles.insert(nt) {
            row.dup_titles += 1;
        }
        match m.cover_url.as_deref().map(str::trim) {
            Some(c) if !c.is_empty() => {
                if !seen_covers.insert(c.to_string()) {
                    row.dup_covers += 1;
                }
            }
            _ => row.empty_covers += 1,
        }
    }

    row.pop0_title = Some(pop[0].title.clone());
    let check_idx = if pop.len() >= 2 { 1 } else { 0 };
    row.pop1_title = Some(pop[check_idx].title.clone());

    if let Ok(Ok(det)) = timeout(Duration::from_secs(15), src.details(&pop[check_idx].url)).await {
        row.det1_title = Some(det.title.clone());
        if !titles_compatible(&pop[check_idx].title, &det.title) {
            row.title_mismatch = true;
        }
    }

    let chs = match timeout(Duration::from_secs(20), src.chapters(&pop[0].url)).await {
        Ok(Ok(v)) => v,
        Ok(Err(e)) => {
            row.error = Some(format!("chapters: {e}"));
            return row;
        }
        Err(_) => {
            row.error = Some("chapters: timeout".into());
            return row;
        }
    };

    row.ch_count = chs.len();
    let mut seen_ch = HashSet::new();
    for c in &chs {
        if !seen_ch.insert(c.url.clone()) {
            row.dup_ch_urls += 1;
        }
    }
    if chs.is_empty() {
        row.error = Some("chapters: 0 chapters".into());
        return row;
    }

    let pages = match timeout(Duration::from_secs(20), src.pages(&chs[0].url)).await {
        Ok(Ok(v)) => v,
        Ok(Err(e)) => {
            row.error = Some(format!("pages: {e}"));
            return row;
        }
        Err(_) => {
            row.error = Some("pages: timeout".into());
            return row;
        }
    };

    row.page_count = pages.len();
    if pages.is_empty() {
        row.error = Some("pages: 0 pages".into());
        return row;
    }

    match timeout(Duration::from_secs(15), src.fetch_image(&pages[0])).await {
        Ok(Ok(img)) => {
            row.img_bytes = img.bytes.len();
            row.img_format = Some(format!("{:?}", img.format));
        }
        Ok(Err(e)) => {
            row.error = Some(format!("fetch_image: {e}"));
        }
        Err(_) => {
            row.error = Some("fetch_image: timeout".into());
        }
    }

    row
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    let args: Vec<String> = std::env::args().collect();
    let mode = args.get(1).map(|s| s.as_str()).unwrap_or("custom");
    let out_path = args
        .get(2)
        .map(|s| s.as_str())
        .unwrap_or("/tmp/deep_audit.jsonl");
    let resume = args.iter().any(|a| a == "--resume");

    let mut done_ids: HashSet<String> = HashSet::new();
    if resume {
        if let Ok(existing) = std::fs::read_to_string(out_path) {
            for line in existing.lines() {
                if let Ok(v) = serde_json::from_str::<serde_json::Value>(line) {
                    if let Some(id) = v.get("id").and_then(|s| s.as_str()) {
                        done_ids.insert(id.to_string());
                    }
                }
            }
        }
    }

    let catalog_path = args
        .windows(2)
        .find(|w| w[0] == "--catalog")
        .map(|w| w[1].as_str())
        .unwrap_or("/home/hussain/Projects/kuroha-source/catalog/sources_verified_working.json");

    let raw = std::fs::read_to_string(catalog_path)?;
    let configs: Vec<SourceConfig> = serde_json::from_str(&raw)?;
    let http = HttpClient::new(20)?;

    let filtered: Vec<SourceConfig> = configs
        .into_iter()
        .filter(|c| !done_ids.contains(&c.id))
        .filter(|c| match mode {
            "qjs" => matches!(c.tier(), ParserTier::Tier3QuickJs),
            "decl" => matches!(c.tier(), ParserTier::Tier2Declarative),
            "custom" => matches!(
                c.tier(),
                ParserTier::Tier2Declarative | ParserTier::Tier3QuickJs
            ),
            "all" => true,
            _ => c.id == mode,
        })
        .collect();

    let total = filtered.len();
    eprintln!(
        "Auditing {total} sources (mode={mode}, skipped={}) -> {out_path}",
        done_ids.len()
    );

    let file = Arc::new(Mutex::new(
        tokio::fs::OpenOptions::new()
            .create(true)
            .append(resume)
            .write(true)
            .truncate(!resume)
            .open(out_path)
            .await?,
    ));
    let sem = Arc::new(Semaphore::new(20));
    let done = Arc::new(std::sync::atomic::AtomicUsize::new(0));

    let mut handles = Vec::with_capacity(total);
    for cfg in filtered {
        let http = http.clone();
        let file = file.clone();
        let sem = sem.clone();
        let done = done.clone();
        handles.push(tokio::spawn(async move {
            let _permit = sem.acquire().await.unwrap();
            let src = ConfiguredSource::new(cfg, http);
            let row = audit_one(src).await;
            let line = serde_json::to_string(&row).unwrap() + "\n";
            {
                let mut f = file.lock().await;
                let _ = f.write_all(line.as_bytes()).await;
            }
            let n = done.fetch_add(1, std::sync::atomic::Ordering::Relaxed) + 1;
            if n % 50 == 0 || n == total {
                eprintln!("Progress: {n}/{total}");
            }
        }));
    }

    for h in handles {
        let _ = h.await;
    }

    eprintln!("Done! Wrote {total} rows to {out_path}");
    Ok(())
}
