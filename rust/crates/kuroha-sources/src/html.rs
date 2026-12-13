use scraper::{ElementRef, Html, Selector};
use std::collections::HashSet;
use std::sync::OnceLock;
use url::Url;

pub fn parse_html(html: &str) -> Html {
    Html::parse_document(html)
}

pub fn select<'a>(doc: &'a Html, css: &str) -> Vec<ElementRef<'a>> {
    let Ok(sel) = Selector::parse(css) else {
        return Vec::new();
    };
    doc.select(&sel).collect()
}

pub fn select_in<'a>(el: ElementRef<'a>, css: &str) -> Vec<ElementRef<'a>> {
    let Ok(sel) = Selector::parse(css) else {
        return Vec::new();
    };
    el.select(&sel).collect()
}

pub fn first_text(el: ElementRef<'_>, css: &str) -> Option<String> {
    let Ok(sel) = Selector::parse(css) else {
        return None;
    };
    el.select(&sel)
        .next()
        .map(|e| e.text().collect::<Vec<_>>().join(" ").split_whitespace().collect::<Vec<_>>().join(" "))
        .filter(|s| !s.is_empty())
}

pub fn doc_first_text(doc: &Html, css: &str) -> Option<String> {
    let Ok(sel) = Selector::parse(css) else {
        return None;
    };
    doc.select(&sel)
        .next()
        .map(|e| e.text().collect::<Vec<_>>().join(" ").split_whitespace().collect::<Vec<_>>().join(" "))
        .filter(|s| !s.is_empty())
}

pub fn first_attr(el: ElementRef<'_>, css: &str, attr: &str) -> Option<String> {
    let Ok(sel) = Selector::parse(css) else {
        return None;
    };
    el.select(&sel)
        .next()
        .and_then(|e| e.value().attr(attr))
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

/// Extract an image URL from an `<img>` element using prioritized lazy-load attributes.
pub fn extract_image_attr(el: ElementRef<'_>, attrs: &[String], base_url: &str) -> Option<String> {
    for attr in attrs {
        if let Some(raw) = el.value().attr(attr.as_str()) {
            let trimmed = raw.trim();
            if !trimmed.is_empty() && !trimmed.starts_with("data:image/") {
                if let Some(resolved) = resolve_url(base_url, trimmed) {
                    return Some(resolved);
                }
            }
        }
    }
    // Fallback to srcset first URL
    if let Some(srcset) = el.value().attr("srcset").or_else(|| el.value().attr("data-srcset")) {
        if let Some(first) = srcset.split(',').next().and_then(|s| s.split_whitespace().next()) {
            if let Some(resolved) = resolve_url(base_url, first.trim()) {
                return Some(resolved);
            }
        }
    }
    None
}

pub fn resolve_url(base: &str, href: &str) -> Option<String> {
    let href = href.trim();
    if href.is_empty() || href.starts_with("javascript:") || href == "#" {
        return None;
    }
    if href.starts_with("//") {
        let scheme = if base.starts_with("http://") { "http:" } else { "https:" };
        return Some(format!("{scheme}{href}"));
    }
    if href.starts_with("http://") || href.starts_with("https://") {
        return Some(href.to_string());
    }
    let base_url = Url::parse(base).ok()?;
    base_url.join(href).ok().map(|u| u.to_string())
}

pub fn extract_chapter_number(name: &str) -> Option<f32> {
    let re = regex::Regex::new(r"(?i)(?:ch(?:apter)?\.?\s*|#)(\d+(?:\.\d+)?)").ok()?;
    if let Some(cap) = re.captures(name) {
        return cap.get(1)?.as_str().parse::<f32>().ok();
    }
    let num_re = regex::Regex::new(r"(\d+(?:\.\d+)?)").ok()?;
    num_re
        .captures(name)
        .and_then(|c| c.get(1))
        .and_then(|m| m.as_str().parse::<f32>().ok())
}

/// Collapse whitespace in a text node collection.
pub fn clean_text(raw: &str) -> String {
    raw.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn absolute_image_re() -> &'static regex::Regex {
    static RE: OnceLock<regex::Regex> = OnceLock::new();
    RE.get_or_init(|| {
        regex::Regex::new(
            r#"(?i)(?:https?:)?//[^\s"'<>\\]+?\.(?:jpe?g|png|webp|gif|avif|bmp)(?:\?[^\s"'<>\\]*)?"#,
        )
        .expect("valid image url regex")
    })
}

fn relative_image_re() -> &'static regex::Regex {
    static RE: OnceLock<regex::Regex> = OnceLock::new();
    RE.get_or_init(|| {
        regex::Regex::new(
            r#"(?i)(?:["'(=\s])(/[^\s"'<>\\]+?\.(?:jpe?g|png|webp|gif|avif|bmp)(?:\?[^\s"'<>\\]*)?)"#,
        )
        .expect("valid relative image url regex")
    })
}

