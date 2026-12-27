use crate::error::{Result, SourceError};
use crate::html::{clean_text, collect_page_images, parse_html, select, select_in};
use crate::http::HttpClient;
use crate::model::{Chapter, Manga, Page, SourceConfig};
use serde_json::Value;
use std::collections::HashMap;
use std::sync::Arc;
use tokio::sync::OnceCell;

fn base(cfg: &SourceConfig) -> &str {
    cfg.base_url.trim_end_matches('/')
}

fn mangaLang(lang: &str) -> &'static str {
    match lang {
        "en" => "english",
        "ja" => "japanese",
        "zh" => "chinese",
        "ko" => "korean",
        "es" => "spanish",
        "fr" => "french",
        "de" => "german",
        "ru" => "russian",
        _ => "",
    }
}

fn abs(cfg: &SourceConfig, href: &str) -> String {
    if href.starts_with("http") {
        href.to_string()
    } else if href.starts_with("//") {
        format!("https:{href}")
    } else if href.starts_with('/') {
        format!("{}{}", base(cfg), href)
    } else {
        format!("{}/{}", base(cfg), href)
    }
}

fn image_attr(cfg: &SourceConfig, img: scraper::ElementRef<'_>) -> Option<String> {
    let v = img.value();
    for a in ["data-cfsrc", "data-src", "data-lazy-src", "srcset", "src"] {
        if let Some(s) = v.attr(a).filter(|s| !s.is_empty()) {
            let s = if a == "srcset" {
                s.split(' ').next().unwrap_or(s)
            } else {
                s
            };
            return Some(abs(cfg, s));
        }
    }
    None
}

fn page_url(cfg: &SourceConfig, page: u32, popular: bool) -> String {
    let lang = mangaLang(&cfg.lang);
    let mut url = format!("{}/", base(cfg));
    if !lang.is_empty() {
        url.push_str(&format!("language/{lang}/"));
    }
    if popular && !lang.is_empty() {
        url.push_str("popular");
    }
    if url.ends_with('/') {
        url.push_str(&format!("?page={page}"));
    } else {
        url.push_str(&format!("/?page={page}"));
    }
    url
}

struct Profile {
    item: &'static str,
    title: &'static str,
    link: &'static str,
    cover: &'static str,
    detail: &'static str,
}

fn profile(cfg: &SourceConfig) -> Profile {
    let host = url::Url::parse(&cfg.base_url)
        .ok()
        .and_then(|u| u.host_str().map(|s| s.trim_start_matches("www.").to_string()))
        .unwrap_or_default();
    match host.as_str() {
        "nhentai.net" => Profile {
            item: ".gallery",
            title: ".caption",
            link: "a.cover",
            cover: "img",
            detail: "#info",
        },
        "hentaienvy.com" => Profile {
            item: ".hnv-gallery-card",
            title: ".hnv-gallery-card__title",
            link: "a",
            cover: ".hnv-gallery-cover img",
            detail: ".hnv-gallery-details",
        },
        "hentaizap.com" => Profile {
            item: ".hz-gallery-card",
            title: ".hz-gallery-card__title",
            link: ".hz-gallery-card__cover",
            cover: ".hz-gallery-card__cover img, .hz-gallery-card__media img",
            detail: ".hz-gallery-details",
        },
        "hentairox.com" => Profile {
            item: "article.hr-gallery-card",
            title: ".hr-gallery-card__title",
            link: ".hr-gallery-card__cover",
            cover: ".hr-gallery-card__cover img, .hr-gallery-card__media img",
            detail: ".hr-gallery-overview",
        },
        "asmhentai.com" => Profile {
            item: ".preview_item",
            title: ".caption",
            link: ".image a",
            cover: ".image img",
            detail: ".book_page",
        },
        "nhentai.xxx" => Profile {
            item: ".galleries_box .gallery_item, .fav_item",
            title: ".caption",
            link: "a",
            cover: "img",
            detail: ".gallery_top",
        },
        "hentaiera.com" | "imhentai.xxx" => Profile {
            item: "div.thumb",
            title: ".gallery_title",
            link: ".inner_thumb a, a",
            cover: ".left_cover img",
            detail: ".gallery_first",
        },
        _ => Profile {
            item: "div.thumb",
            title: "h2, .caption",
            link: ".inner_thumb a, a",
            cover: ".inner_thumb img, img",
            detail: ".gallery_top",
        },
    }
}

