use crate::error::{Result, SourceError};
use crate::http::HttpClient;
use crate::model::{Chapter, Manga, Page, SearchFilters, SourceConfig};
use serde_json::Value;

fn api_base(cfg: &SourceConfig) -> &str {
    cfg.selectors
        .api_base
        .as_deref()
        .unwrap_or("https://api.mangadex.org")
        .trim_end_matches('/')
}

fn extract_id(url_or_id: &str) -> String {
    url_or_id
        .trim_end_matches('/')
        .rsplit('/')
        .next()
        .unwrap_or(url_or_id)
        .to_string()
}

fn lang_code(cfg: &SourceConfig) -> Option<String> {
    match cfg.lang.as_str() {
        "all" => None,
        "zh-Hans" => Some("zh".into()),
        "zh-Hant" => Some("zh-hk".into()),
        "pt-BR" => Some("pt-br".into()),
        "es-419" => Some("es-la".into()),
        "fil" => Some("fil".into()),
        other => Some(other.to_string()),
    }
}

fn api_headers(cfg: &SourceConfig) -> std::collections::HashMap<String, String> {
    let mut h = cfg.headers.clone();
    h.entry("User-Agent".to_string())
        .or_insert_with(|| "kuroha-sources/0.1".to_string());
    h
}

pub async fn popular(http: &HttpClient, cfg: &SourceConfig, page: u32) -> Result<Vec<Manga>> {
    let offset = (page.saturating_sub(1)) * 20;
    let mut url = format!(
        "{}/manga?limit=20&offset={offset}&includes[]=cover_art&order[followedCount]=desc&contentRating[]=safe&contentRating[]=suggestive",
        api_base(cfg)
    );
    if let Some(lang) = lang_code(cfg) {
        url.push_str(&format!("&availableTranslatedLanguage[]={lang}"));
    }
    let json: Value = http.get_json(&url, &api_headers(cfg), None).await?;
    parse_manga_list(&json, cfg)
}

pub async fn search(
    http: &HttpClient,
    cfg: &SourceConfig,
    query: &str,
    page: u32,
    _filters: &SearchFilters,
) -> Result<Vec<Manga>> {
    let offset = (page.saturating_sub(1)) * 20;
    let encoded: String = url::form_urlencoded::byte_serialize(query.as_bytes()).collect();
    let url = format!(
        "{}/manga?limit=20&offset={offset}&title={encoded}&includes[]=cover_art&contentRating[]=safe&contentRating[]=suggestive",
        api_base(cfg)
    );
    let json: Value = http.get_json(&url, &api_headers(cfg), None).await?;
    parse_manga_list(&json, cfg)
}

fn parse_manga_list(json: &Value, cfg: &SourceConfig) -> Result<Vec<Manga>> {
    let arr = json
        .get("data")
        .and_then(|v| v.as_array())
        .ok_or_else(|| SourceError::ParseMismatch("MangaDex missing data array".into()))?;
    let mut out = Vec::new();
    for item in arr {
        if let Some(m) = parse_manga_item(item, cfg) {
            out.push(m);
        }
    }
    Ok(out)
}

fn pick_title(attrs: &Value) -> Option<String> {
    let title_obj = attrs.get("title")?.as_object()?;
    title_obj
        .get("en")
        .or_else(|| title_obj.values().next())
        .and_then(|v| v.as_str())
        .map(|s| s.to_string())
}

fn parse_manga_item(item: &Value, cfg: &SourceConfig) -> Option<Manga> {
    let id = item.get("id")?.as_str()?.to_string();
    let attrs = item.get("attributes")?;
    let title = pick_title(attrs)?;
    let description = attrs
        .get("description")
        .and_then(|d| d.get("en").or_else(|| d.as_object().and_then(|m| m.values().next())))
        .and_then(|v| v.as_str())
        .map(|s| s.to_string());
    let status = attrs.get("status").and_then(|v| v.as_str()).map(|s| s.to_string());

    let mut cover_url = None;
    if let Some(rels) = item.get("relationships").and_then(|r| r.as_array()) {
        for rel in rels {
            if rel.get("type").and_then(|t| t.as_str()) == Some("cover_art") {
                if let Some(file) = rel
                    .get("attributes")
                    .and_then(|a| a.get("fileName"))
                    .and_then(|f| f.as_str())
                {
                    cover_url = Some(format!("https://uploads.mangadex.org/covers/{id}/{file}.256.jpg"));
                    break;
                }
            }
        }
    }
    let url = format!("{}/title/{id}", cfg.base_url.trim_end_matches('/'));
    Some(Manga {
        id,
        title,
        url,
        cover_url,
        author: None,
        description,
        genres: match attrs.get("originalLanguage").and_then(Value::as_str) {
            Some("ja") => vec!["Manga".into()],
            Some("ko") => vec!["Manhwa".into()],
            Some("zh" | "zh-hk") => vec!["Manhua".into()],
            _ => Vec::new(),
        },
        status,
    })
}