fn chapter_hint_re() -> &'static regex::Regex {
    static RE: OnceLock<regex::Regex> = OnceLock::new();
    RE.get_or_init(|| {
        regex::Regex::new(
            r"(?i)(?:\b(?:chapter|chap\.?\s*\d|ch\.?\s*\d|episode|ep\.?\s*\d|b[oö]l[uü]m|cap[ií]tulo|chapitre|volume|vol\.?\s*\d|read)\b|第\s*\d+\s*[话話回巻卷章]|\d+\s*[话話回巻卷章화])",
        )
        .expect("valid chapter hint regex")
    })
}

fn is_image_path(url: &str) -> bool {
    let lower = url.to_ascii_lowercase();
    let path = lower.split(['?', '#']).next().unwrap_or(&lower);
    [".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif", ".bmp"]
        .iter()
        .any(|ext| path.ends_with(ext))
}

/// Reject assets that are almost never manga pages (chrome, ads, avatars, covers).
fn is_junk_image(url: &str) -> bool {
    let lower = url.to_ascii_lowercase();
    [
        "logo", "avatar", "favicon", "icon", "sprite", "placeholder", "spinner", "emoji",
        "gravatar", "advert", "/ads/", "/ad/", "banner", "badge", "pixel", "blank", "loading",
        "1x1", "transparent", "thumbnail", "/thumb", "-thumb", "_thumb", "cover",
    ]
    .iter()
    .any(|needle| lower.contains(needle))
}

/// URLs that look like they belong to a chapter image CDN path.
fn looks_like_chapter_asset(url: &str) -> bool {
    let lower = url.to_ascii_lowercase();
    if [
        "/chapter", "/uploads/", "/wp-content/", "/manga", "/comic", "/read", "/images/",
        "/image/", "/img", "/cdn", "/media", "/pages/", "/page/", "/scan", "/data/",
    ]
    .iter()
    .any(|needle| lower.contains(needle))
    {
        return true;
    }
    let filename = lower.rsplit('/').next().unwrap_or(&lower);
    regex::Regex::new(r"(?i)^(?:p|page|img|image|0?)\d{1,4}[._-]")
        .map(|re| re.is_match(filename))
        .unwrap_or(false)
}

fn in_chrome(el: ElementRef<'_>) -> bool {
    el.ancestors().any(|node| {
        node.value()
            .as_element()
            .map(|e| matches!(e.name(), "header" | "nav" | "footer" | "aside"))
            .unwrap_or(false)
    })
}

fn tiny_img(el: ElementRef<'_>) -> bool {
    let dim = |name: &str| {
        el.value()
            .attr(name)
            .and_then(|v| v.trim().parse::<u32>().ok())
    };
    matches!((dim("width"), dim("height")), (Some(w), _) if w > 0 && w < 80)
        || matches!((dim("width"), dim("height")), (_, Some(h)) if h > 0 && h < 80)
}

/// Pull every plausible image URL out of raw HTML, including JSON/JS-embedded ones.
pub fn extract_image_urls(html: &str, base_url: &str) -> Vec<String> {
    let normalized = html
        .replace("\\/", "/")
        .replace("\\u002F", "/")
        .replace("\\u002f", "/");
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    for cap in absolute_image_re().find_iter(&normalized) {
        let raw = cap.as_str().trim_end_matches(['"', '\'', ')', ',', ';']);
        if let Some(url) = resolve_url(base_url, raw) {
            if seen.insert(url.clone()) {
                out.push(url);
            }
        }
    }
    for cap in relative_image_re().captures_iter(&normalized) {
        if let Some(raw) = cap.get(1) {
            if let Some(url) = resolve_url(base_url, raw.as_str()) {
                if seen.insert(url.clone()) {
                    out.push(url);
                }
            }
        }
    }
    out
}

