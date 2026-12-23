"""Read-only comparison of a Moe export against a Tomeki desktop catalog."""
import sys, re, json, html, unicodedata, collections, urllib.parse, datetime
from pathlib import Path
source, data, output = map(Path,sys.argv[1:])
raw=source.read_text(encoding="utf-8-sig").lstrip()
doc,end=json.JSONDecoder().raw_decode(raw)
entries=doc["entries"]
books=json.loads((data/"Library.json").read_text(encoding="utf-8-sig"))
def normalized(value):
    return ''.join(c for c in unicodedata.normalize("NFKC",value or "").casefold() if c.isalnum())
def key(url):
    u=urllib.parse.urlsplit(url or "")
    return ((u.hostname or "").removeprefix("www."),urllib.parse.unquote(u.path).rstrip("/"))
def date(ms):
    return datetime.datetime.fromtimestamp(ms/1000,datetime.timezone(datetime.timedelta(hours=7))).date().isoformat() if ms and ms>0 else ""
index=collections.defaultdict(list)
names=collections.defaultdict(list)
slugs=collections.defaultdict(list)
for b in books:
    k=key(b["Link"])
    if k[0]: index[k].append(b)
    names[normalized(b["Title"])].append(b)
    if k[0] in ("toongod.org","toonily.com"):
        slugs[(k[0],k[1].split("/")[-1].lower())].append(b)
groups={k:[] for k in ["Missing fields","Exact match","Review match","History only","No match"]}
for e in entries:
    name=e.get("name") or e.get("titleId") or ""
    site=e["siteId"]
    candidates=index[key(e.get("url"))]
    if not candidates and site in ("toongod","toonily","toonily2"):
        candidates=slugs[("toongod.org" if site=="toongod" else "toonily.com",(e.get("slug") or "").strip("/").split("/")[-1].lower())]
    exact=len(candidates)==1
    if not candidates: candidates=names[normalized(name)]
    b=candidates[0] if len(candidates)==1 else {}
    values={"Started":date(e.get("startTs")),"Finished":date(e.get("endTs")),"Rating":e.get("score") if 0<(e.get("score") or 0)<=10 else ""}
    missing=[k for k,v in values.items() if v and not b.get(k)]
    if not b.get("Link") and e.get("url"): missing.append("Link")
    if not b.get("Cover") and not (data/"Covers"/(str(b.get("Id"))+".img")).exists() and e.get("img") in doc["imgs"]: missing.append("Cover")
    group="No match" if not candidates else "Review match" if not exact else "History only" if not b["InLibrary"] else "Missing fields" if missing else "Exact match"
    row=[site,name,b.get("Title","Multiple candidates" if candidates else "—"),*(v or "—" for v in values.values()),(e.get("progress") or {}).get("chap","—"),", ".join(missing) if group=="Missing fields" else "—"]
    groups[group].append("<tr>"+"".join("<td>"+html.escape(str(v))+"</td>" for v in row)+"</tr>")
content="""<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width"><title>Tomeki · Moe preview</title>
<style>body{background:#19171f;color:#f4edf1;font:15px/1.5 Segoe UI,sans-serif;margin:4vw}summary{cursor:pointer;font-size:20px;font-weight:600;color:#ffad9d;padding:15px 0}details{border-top:1px solid #514856}td,th{padding:10px;text-align:left;border-bottom:1px solid #38323f}table{border-collapse:collapse;width:100%}th{background:#282430;position:sticky;top:0}p{max-width:75ch;color:#ccc3d0}div{overflow:auto;max-height:65vh}</style>
<h1>Tomeki · Moe library preview</h1>"""
content+=f"<p>{len(entries)} entries compared with the PC library. No data changed. Extra text after the first JSON object was ignored.</p><p>Exact matches use a website and path or ToonGod/Toonily series ID. Review matches rely on names or have multiple candidates. No match means a different name could still exist. Only exact library matches are checked for blank dates, rating, link and cover. Dates use UTC+7. Chapter numbers are for reference.</p>"
for group,rows in groups.items():
    print(group,len(rows))
    content+=f"<details><summary>{group} · {len(rows)}</summary><div><table><tr>"+"".join(f"<th>{x}</th>" for x in ["Source","Moe title","PC title","Moe start","Moe finish","Moe rating","Moe chapter","Blank on PC"])+"</tr>"+"".join(rows)+"</table></div></details>"
output.write_text(content,encoding="utf-8")
