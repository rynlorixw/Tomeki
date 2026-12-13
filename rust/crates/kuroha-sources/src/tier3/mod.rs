use crate::error::{Result, SourceError};
use crate::html::{
    collect_chapter_links, collect_manga_links, collect_page_images, parse_html, select,
};
use crate::http::HttpClient;
use crate::model::{Chapter, Manga, Page, SearchFilters, SourceConfig};
use aes::cipher::{block_padding::{Pkcs7, ZeroPadding}, BlockDecryptMut, KeyIvInit};
use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use md5::{Digest as _, Md5};
use rquickjs::{Context, Function, Runtime};
use sha2::Sha256;
use std::collections::HashMap;

type Aes128CbcDec = cbc::Decryptor<aes::Aes128>;
type Aes256CbcDec = cbc::Decryptor<aes::Aes256>;

fn script(cfg: &SourceConfig) -> Result<&str> {
    cfg.script
        .as_deref()
        .ok_or_else(|| SourceError::Config(format!("missing QuickJS script for {}", cfg.id)))
}

async fn run_js_call(
    http: &HttpClient,
    cfg: &SourceConfig,
    fn_name: &str,
    arg_json: &str,
) -> Result<String> {
    let code = script(cfg)?.to_string();
    let http_client = http.clone();
    let default_headers = cfg.headers.clone();
    let default_base = cfg.base_url.clone();
    let cfg_lang = cfg.lang.clone();
    let cfg_name = cfg.name.clone();
    let fn_name_owned = fn_name.to_string();
    let arg_owned = arg_json.to_string();
    let source_id = cfg.id.clone();

    let outer_handle = tokio::runtime::Handle::current();

    tokio::task::spawn_blocking(move || {
        let rt = Runtime::new()
            .map_err(|e| SourceError::QuickJs(format!("QuickJS Runtime init failed: {e}")))?;
        let ctx = Context::full(&rt)
            .map_err(|e| SourceError::QuickJs(format!("QuickJS Context init failed: {e}")))?;

        let res: std::result::Result<String, rquickjs::Error> = ctx.with(|ctx| {
            let globals = ctx.globals();
            globals.set("__base_url", default_base.trim_end_matches('/').to_string())?;
            globals.set("__lang", cfg_lang.clone())?;
            globals.set("__name", cfg_name.clone())?;

            // Host function: __http_get(url, referer) -> string
            let hc = http_client.clone();
            let hdrs = default_headers.clone();
            let base = default_base.clone();
            let h = outer_handle.clone();
            globals.set(
                "__http_get",
                Function::new(
                    ctx.clone(),
                    move |url: String, referer: Option<String>| -> rquickjs::Result<String> {
                        let hc = hc.clone();
                        let hdrs = hdrs.clone();
                        let ref_url = referer.unwrap_or_else(|| base.clone());
                        h.block_on(async move { hc.get_text(&url, &hdrs, Some(&ref_url)).await })
                            .map_err(|e| {
                                rquickjs::Error::new_from_js_message("host", "string", e.to_string())
                            })
                    },
                )?,
            )?;

            // Host function: __http_get_headers(url, headers_json, referer) -> string
            let hc = http_client.clone();
            let hdrs = default_headers.clone();
            let base = default_base.clone();
            let h = outer_handle.clone();
            globals.set(
                "__http_get_headers",
                Function::new(
                    ctx.clone(),
                    move |url: String, headers_json: Option<String>, referer: Option<String>| -> rquickjs::Result<String> {
                        let hc = hc.clone();
                        let mut merged = hdrs.clone();
                        if let Some(hj) = headers_json {
                            if let Ok(extra) = serde_json::from_str::<HashMap<String, String>>(&hj) {
                                merged.extend(extra);
                            }
                        }
                        let ref_url = referer.unwrap_or_else(|| base.clone());
                        h.block_on(async move { hc.get_text(&url, &merged, Some(&ref_url)).await })
                            .map_err(|e| {
                                rquickjs::Error::new_from_js_message("host", "string", e.to_string())
                            })
                    },
                )?,
            )?;

            // Host function: __http_post(url, body, headers_json, referer) -> string
            let hc = http_client.clone();
            let hdrs = default_headers.clone();
            let base = default_base.clone();
            let h = outer_handle.clone();
            globals.set(
                "__http_post",
                Function::new(
                    ctx.clone(),
                    move |url: String, body: String, headers_json: Option<String>, referer: Option<String>| -> rquickjs::Result<String> {
                        let hc = hc.clone();
                        let mut merged = hdrs.clone();
                        if let Some(hj) = headers_json {
                            if let Ok(extra) = serde_json::from_str::<HashMap<String, String>>(&hj) {
                                merged.extend(extra);
                            }
                        }
                        let ref_url = referer.unwrap_or_else(|| base.clone());
                        h.block_on(async move { hc.post_json_text(&url, &body, &merged, Some(&ref_url)).await })
                            .map_err(|e| {
                                rquickjs::Error::new_from_js_message("host", "string", e.to_string())
                            })
                    },
                )?,
            )?;

            // Host function: __http_post_form(url, form_json, headers_json, referer) -> string
            let hc = http_client.clone();
            let hdrs = default_headers.clone();
            let base = default_base.clone();
            let h = outer_handle.clone();
            globals.set(
                "__http_post_form",
                Function::new(
                    ctx.clone(),
                    move |url: String, form_json: String, headers_json: Option<String>, referer: Option<String>| -> rquickjs::Result<String> {
                        let hc = hc.clone();
                        let mut merged = hdrs.clone();
                        if let Some(hj) = headers_json {
                            if let Ok(extra) = serde_json::from_str::<HashMap<String, String>>(&hj) {
                                merged.extend(extra);
                            }
                        }
                        let form: HashMap<String, String> = serde_json::from_str(&form_json).unwrap_or_default();
                        let ref_url = referer.unwrap_or_else(|| base.clone());
                        h.block_on(async move {
                            let pairs: Vec<(&str, &str)> = form
                                .iter()
                                .map(|(k, v)| (k.as_str(), v.as_str()))
                                .collect();
                            hc.post_form_text(&url, &pairs, &merged, Some(&ref_url)).await
                        })
                            .map_err(|e| {
                                rquickjs::Error::new_from_js_message("host", "string", e.to_string())
                            })
                    },
                )?,
            )?;

            // Host function: __collect_manga_links(html, base_url, page_url) -> JSON array of { url, title }
            globals.set(
                "__collect_manga_links",
                Function::new(ctx.clone(), |html: String, base_url: String, page_url: String| -> rquickjs::Result<String> {
                    let doc = parse_html(&html);
                    let items: Vec<serde_json::Value> = collect_manga_links(&doc, &base_url, &page_url)
                        .into_iter()
                        .map(|(url, title)| serde_json::json!({ "url": url, "title": title }))
                        .collect();
                    Ok(serde_json::to_string(&items).unwrap_or_else(|_| "[]".into()))
                })?,
            )?;

            // Host function: __collect_chapter_links(html, base_url, page_url) -> JSON array of { url, name }
            globals.set(
                "__collect_chapter_links",
                Function::new(ctx.clone(), |html: String, base_url: String, page_url: String| -> rquickjs::Result<String> {
                    let doc = parse_html(&html);
                    let items: Vec<serde_json::Value> = collect_chapter_links(&doc, &base_url, &page_url)
                        .into_iter()
                        .map(|(url, name)| serde_json::json!({ "url": url, "name": name }))
                        .collect();
                    Ok(serde_json::to_string(&items).unwrap_or_else(|_| "[]".into()))
                })?,
            )?;

            // Host function: __collect_page_images(html, base_url) -> JSON array of strings
            globals.set(
                "__collect_page_images",
                Function::new(ctx.clone(), |html: String, base_url: String| -> rquickjs::Result<String> {
                    let doc = parse_html(&html);
                    let imgs = collect_page_images(&doc, &html, &base_url, &[]);
                    Ok(serde_json::to_string(&imgs).unwrap_or_else(|_| "[]".into()))
                })?,
            )?;

            // Host function: __html_select(html, css) -> JSON array of { text, attrs }
            globals.set(
                "__html_select",
                Function::new(ctx.clone(), |html: String, css: String| -> rquickjs::Result<String> {
                    let doc = parse_html(&html);
                    let els = select(&doc, &css);
                    let items: Vec<serde_json::Value> = els
                        .into_iter()
                        .map(|el| {
                            let text = el.text().collect::<Vec<_>>().join(" ").trim().to_string();
                            let mut attrs = HashMap::new();
                            for (k, v) in el.value().attrs() {
                                attrs.insert(k.to_string(), v.to_string());
                            }
                            serde_json::json!({ "text": text, "attrs": attrs })
                        })
                        .collect();
                    Ok(serde_json::to_string(&items).unwrap_or_else(|_| "[]".into()))
                })?,
            )?;

            // Host function: __crypto_hash(algo, input) -> hex string
            globals.set(
                "__crypto_hash",
                Function::new(ctx.clone(), |algo: String, input: String| -> String {
                    match algo.to_ascii_lowercase().as_str() {
                        "md5" => hex::encode(Md5::digest(input.as_bytes())),
                        _ => hex::encode(Sha256::digest(input.as_bytes())),
                    }
                })?,
            )?;

            // Host function: __aes_cbc_decrypt_b64(cipher_b64, key, iv) -> utf8 string
            globals.set(
                "__aes_cbc_decrypt_b64",
                Function::new(
                    ctx.clone(),
                    |cipher_b64: String, key: String, iv: String| -> rquickjs::Result<String> {
                        let mut buf = B64.decode(cipher_b64.trim()).map_err(|e| {
                            rquickjs::Error::new_from_js_message("b64", "string", e.to_string())
                        })?;
                        let kb = key.as_bytes();
                        let ivb = iv.as_bytes();
                        let pt = if kb.len() == 16 && ivb.len() == 16 {
                            Aes128CbcDec::new_from_slices(kb, ivb)
                                .map_err(|e| {
                                    rquickjs::Error::new_from_js_message("aes", "string", e.to_string())
                                })?
                                .decrypt_padded_mut::<Pkcs7>(&mut buf)
                                .map_err(|e| {
                                    rquickjs::Error::new_from_js_message("aes", "string", e.to_string())
                                })?
                        } else if kb.len() == 32 && ivb.len() == 16 {
                            Aes256CbcDec::new_from_slices(kb, ivb)
                                .map_err(|e| {
                                    rquickjs::Error::new_from_js_message("aes", "string", e.to_string())
                                })?
                                .decrypt_padded_mut::<Pkcs7>(&mut buf)
                                .map_err(|e| {
                                    rquickjs::Error::new_from_js_message("aes", "string", e.to_string())
                                })?
                        } else {
                            return Err(rquickjs::Error::new_from_js_message(
                                "aes",
                                "string",
                                "invalid key/iv length",
                            ));
                        };
                        Ok(String::from_utf8_lossy(pt).to_string())
                    },
                )?,
            )?;

            // Host function: __aes_cbc_decrypt_hex(cipher_b64, key_hex, iv_hex, padding) -> utf8 string
            globals.set(
                "__aes_cbc_decrypt_hex",
                Function::new(
                    ctx.clone(),
                    |cipher_b64: String, key_hex: String, iv_hex: String, padding: Option<String>| -> rquickjs::Result<String> {
                        let mut buf = B64.decode(cipher_b64.trim()).map_err(|e| {
                            rquickjs::Error::new_from_js_message("b64", "string", e.to_string())
                        })?;
                        let kb = hex::decode(key_hex.trim()).map_err(|e| {
                            rquickjs::Error::new_from_js_message("hex", "string", e.to_string())
                        })?;
                        let ivb = hex::decode(iv_hex.trim()).map_err(|e| {
                            rquickjs::Error::new_from_js_message("hex", "string", e.to_string())
                        })?;
                        let use_zero = padding.as_deref().map(|p| p.eq_ignore_ascii_case("zero")).unwrap_or(false);
                        let pt: &[u8] = match (kb.len(), ivb.len(), use_zero) {
                            (16, 16, false) => Aes128CbcDec::new_from_slices(&kb, &ivb)
                                .map_err(|e| rquickjs::Error::new_from_js_message("aes", "string", e.to_string()))?
                                .decrypt_padded_mut::<Pkcs7>(&mut buf)
                                .map_err(|e| rquickjs::Error::new_from_js_message("aes", "string", e.to_string()))?,
                            (32, 16, false) => Aes256CbcDec::new_from_slices(&kb, &ivb)
                                .map_err(|e| rquickjs::Error::new_from_js_message("aes", "string", e.to_string()))?
                                .decrypt_padded_mut::<Pkcs7>(&mut buf)
                                .map_err(|e| rquickjs::Error::new_from_js_message("aes", "string", e.to_string()))?,
                            (16, 16, true) => Aes128CbcDec::new_from_slices(&kb, &ivb)
                                .map_err(|e| rquickjs::Error::new_from_js_message("aes", "string", e.to_string()))?
                                .decrypt_padded_mut::<ZeroPadding>(&mut buf)
                                .map_err(|e| rquickjs::Error::new_from_js_message("aes", "string", e.to_string()))?,
                            (32, 16, true) => Aes256CbcDec::new_from_slices(&kb, &ivb)
                                .map_err(|e| rquickjs::Error::new_from_js_message("aes", "string", e.to_string()))?
                                .decrypt_padded_mut::<ZeroPadding>(&mut buf)
                                .map_err(|e| rquickjs::Error::new_from_js_message("aes", "string", e.to_string()))?,
                            _ => {
                                return Err(rquickjs::Error::new_from_js_message(
                                    "aes",
                                    "string",
                                    "invalid key/iv length",
                                ));
                            }
                        };
                        Ok(String::from_utf8_lossy(pt).to_string())
                    },
                )?,
            )?;

            ctx.eval::<(), _>(code.as_str())?;
            let call_expr = format!("JSON.stringify({fn_name_owned}({arg_owned}))");
            ctx.eval::<String, _>(call_expr.as_str())
        });

        res.map_err(|e| {
            SourceError::QuickJs(format!("JS execution failed in {source_id}::{fn_name_owned}: {e}"))
        })
    })
    .await
    .map_err(|e| SourceError::QuickJs(format!("QuickJS worker panicked: {e}")))?
}