/// Universal chapter-page image extraction: content `<img>` tags first, then script/JSON URLs.
pub fn collect_page_images(
    doc: &Html,
    html: &str,
    base_url: &str,
    attrs: &[String],
) -> Vec<String> {
    let mut out = Vec::new();
    let mut seen = HashSet::new();

    for img in select(doc, "img") {
        if in_chrome(img) || tiny_img(img) {
            continue;
        }
        let Some(url) = extract_image_attr(img, attrs, base_url) else {
            continue;
        };
        if !is_image_path(&url) || is_junk_image(&url) {
            continue;
        }
        if seen.insert(url.clone()) {
            out.push(url);
        }
    }

    for url in extract_image_urls(html, base_url) {
        if !is_image_path(&url) || is_junk_image(&url) || !looks_like_chapter_asset(&url) {
            continue;
        }
        if seen.insert(url.clone()) {
            out.push(url);
        }
    }
    out
}

/// Universal chapter-link extraction keyed on href hints and link text (Chapter/Bölüm/…).
pub fn collect_chapter_links(doc: &Html, base_url: &str, page_url: &str) -> Vec<(String, String)> {
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    for a in select(doc, "a[href]") {
        let Some(href) = a.value().attr("href") else {
            continue;
        };
        let Some(url) = resolve_url(base_url, href) else {
            continue;
        };
        if url == page_url {
            continue;
        }
        let lower = url.to_ascii_lowercase();
        if lower.contains("/genre")
            || lower.contains("-genre")
            || lower.contains("/tag")
            || lower.contains("-tag")
            || lower.contains("/author")
            || lower.contains("/artist")
            || lower.contains("/login")
            || lower.contains("/register")
            || lower.contains("/search")
            || lower.contains("/page/")
            || lower.contains("facebook.com")
            || lower.contains("twitter.com")
            || lower.contains("discord.")
            || lower.contains("t.me/")
            || lower.contains("patreon.com")
            || lower.contains("ko-fi.com")
            || lower.contains("paypal.")
        {
            continue;
        }
        let text = clean_text(&a.text().collect::<Vec<_>>().join(" "));
        let title_attr = a.value().attr("title").map(clean_text).unwrap_or_default();
        let name = if !text.is_empty() { text } else { title_attr };
        let href_hint = lower.contains("/chapter")
            || lower.contains("-chapter-")
            || lower.contains("_chapter_")
            || lower.contains("/chapters/")
            || lower.contains("/read/")
            || lower.contains("/view/")
            || lower.contains("/episode")
            || lower.contains("/bolum")
            || lower.contains("/bölüm")
            || lower.contains("/capitulo")
            || lower.contains("/capítulo")
            || lower.contains("/chapitre")
            || lower.contains("/leer/")
            || lower.contains("/ver/")
            || lower.contains("/scan/");
        if !href_hint && !chapter_hint_re().is_match(&name) {
            continue;
        }
        // Avoid treating a series title that merely says "Read" as a chapter link.
        if !href_hint && name.len() < 2 {
            continue;
        }
        if !seen.insert(url.clone()) {
            continue;
        }
        out.push((url, name));
    }
    out
}