pub async fn details(http: &HttpClient, cfg: &SourceConfig, url_or_id: &str) -> Result<Manga> {
    let id = extract_id(url_or_id);
    let url = format!(
        "{}/manga/{id}?includes[]=cover_art&includes[]=author",
        api_base(cfg)
    );
    let json: Value = http.get_json(&url, &api_headers(cfg), None).await?;
    let item = json
        .get("data")
        .ok_or_else(|| SourceError::ParseMismatch("MangaDex details missing data".into()))?;
    parse_manga_item(item, cfg)
        .ok_or_else(|| SourceError::ParseMismatch("MangaDex details malformed".into()))
}

pub async fn chapters(http: &HttpClient, cfg: &SourceConfig, url_or_id: &str) -> Result<Vec<Chapter>> {
    let id = extract_id(url_or_id);
    let mut url = format!(
        "{}/manga/{id}/feed?limit=100&order[chapter]=desc&contentRating[]=safe&contentRating[]=suggestive&contentRating[]=erotica",
        api_base(cfg)
    );
    if let Some(lang) = lang_code(cfg) {
        url.push_str(&format!("&translatedLanguage[]={lang}"));
    }
    let json: Value = http.get_json(&url, &api_headers(cfg), None).await?;
    let arr = json
        .get("data")
        .and_then(|v| v.as_array())
        .ok_or_else(|| SourceError::ParseMismatch("MangaDex feed missing data".into()))?;

    let mut out = Vec::new();
    for ch in arr {
        let Some(ch_id) = ch.get("id").and_then(|v| v.as_str()) else {
            continue;
        };
        let attrs = ch.get("attributes").unwrap_or(&Value::Null);
        if attrs
            .get("externalUrl")
            .and_then(|v| v.as_str())
            .is_some_and(|s| !s.is_empty())
        {
            continue;
        }
        let ch_num_str = attrs.get("chapter").and_then(|v| v.as_str()).unwrap_or("");
        let title = attrs.get("title").and_then(|v| v.as_str()).unwrap_or("");
        let name = if title.is_empty() {
            format!("Chapter {ch_num_str}")
        } else if ch_num_str.is_empty() {
            title.to_string()
        } else {
            format!("Ch. {ch_num_str} - {title}")
        };
        let number = ch_num_str.parse::<f32>().ok();
        let date_upload = attrs
            .get("publishAt")
            .and_then(|v| v.as_str())
            .map(|s| s.to_string());
        out.push(Chapter {
            id: ch_id.to_string(),
            name,
            url: format!("{}/chapter/{ch_id}", cfg.base_url.trim_end_matches('/')),
            number,
            date_upload,
        });
    }
    if out.is_empty() {
        return Err(SourceError::ParseMismatch(format!(
            "MangaDex returned 0 chapters for {id}"
        )));
    }
    Ok(out)
}

pub async fn pages(http: &HttpClient, cfg: &SourceConfig, url_or_id: &str) -> Result<Vec<Page>> {
    let id = extract_id(url_or_id);
    let url = format!("{}/at-home/server/{id}", api_base(cfg));
    let json: Value = http.get_json(&url, &api_headers(cfg), None).await?;
    let base_url = json
        .get("baseUrl")
        .and_then(|v| v.as_str())
        .ok_or_else(|| SourceError::ParseMismatch("MangaDex at-home missing baseUrl".into()))?;
    let chapter = json
        .get("chapter")
        .ok_or_else(|| SourceError::ParseMismatch("MangaDex at-home missing chapter".into()))?;
    let hash = chapter
        .get("hash")
        .and_then(|v| v.as_str())
        .ok_or_else(|| SourceError::ParseMismatch("MangaDex at-home missing hash".into()))?;
    let files = chapter
        .get("data")
        .or_else(|| chapter.get("dataSaver"))
        .and_then(|v| v.as_array())
        .ok_or_else(|| SourceError::ParseMismatch("MangaDex at-home missing data array".into()))?;

    let mut out = Vec::new();
    for (idx, f) in files.iter().enumerate() {
        if let Some(fname) = f.as_str() {
            out.push(Page {
                index: idx,
                image_url: format!("{base_url}/data/{hash}/{fname}"),
                referer: Some(cfg.base_url.clone()),
                headers: Default::default(),
            });
        }
    }
    if out.is_empty() {
        return Err(SourceError::ParseMismatch(format!(
            "MangaDex returned 0 pages for {id}"
        )));
    }
    Ok(out)
}