fn is_gallery_url(url: &str) -> bool {
    let lower = url.to_lowercase();
    if lower.contains("/category/")
        || lower.contains("/language/")
        || lower.contains("/tag/")
        || lower.contains("/search")
        || lower.contains("/favorites")
        || lower.contains("/user/")
    {
        return false;
    }
    lower.contains("/g/")
        || lower.contains("/gallery/")
        || lower.contains("/view/")
        || lower.contains("/read/")
        || lower.contains("/comic/")
}

fn pick<'a>(item: scraper::ElementRef<'a>, sels: &str) -> Option<scraper::ElementRef<'a>> {
    for sel in sels.split(',') {
        if let Some(e) = select_in(item, sel.trim()).into_iter().next() {
            return Some(e);
        }
    }
    None
}

fn parse_list(cfg: &SourceConfig, html: &str) -> Vec<Manga> {
    let doc = parse_html(html);
    let prof = profile(cfg);
    let mut out = Vec::new();
    for item in select(&doc, prof.item) {
        let title = pick(item, prof.title)
            .map(|e| clean_text(&e.text().collect::<String>()))
            .unwrap_or_default();
        let href = pick(item, prof.link)
            .and_then(|a| a.value().attr("href").map(|s| abs(cfg, s)))
            .or_else(|| item.value().attr("href").map(|s| abs(cfg, s)));
        let Some(url) = href else {
            continue;
        };
        if title.is_empty() || !is_gallery_url(&url) {
            continue;
        }
        let cover_url = pick(item, prof.cover).and_then(|i| image_attr(cfg, i));
        out.push(Manga {
            id: url.clone(),
            title,
            url,
            cover_url,
            author: None,
            description: None,
            genres: Vec::new(),
            status: Some("completed".into()),
        });
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn validates_image_mirrors() {
        let a = "https://i1.nhentai.net/galleries/123/2.png";
        assert!(same_page_mirror(a, &a.replace("i1.", "i2.")));
        for bad in [a.to_owned(), a.replace("i1.", "i2.evil."), a.replace("i1.", "i2.").replace("https:", "http:"),
                    a.replace("i1.", "i2.").replace("2.png", "3.png"), a.replace("i1.", "i2.").replace("123", "456")] {
            assert!(!same_page_mirror(a, &bad));
        }
    }

    #[test]
    fn credits_ignore_categories_groups_and_counts() {
        let doc = parse_html(r#"<div><a href="/groups/"><span class="name">group</span> 127.9k</a>
          <a href="/group/studio/">Studio</a><a href="/artist/a/"><span class="name">Artist A</span><span class="count">123</span></a>
          <a href="/artist/b/">Artist B</a><a href="/artist/b/">Artist B</a></div>"#);
        assert_eq!(gallery_artists(doc.root_element(), true).as_deref(), Some("Artist A\nArtist B"));
    }

    #[test]
    fn group_only_is_not_an_artist() {
        let doc = parse_html(r#"<a href="/artists/">artists</a><a href="/group/studio/">Studio</a>"#);
        assert_eq!(gallery_artists(doc.root_element(), true), None);
        assert_eq!(gallery_artists(doc.root_element(), false).as_deref(), Some("Studio"));
    }

    #[test]
    fn reads_gallery_reader_links() {
        let doc = parse_html(r##"<div id="info"><h1>Test</h1></div><div id="thumbnail-container"><a href="/g/123/1/">1</a><a href="/g/123/2/">2</a><a href="/g/999/3/">Other</a></div>"##);
        let pages = reader_pages(&doc, "https://nhentai.net/g/123/");
        assert_eq!(pages.len(), 2);
        assert_eq!(pages[1].image_url, "https://nhentai.net/g/123/2/");
    }

    #[test]
    fn reads_nhentai_gallery_cards() {
        let cfg = serde_json::from_value(serde_json::json!({
            "id": "test", "name": "Test", "lang": "all", "base_url": "https://nhentai.net"
        })).unwrap();
        let html = r#"<div class="gallery"><a class="cover" href="/g/123/">
          <img data-src="/cover.jpg"><div class="caption">Example</div></a></div>"#;
        let items = parse_list(&cfg, html);
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].title, "Example");
        assert_eq!(items[0].url, "https://nhentai.net/g/123/");
        assert_eq!(items[0].cover_url.as_deref(), Some("https://nhentai.net/cover.jpg"));
    }
}

pub async fn popular(http: &HttpClient, cfg: &SourceConfig, page: u32) -> Result<Vec<Manga>> {
    let host = url::Url::parse(&cfg.base_url)
        .ok()
        .and_then(|u| u.host_str().map(|s| s.trim_start_matches("www.").to_string()))
        .unwrap_or_default();
    if mangaLang(&cfg.lang).is_empty() && host == "hentairox.com" {
        let url = format!("{}/search/?sort=popular&page={page}", base(cfg));
        let html = http
            .get_text(&url, &cfg.headers, Some(&cfg.base_url))
            .await?;
        let out = parse_list(cfg, &html);
        if !out.is_empty() {
            return Ok(out);
        }
    }
    let mut urls = vec![page_url(cfg, page, true)];
    if mangaLang(&cfg.lang).is_empty() {
        urls.push(page_url(cfg, page, false));
    }
    urls.push(format!("{}/?page={page}", base(cfg)));
    urls.dedup();
    let mut last_err = None;
    for url in urls {
        match http
            .get_text(&url, &cfg.headers, Some(&cfg.base_url))
            .await
        {
            Ok(html) => {
                let out = parse_list(cfg, &html);
                if !out.is_empty() {
                    return Ok(out);
                }
            }
            Err(e @ SourceError::HttpStatus { cloudflare: true, .. }) => return Err(e),
            Err(e) => last_err = Some(e),
        }
    }
    Err(last_err.unwrap_or_else(|| {
        SourceError::ParseMismatch(format!(
            "GalleryAdults popular matched 0 items at {}",
            base(cfg)
        ))
    }))
}

pub async fn search(
    http: &HttpClient,
    cfg: &SourceConfig,
    query: &str,
    page: u32,
) -> Result<Vec<Manga>> {
    let lang = mangaLang(&cfg.lang);
    let encoded: String = url::form_urlencoded::byte_serialize(query.as_bytes()).collect();
    let candidates = if lang.is_empty() {
        vec![
            format!("{}/search/?q={encoded}&page={page}", base(cfg)),
            format!("{}/?s={encoded}&page={page}", base(cfg)),
        ]
    } else {
        vec![
            format!("{}/language/{lang}/search/?q={encoded}&page={page}", base(cfg)),
            format!("{}/search/?q={encoded}&page={page}", base(cfg)),
        ]
    };
    for url in candidates {
        if let Ok(html) = http.get_text(&url, &cfg.headers, Some(&cfg.base_url)).await {
            let out = parse_list(cfg, &html);
            if !out.is_empty() {
                return Ok(out);
            }
        }
    }
    Ok(Vec::new())
}

// The detail, chapter and reader calls all request the same gallery document.
type ReaderImage = (Page, Option<String>);

pub(crate) struct GalleryPreview {
    url: String,
    created: std::time::Instant,
    pages: Vec<Page>,
    first_image: Option<tokio::task::JoinHandle<Result<ReaderImage>>>,
    resolved: HashMap<String, Arc<OnceCell<ReaderImage>>>,
}

impl GalleryPreview {
    fn matches(&self, url: &str) -> bool {
        self.url == url && self.created.elapsed().as_secs() < 120
    }
}

fn is_nhentai(cfg: &SourceConfig) -> bool {
    base(cfg) == "https://nhentai.net"
}

fn remember_gallery(http: &HttpClient, cfg: &SourceConfig, url: &str, pages: Vec<Page>, prefetch: bool) {
    let Some(first) = pages.first().cloned() else { return };
    let client = http.clone();
    let config = cfg.clone();
    if let Ok(mut cache) = http.gallery.lock() {
        if cache.as_ref().is_some_and(|entry| entry.matches(url)
            && entry.pages.len() == pages.len()
            && entry.pages.iter().zip(&pages).all(|(a, b)| a.image_url == b.image_url)) {
            return;
        }
        if let Some(task) = cache.as_mut().and_then(|entry| entry.first_image.take()) {
            task.abort();
        }
        // Resolve only the first reader link while the detail screen is visible.
        let task = prefetch.then(|| tokio::spawn(async move { resolve_image(&client, &config, &first).await }));
        *cache = Some(GalleryPreview {
            url: url.to_owned(),
            created: std::time::Instant::now(),
            pages,
            first_image: task,
            resolved: HashMap::new(),
        });
    }
}

fn gallery_artists(info: scraper::ElementRef<'_>, strict: bool) -> Option<String> {
    let mut artists = Vec::new();
    for link in select_in(info, "a[href*='/artist']") {
        let href = link.value().attr("href")?;
        let path = href.split(['?', '#']).next().unwrap_or_default().trim_end_matches('/');
        let mut parts = path.rsplit('/');
        let slug = parts.next().unwrap_or_default();
        if slug.is_empty() || !matches!(parts.next(), Some("artist" | "artists")) {
            continue;
        }
        let label = select_in(link, ".name").first().copied().unwrap_or(link);
        let text = label.text().filter(|node| {
            !node.trim().is_empty()
        }).collect::<Vec<_>>().join(" ");
        let name = clean_text(&text);
        if !name.is_empty() && !artists.contains(&name) {
            artists.push(name);
        }
    }
    if artists.is_empty() && !strict {
        // Preserve the group fallback for other gallery engines.
        return select_in(info, "a[href*='/group/'], a[href*='/groups/']").into_iter()
            .map(|a| clean_text(&a.text().collect::<String>())).find(|s| !s.is_empty());
    }
    (!artists.is_empty()).then(|| artists.join("\n"))
}

pub async fn details(http: &HttpClient, cfg: &SourceConfig, url: &str) -> Result<Manga> {
    let html = http
        .get_text(url, &cfg.headers, Some(&cfg.base_url))
        .await?;
    let doc = parse_html(&html);
    let prof = profile(cfg);
    let info = select(&doc, prof.detail)
        .into_iter()
        .next()
        .ok_or_else(|| SourceError::ParseMismatch(format!("GalleryAdults details missing at {url}")))?;
    if is_nhentai(cfg) {
        remember_gallery(http, cfg, url, reader_pages(&doc, url), true);
    }
    let title = select_in(info, "h1")
        .first()
        .map(|e| clean_text(&e.text().collect::<String>()))
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "Gallery".into());
    let cover_url = select_in(info, ".cover img, .gt_cover img")
        .first()
        .and_then(|i| image_attr(cfg, *i))
        .or_else(|| {
            select(&doc, "head meta[property='og:image']")
                .first()
                .and_then(|e| e.value().attr("content").map(|s| s.to_string()))
        });
    let mut genres = Vec::new();
    for a in select_in(info, "a[href*='/tag/']") {
        let t = clean_text(&a.text().collect::<String>());
        if !t.is_empty() && !genres.contains(&t) {
            genres.push(t);
        }
    }
    let author = gallery_artists(info, is_nhentai(cfg));
    Ok(Manga {
        id: url.to_string(),
        title,
        url: url.to_string(),
        cover_url,
        author,
        description: None,
        genres,
        status: Some("completed".into()),
    })
}

pub async fn chapters(http: &HttpClient, cfg: &SourceConfig, url: &str) -> Result<Vec<Chapter>> {
    // Gallery sites have a single synthetic chapter pointing at the gallery page.
    let cached = is_nhentai(cfg) && http.gallery.lock().is_ok_and(|cache| {
        cache.as_ref().is_some_and(|entry| entry.matches(url))
    });
    if !cached {
        let html = http
            .get_text(url, &cfg.headers, Some(&cfg.base_url))
            .await?;
        if select(&parse_html(&html), profile(cfg).detail).is_empty()
            && !html.contains("gallery_top")
            && !html.contains("gallery_thumb")
            && !html.contains("gallery_first")
            && !html.contains("gallery-details")
            && !html.contains("book_page")
            && !html.contains("gallery_item")
        {
            return Err(SourceError::ParseMismatch(format!(
                "GalleryAdults gallery page invalid at {url}"
            )));
        }
    }
    Ok(vec![Chapter {
        id: url.to_string(),
        name: "Chapter".into(),
        url: url.to_string(),
        number: Some(1.0),
        date_upload: None,
    }])
}

pub fn is_reader_url(raw: &str) -> bool {
    let Ok(url) = url::Url::parse(raw) else { return false };
    let path: Vec<_> = url.path().trim_matches('/').split('/').collect();
    url.scheme() == "https" && url.host_str() == Some("nhentai.net")
        && matches!(path.as_slice(), ["g", id, page] if id.parse::<u64>().is_ok() && page.parse::<u32>().is_ok())
}

fn reader_pages(doc: &scraper::Html, gallery: &str) -> Vec<Page> {
    let Ok(base) = url::Url::parse(gallery) else { return Vec::new() };
    select(doc, "#thumbnail-container a[href], a.gallerythumb[href]").into_iter()
        .filter_map(|a| base.join(a.value().attr("href")?).ok())
        .filter(|u| is_reader_url(u.as_str()) && u.path().starts_with(&format!("{}/", base.path().trim_end_matches('/') )))
        .enumerate().map(|(index, url)| Page {
            index, image_url: url.to_string(), referer: Some(gallery.to_owned()), headers: HashMap::new()
        }).collect()
}

pub async fn reader_image(http: &HttpClient, cfg: &SourceConfig, page: &Page) -> Result<ReaderImage> {
    // A retry or concurrent download can reuse the same short-lived, resolved URL.
    // Never hold the gallery mutex over the network or retain a failed lookup.
    let cell = http.gallery.lock().ok().and_then(|mut cache| {
        let entry = cache.as_mut()?;
        if !entry.matches(page.referer.as_deref()?) || entry.pages.get(page.index)?.image_url != page.image_url {
            return None;
        }
        Some(entry.resolved.entry(page.image_url.clone()).or_default().clone())
    });
    let Some(cell) = cell else { return resolve_image(http, cfg, page).await };
    cell.get_or_try_init(|| async {
        if page.index == 0 {
            let pending = http.gallery.lock().ok().and_then(|mut cache| {
                let entry = cache.as_mut()?;
                if !Arc::ptr_eq(entry.resolved.get(&page.image_url)?, &cell) { return None; }
                entry.first_image.take()
            });
            if let Some(task) = pending {
                if let Ok(image) = task.await { return image; }
            }
        }
        resolve_image(http, cfg, page).await
    }).await.cloned()
}

async fn resolve_image(http: &HttpClient, cfg: &SourceConfig, page: &Page) -> Result<(Page, Option<String>)> {
    let html = http.get_text(&page.image_url, &cfg.headers, page.referer.as_deref()).await?;
    let doc = parse_html(&html);
    let (img, image_url) = select(&doc, "#image-container img").into_iter()
        .find_map(|img| image_attr(cfg, img).map(|url| (img, url)))
        .ok_or_else(|| SourceError::ParseMismatch(format!("Reader image missing at {}", page.image_url)))?;
    let alternate = if is_nhentai(cfg) {
        ["src", "data-src", "data-cfsrc", "data-lazy-src", "srcset"].into_iter()
            .filter_map(|attr| img.value().attr(attr))
            .flat_map(|value| value.split(','))
            .filter_map(|entry| entry.split_whitespace().next())
            .map(|candidate| abs(cfg, candidate))
            .find(|candidate| same_page_mirror(&image_url, candidate))
    } else {
        None
    };
    Ok((Page { image_url, referer: Some(page.image_url.clone()), ..page.clone() }, alternate))
}

// Only accept a second origin actually advertised by the same reader image.
// Never guess CDN names or change an image path, query, or transformation.
fn same_page_mirror(primary: &str, candidate: &str) -> bool {
    let (Ok(a), Ok(b)) = (url::Url::parse(primary), url::Url::parse(candidate)) else { return false };
    let valid = |u: &url::Url| {
        u.scheme() == "https" && u.port().is_none() && u.username().is_empty() && u.password().is_none()
            && u.host_str().and_then(|h| h.strip_suffix(".nhentai.net"))
                .and_then(|h| h.strip_prefix('i')).is_some_and(|n| n.bytes().all(|b| b.is_ascii_digit()))
    };
    valid(&a) && valid(&b) && a.host_str() != b.host_str()
        && a.path().starts_with("/galleries/") && a.path() == b.path()
        && a.query() == b.query() && a.fragment() == b.fragment()
}

fn input_value(doc: &scraper::Html, id: &str) -> String {
    select(doc, &format!("input[id='{id}']"))
        .first()
        .and_then(|e| e.value().attr("value").map(|s| s.to_string()))
        .unwrap_or_default()
}

fn parse_json_map(html: &str) -> Option<Value> {
    let start = html.find("$.parseJSON('")? + "$.parseJSON('".len();
    let rest = &html[start..];
    let end = rest.find("');")?;
    let raw = rest[..end].trim().replace("\\/", "/");
    serde_json::from_str(&raw).ok()
}

pub async fn pages(http: &HttpClient, cfg: &SourceConfig, url: &str) -> Result<Vec<Page>> {
    if is_nhentai(cfg) {
        if let Ok(cache) = http.gallery.lock() {
            if let Some(entry) = cache.as_ref().filter(|entry| entry.matches(url)) {
                return Ok(entry.pages.clone());
            }
        }
    }
    let html = http
        .get_text(url, &cfg.headers, Some(&cfg.base_url))
        .await?;
    let doc = parse_html(&html);
    if is_nhentai(cfg) {
        let pages = reader_pages(&doc, url);
        // Direct downloads skip details. Cache resolved links for retries without
        // prefetching page one, which may already be saved in a checkpoint.
        remember_gallery(http, cfg, url, pages.clone(), false);
        return if pages.is_empty() {
            Err(SourceError::ParseMismatch(format!("Gallery reader links missing at {url}")))
        } else {
            Ok(pages)
        };
    }
    let mut out = Vec::new();
    if let Some(images) = parse_json_map(&html) {
        let load_dir = input_value(&doc, "load_dir");
        let load_id = input_value(&doc, "load_id");
        let gallery_id = input_value(&doc, "gallery_id");
        let server_num = input_value(&doc, "load_server");
        let host = url::Url::parse(&cfg.base_url)
            .ok()
            .and_then(|u| u.host_str().map(|s| s.to_string()))
            .unwrap_or_default();
        let server = if server_num.is_empty() {
            select(&doc, ".cover img, .gt_cover img")
                .first()
                .and_then(|i| image_attr(cfg, *i))
                .and_then(|s| url::Url::parse(&s).ok())
                .and_then(|u| u.host_str().map(|s| s.to_string()))
                .unwrap_or(host)
        } else {
            format!("m{server_num}.{host}")
        };
        let images_uri = format!("https://{server}/{load_dir}/{load_id}");
        let _ = gallery_id;
        if let Some(map) = images.as_object() {
            let mut keys: Vec<i64> = map.keys().filter_map(|k| k.parse().ok()).collect();
            keys.sort();
            for (index, k) in keys.iter().enumerate() {
                let v = map.get(&k.to_string()).and_then(|v| v.as_str()).unwrap_or("");
                let ext = match v.split(',').next().unwrap_or("") {
                    "p" => "png",
                    "b" => "bmp",
                    "g" => "gif",
                    "w" => "webp",
                    _ => "jpg",
                };
                out.push(Page {
                    index,
                    image_url: format!("{images_uri}/{k}.{ext}"),
                    referer: Some(url.to_string()),
                    headers: HashMap::new(),
                });
            }
        }
    }
    if out.is_empty() {
        let mut urls = Vec::new();
        for a in select(&doc, ".gallery_thumb a, .gallery_thumb img") {
            let img = if a.value().name() == "img" {
                Some(a)
            } else {
                select_in(a, "img").into_iter().next()
            };
            if let Some(img) = img {
                if let Some(u) = image_attr(cfg, img) {
                    let ext = u.rsplit('.').next().unwrap_or("");
                    let full = u.replace(&format!("t.{ext}"), &format!(".{ext}"));
                    urls.push(full);
                }
            }
        }
        if urls.is_empty() {
            urls = collect_page_images(&doc, &html, url, &cfg.image_attrs);
        }
        out = urls
            .into_iter()
            .enumerate()
            .map(|(index, image_url)| Page {
                index,
                image_url,
                referer: Some(url.to_string()),
                headers: HashMap::new(),
            })
            .collect();
    }
    if out.is_empty() {
        return Err(SourceError::ParseMismatch(format!(
            "GalleryAdults pages empty at {url}"
        )));
    }
    Ok(out)
}