/// Heuristic: does this URL point at a chapter/reader page rather than a series page?
pub fn looks_like_chapter_url(url: &str) -> bool {
    let lower = url.to_ascii_lowercase();
    if [
        "chapter", "/read/", "/view/", "episode", "-bolum-", "/bolum/", "capitulo", "capítulo",
        "chapitre", "/leer/", "/ver/", "-chapter", "chapter-",
    ]
    .iter()
    .any(|needle| lower.contains(needle))
    {
        return true;
    }
    let Ok(parsed) = Url::parse(url) else {
        return false;
    };
    let segments: Vec<&str> = parsed
        .path_segments()
        .map(|s| s.filter(|p| !p.is_empty()).collect())
        .unwrap_or_default();
    let roots = ["manga", "comic", "series", "manhwa", "webtoon", "komik", "serie"];
    if let Some(idx) = segments.iter().position(|s| roots.contains(&s.to_ascii_lowercase().as_str())) {
        if segments.len().saturating_sub(idx + 1) <= 1 {
            return false;
        }
        // Extra segments after the series root are only a chapter when the final
        // segment itself looks like a chapter. `/manga/<id>/<slug>` is a series URL.
        let last = segments.last().copied().unwrap_or_default();
        let numeric = !last.is_empty() && last.chars().all(|c| c.is_ascii_digit());
        let ends_number = last
            .rsplit(['-', '_'])
            .next()
            .map(|tail| !tail.is_empty() && tail.chars().all(|c| c.is_ascii_digit()))
            .unwrap_or(false);
        return chapter_hint_re().is_match(last) || numeric || ends_number;
    }
    false
}

/// Universal series-link extraction from a listing/home page.
pub fn collect_manga_links(doc: &Html, base_url: &str, page_url: &str) -> Vec<(String, String)> {
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    for a in select(doc, "a[href]") {
        let Some(href) = a.value().attr("href") else {
            continue;
        };
        let Some(url) = resolve_url(base_url, href) else {
            continue;
        };
        if url == page_url {
            continue;
        }
        let lower = url.to_ascii_lowercase();
        let series_hint = lower.contains("/manga/")
            || lower.contains("/comic/")
            || lower.contains("/series/")
            || lower.contains("/manhwa/")
            || lower.contains("/webtoon/")
            || lower.contains("/komik/")
            || lower.contains("/title/")
            || lower.contains("/book/")
            || lower.contains("/novel/")
            || lower.contains("/seri/")
            || lower.contains("/catalog/")
            || lower.contains("/manga-")
            || lower.contains("/comic-")
            || lower.contains("/series-")
            || lower.contains("/webtoon-");
        if !series_hint {
            continue;
        }
        if lower.contains("chapter")
            || lower.contains("episode")
            || looks_like_chapter_url(&url)
            || lower.contains("/genre")
            || lower.contains("-genre")
            || lower.contains("/tag")
            || lower.contains("-tag")
            || lower.contains("/author")
            || lower.contains("/artist")
            || lower.contains("/page/")
            || lower.contains("/login")
            || lower.contains("/register")
            || lower.contains("/search")
            || lower.ends_with("/manga/")
            || lower.ends_with("/comic/")
            || lower.ends_with("/series/")
            || lower.ends_with("/komik/")
            || lower.ends_with("/manhwa/")
            || lower.ends_with("/webtoon/")
        {
            continue;
        }
        let text = clean_text(&a.text().collect::<Vec<_>>().join(" "));
        let title = if text.len() >= 2 {
            text
        } else if let Some(t) = a.value().attr("title").map(clean_text) {
            t
        } else if let Some(t) = select_in(a, "img[alt]")
            .into_iter()
            .next()
            .and_then(|img| img.value().attr("alt"))
            .map(clean_text)
        {
            t
        } else if let Some(t) = a.value().attr("aria-label").map(clean_text) {
            t
        } else {
            continue;
        };
        if title.len() < 2
            || title.eq_ignore_ascii_case("manga")
            || title.eq_ignore_ascii_case("series")
            || title.eq_ignore_ascii_case("comic")
            || chapter_hint_re().is_match(&title)
        {
            continue;
        }
        if !seen.insert(url.clone()) {
            continue;
        }
        out.push((url, title));
        if out.len() >= 30 {
            break;
        }
    }
    out
}

/// Best-effort document title from OpenGraph / `<title>` / first `<h1>`.
pub fn meta_title(doc: &Html) -> Option<String> {
    for sel in [
        "meta[property='og:title']",
        "meta[name='og:title']",
        "meta[name='twitter:title']",
    ] {
        if let Some(content) = select(doc, sel)
            .first()
            .and_then(|m| m.value().attr("content"))
            .map(clean_text)
            .filter(|s| !s.is_empty())
        {
            return Some(content);
        }
    }
    doc_first_text(doc, "h1").or_else(|| doc_first_text(doc, "title"))
}
