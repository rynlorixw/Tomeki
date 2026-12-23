"""Stage the reviewed Moe export separately. Never write the live PC library."""
import sys,json,hashlib,base64,collections,urllib.parse,datetime,shutil,os
from pathlib import Path
source,pc,out=map(Path,sys.argv[1:])
out.mkdir(exist_ok=False)
(out/"Covers").mkdir()
(out/"Books").mkdir()
(out/"test-only").touch()
(out/"offline").touch()
raw=source.read_text(encoding="utf-8-sig").lstrip()
j,end=json.JSONDecoder().raw_decode(raw)
books=json.loads((pc/"Library.json").read_text(encoding="utf-8-sig"))
shutil.copyfile(pc/"AndroidTypes.json",out/"AndroidTypes.json")
for part in ["Books","Covers"]:
    for f in (pc/part).iterdir():
        if f.is_file(): os.link(f,out/part/f.name)
ids={b["Id"] for b in books}
sites={"asura":"Asura Scans","comick":"Comick","comix":"Comix","drake":"Drake Scans","flame":"Flame Comics","mangadex":"MangaDex","mangafire":"MangaFire","manhuaplus":"ManhuaPlus","manhuarmtl.com":"ManhuaRMTL","manhuaus":"ManhuaUS","qi":"Qi Scans","reset":"Reset Scans","rizzcomic":"RizzComic","rolia":"Rolia Scan","thunder":"Thunder Scans","void":"Hive Scans","vortex":"Vortex Scans"}
bases={"asura":"asurascans.com/comics/","drake":"drakecomic.net/series/comic/","mangadex":"mangadex.org/title/","mangafire":"mangafire.to/title/","rolia":"roliascan.com/manga/","thunder":"en-thunderscans.com/comics/","void":"hivetoons.org/series/","manhuarmtl.com":"manhuarmtl.com/"}
def date(ms):
    return datetime.datetime.fromtimestamp(ms/1000,datetime.timezone(datetime.timedelta(hours=7))).date().isoformat() if ms and ms>0 else ""
def stamp(ms):
    return int(ms if ms>1e11 else 1000*ms) if ms and ms>0 else 0
summary=collections.Counter()
for i in j["entries"]:
    site=i["siteId"]
    slug=i["slug"].strip("/")
    if site=="toongod":
        assert any(b["Site"]=="mh_toongod_org_en" and urllib.parse.urlsplit(b["Link"]).path.strip("/").split("/")[-1].lower()==slug.lower() for b in books)
        summary["matched"]+=1
        continue
    bid=int.from_bytes(hashlib.sha256(("Moe/"+i["id"]).encode()).digest()[:8],"big",signed=True)
    assert bid not in ids
    ids.add(bid)
    title=i["name"]
    url=i.get("url","")
    rebuilt=False
    if url:
        assert urllib.parse.urlsplit(url).scheme=="https" and urllib.parse.urlsplit(url).hostname==bases[site].split("/")[0]
        summary["direct"]+=1
    elif site in bases and slug and ".." not in slug:
        url="https://"+bases[site]+urllib.parse.quote(slug,safe="/-_.%")
        rebuilt=True
        summary["derived"]+=1
    else:summary["no_url"]+=1
    progress=i.get("progress") or {}
    tags=set(i.get("tags",[]))&{1,2,3}
    kind={1:"Manga",2:"Manhua",3:"Manhwa"}[next(iter(tags))] if len(tags)==1 else {"manhuaus":"Manhua","mangadex":"Manga"}.get(site,"Other comics")
    record=dict(Id=bid,Title=title,Artist="",Site=sites[site],Link=url,Cover="",Category="",Status={1:"Reading",2:"On hold",3:"Plan to read",4:"Completed",5:"Dropped"}.get(i["folder"],"Unsorted"),
        Started=date(i.get("startTs")),Finished=date(i.get("endTs")),Rating=int(i.get("score") or 0),Added=stamp(i.get("createTs")),Read=stamp(progress.get("ts")),Page=0,Progress=0,Pages=0,Updates=0,LastChapter=progress.get("chap",0),Latest=(i.get("latest") or {}).get("chap",0),Chapters=[],InLibrary=True,Kind=kind,MoeId=i["id"],MoeSlug=slug,MoeFolder=i["folder"],Note=i.get("note"),DerivedLink=rebuilt)
    if i.get("img") in j["imgs"]:
        data=base64.b64decode(j["imgs"][i["img"]],validate=True)
        assert data[:4]==b'RIFF' and data[8:12]==b'WEBP'
        with (out/"Covers"/f"{bid}.img").open("xb") as f:f.write(data)
        summary["covers"]+=1
    books.append(record)
    summary["added"]+=1
assert summary["added"]==378 and summary["matched"]==5
print(summary)
(out/"Library.json").write_text(json.dumps(books,ensure_ascii=False),encoding="utf8")