pub async fn popular(http: &HttpClient, cfg: &SourceConfig, page: u32) -> Result<Vec<Manga>> {
    let raw = run_js_call(http, cfg, "popular", &page.to_string()).await?;
    serde_json::from_str(&raw)
        .map_err(|e| SourceError::ParseMismatch(format!("QuickJS popular JSON invalid: {e}")))
}

pub async fn search(
    http: &HttpClient,
    cfg: &SourceConfig,
    query: &str,
    page: u32,
    _filters: &SearchFilters,
) -> Result<Vec<Manga>> {
    let arg = serde_json::json!({ "query": query, "page": page }).to_string();
    let raw = run_js_call(http, cfg, "search", &arg).await?;
    serde_json::from_str(&raw)
        .map_err(|e| SourceError::ParseMismatch(format!("QuickJS search JSON invalid: {e}")))
}

pub async fn details(http: &HttpClient, cfg: &SourceConfig, url: &str) -> Result<Manga> {
    let arg = serde_json::to_string(url).unwrap_or_else(|_| "\"\"".into());
    let raw = run_js_call(http, cfg, "details", &arg).await?;
    serde_json::from_str(&raw)
        .map_err(|e| SourceError::ParseMismatch(format!("QuickJS details JSON invalid: {e}")))
}

pub async fn chapters(http: &HttpClient, cfg: &SourceConfig, url: &str) -> Result<Vec<Chapter>> {
    let arg = serde_json::to_string(url).unwrap_or_else(|_| "\"\"".into());
    let raw = run_js_call(http, cfg, "chapters", &arg).await?;
    serde_json::from_str(&raw)
        .map_err(|e| SourceError::ParseMismatch(format!("QuickJS chapters JSON invalid: {e}")))
}

pub async fn pages(http: &HttpClient, cfg: &SourceConfig, url: &str) -> Result<Vec<Page>> {
    let arg = serde_json::to_string(url).unwrap_or_else(|_| "\"\"".into());
    let raw = run_js_call(http, cfg, "pages", &arg).await?;
    serde_json::from_str(&raw)
        .map_err(|e| SourceError::ParseMismatch(format!("QuickJS pages JSON invalid: {e}")))
}
