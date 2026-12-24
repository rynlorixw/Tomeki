using System.IO.Compression;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Security.Cryptography;
using System.Text.RegularExpressions;
using System.Globalization;

namespace Tomeki;

// The PC catalog remains the original array. Opaque mobile sections are stored separately.
internal static class Catalog
{
    static string Mobile=>Path.Combine(Store.Root,"Mobile");
    public static bool HasOriginal=>Directory.Exists(Mobile)&&Directory.EnumerateFiles(Mobile,"*.bak").Any();
    public static long NewId()=>Random.Shared.NextInt64(1,long.MaxValue);
    public static Book Copy(Book book)=>JsonSerializer.Deserialize<Book>(JsonSerializer.SerializeToUtf8Bytes(book))!;
    public static IEnumerable<string> Keys(Book b)
    {
        if(!Uri.TryCreate(b.Link,UriKind.Absolute,out var uri)||uri.Scheme is not ("http" or "https"))yield break;
        string host=uri.IdnHost.ToLowerInvariant();
        if(host.StartsWith("www."))host=host[4..];
        string path=uri.AbsolutePath.TrimEnd('/');
        var gallery=Regex.Match(path,@"^/g/(\d+)(?:/\d+)?$");
        if(host=="nhentai.net"&&gallery.Success)yield return "gallery:"+gallery.Groups[1].Value;
        else if(path!=""||uri.Query!="")yield return host+(uri.IsDefaultPort?"":":"+uri.Port)+path+uri.Query+uri.Fragment;
    }
    public static bool Same(Book a,Book b)=>Keys(a).Intersect(Keys(b)).Any();
    static string Hash(byte[] bytes)=>Convert.ToHexString(SHA256.HashData(bytes));
    static string Name(ZipArchiveEntry entry)=>Path.GetFileNameWithoutExtension(entry.Name).ToLowerInvariant();
    const long MaxSection=128L*1024*1024, MaxBytes=512L*1024*1024;
    const int MaxEntries=30000;
    static void CheckSection(long length)
    {
        if(length>MaxSection)throw new InvalidDataException("Backup section exceeds 128 MiB.");
    }
    static byte[] ReadEntry(ZipArchiveEntry e)
    {
        CheckSection(e.Length);
        var bytes=new byte[(int)e.Length];
        using var stream=e.Open();stream.ReadExactly(bytes);
        if(stream.ReadByte()!=-1)throw new InvalidDataException("Incorrect entry size.");
        return bytes;
    }
    static ZipArchive Open(string path)
    {
        var z=ZipFile.OpenRead(path);
        try{
            long total=0;
            if(z.Entries.Count>MaxEntries)throw new InvalidDataException("Backup exceeds 30,000 entries.");
            foreach(var entry in z.Entries){
                CheckSection(entry.Length);
                total+=entry.Length;
                if(total>MaxBytes)throw new InvalidDataException("Backup contents exceed 512 MiB.");
            }
            return z;
        }catch{z.Dispose();throw;}
    }
    static void Write(ZipArchive z,string name,byte[] bytes)
    {
        CheckSection(bytes.Length);
        using var stream=z.CreateEntry(name,CompressionLevel.Fastest).Open();stream.Write(bytes);
    }
    static byte[] Json<T>(T value)=>JsonSerializer.SerializeToUtf8Bytes(value);
    static string Text(JsonObject obj,string name)=>obj[name]?.ToString()??"";
    static long Num(JsonObject obj,string name)=>obj[name] is not JsonValue value ? 0 : value.TryGetValue<long>(out var n) ? n : value.GetValue<int>();
    static List<JsonObject> Rows(ZipArchive zip,string name)
    {
        var e=zip.Entries.SingleOrDefault(x=>Name(x)==name);
        return e==null?[]:JsonSerializer.Deserialize<List<JsonObject>>(ReadEntry(e))??throw new InvalidDataException(name);
    }
    static string ReadState(string state)=>state.ToLowerInvariant() switch {
        "reading"=>"Reading","completed"=>"Completed","plan_to_read"=>"Plan to read","on_hold"=>"On hold",
        "dropped"=>"Dropped","re_reading" or "rereading"=>"Re-reading",_=>"Unsorted"};
    static string Date(string? value) => DateOnly.TryParseExact(value,"yyyy-MM-dd",CultureInfo.InvariantCulture,DateTimeStyles.None,out _) ? value : "";
    static JsonObject? Settings(JsonNode? root) => root is JsonArray {Count:>0} array ? array[0] as JsonObject : root as JsonObject;
    static List<Book> FromMobile(ZipArchive z)
    {
        var groups=Rows(z,"categories").ToDictionary(c=>Num(c,"category_id"),c=>Text(c,"title"));
        var titles=new Dictionary<long,Book>();
        Book Get(JsonObject entry)
        {
            var id=Num(entry,"manga_id");
            if(titles.TryGetValue(id,out var found))return found;
            var m=entry["manga"]!.AsObject();
            if(Num(m,"id")!=id)throw new InvalidDataException("Inconsistent manga ID.");
            var book=new Book{Id=id,Title=Text(m,"title"),Artist=Text(m,"author"),Site=Text(m,"source"),Link=Text(m,"public_url"),
                Cover=Text(m,"cover_url"),Groups=[],Status="Unsorted",Tags=string.Join(", ",(m["tags"]?.AsArray()??[]).Select(t=>t!["title"]!.ToString()))};
            titles.Add(id,book);return book;
        }
        foreach(var entry in Rows(z,"favourites")){
            var b=Get(entry);b.InLibrary=true;b.Added=Math.Max(b.Added,Num(entry,"created_at"));
            b.Favorite|=entry["pinned"]?.GetValue<bool>()??false;
            var group=groups.GetValueOrDefault(Num(entry,"category_id"),"Imported");
            if(!b.Groups!.Contains(group))b.Groups.Add(group);
            b.Category=string.Join(", ",b.Groups);
        }
        foreach(var h in Rows(z,"history")){
            var b=Get(h);b.Read=Num(h,"updated_at");b.Page=checked((int)Num(h,"page"));b.Progress=h["percent"]?.GetValue<double>()??0;
        }
        var settings=z.Entries.SingleOrDefault(e=>Name(e)=="settings");
        if(settings!=null&&Settings(JsonNode.Parse(ReadEntry(settings))) is {} prefs){
            foreach(var b in titles.Values){
                b.Started=Date(Text(prefs,"tomeki_started_"+b.Id));
                b.Finished=Date(Text(prefs,"tomeki_finished_"+b.Id));
            }
        }
        foreach(var r in Rows(z,"scrobbling")){
            if(Num(r,"scrobbler")!=0||Num(r,"id")!=0||!titles.TryGetValue(Num(r,"manga_id"),out var b))continue;
            b.Status=ReadState(Text(r,"status"));b.LastChapter=Num(r,"chapter");b.Rating=(int)Math.Round(10*(r["rating"]?.GetValue<double>()??0));
            if(r.ContainsKey("started_at"))b.Started=Date(Text(r,"started_at"));
            if(r.ContainsKey("finished_at"))b.Finished=Date(Text(r,"finished_at"));
        }
        if(titles.Count==0)throw new InvalidDataException("No library or history records in this backup.");
        return titles.Values.ToList();
    }

    public sealed record Batch(List<Book> Next,Dictionary<string,byte[]> Assets,string Message,bool Replace,bool NoChanges=false)
    {
        public void Save(List<Book> current)
        {
            if(NoChanges)return;
            if(File.Exists(Store.Catalog))
                Export(Path.Combine(Store.Root,"Before-import-"+DateTime.Now.ToString("yyyyMMdd-HHmmss-fff")+".tomeki"),current,true,true);
            var changed=new List<(string path,string? previous)>();
            try{
                if(Replace&&HasOriginal)
                    foreach(var old in Directory.EnumerateFiles(Mobile,"*.bak").ToArray()){
                        var saved=old+"."+Guid.NewGuid().ToString("N")+".previous";
                        File.Move(old,saved);changed.Add((old,saved));
                    }
                foreach(var (key,bytes) in Assets){
                    string dest=Path.Combine(Store.Root,key);
                    Directory.CreateDirectory(Path.GetDirectoryName(dest)!);
                    if(File.Exists(dest)&&File.ReadAllBytes(dest).AsSpan().SequenceEqual(bytes))continue;
                    string? old=File.Exists(dest)?dest+"."+Guid.NewGuid().ToString("N")+".previous":null;
                    if(old!=null)File.Move(dest,old);
                    changed.Add((dest,old));File.WriteAllBytes(dest,bytes);
                }
                Store.Save(Next);
            }catch{
                foreach(var (file,old) in changed.AsEnumerable().Reverse()){
                    if(old!=null)File.Move(old,file,true);else File.Delete(file);
                }
                throw;
            }
        }
    }
    public static Batch Read(string file,List<Book> current,bool replace) =>
        ReadArchive(file,current,replace,false);
    static Batch ReadArchive(string file,List<Book> current,bool replace,bool verifyOnly)
    {
        if(new FileInfo(file).Length>MaxBytes)throw new InvalidDataException("Library backup exceeds 512 MiB.");
        var assets=new Dictionary<string,byte[]>();
        List<Book> incoming;
        bool desktop=false;
        if(Path.GetExtension(file).Equals(".json",StringComparison.OrdinalIgnoreCase)){
            using var json=File.OpenRead(file);
            incoming=JsonSerializer.Deserialize<List<Book>>(json)??throw new InvalidDataException();
        }else{
            using var z=Open(file);
            if(z.GetEntry("Library.json") is {} catalog){
                desktop=true;
                incoming=JsonSerializer.Deserialize<List<Book>>(ReadEntry(catalog))??throw new InvalidDataException();
                var bookIds=incoming.Select(x=>x?.Id??0).ToHashSet();
                foreach(var e in z.Entries){
                    if(Regex.IsMatch(e.FullName,@"^Covers/-?\d+\.img\z")){
                        if(!long.TryParse(Path.GetFileNameWithoutExtension(e.Name),out var coverId)||!bookIds.Contains(coverId))
                            throw new InvalidDataException("Orphaned cover.");
                        if(verifyOnly){
                            using var stream=e.Open();
                            stream.CopyTo(Stream.Null);
                        }else assets.Add(e.FullName,ReadEntry(e));
                    }
                    if(Regex.IsMatch(e.FullName,@"^Mobile/[A-F0-9]{64}\.bak\z")){
                        using var stream=e.Open();
                        if(Convert.ToHexString(SHA256.HashData(stream))!=Path.GetFileNameWithoutExtension(e.Name))throw new InvalidDataException("Damaged Android section.");
                        if(!verifyOnly)assets.Add(e.FullName,ReadEntry(e));
                    }
                }
            }else{
                incoming=FromMobile(z);
                if(!verifyOnly){
                    var bytes=File.ReadAllBytes(file);
                    assets["Mobile/"+Hash(bytes)+".bak"]=bytes;
                }
            }
        }
        if(replace&&!desktop)throw new InvalidDataException("Restore requires a Tomeki desktop backup.");
        if(incoming.Any(b=>b==null||b.Id==0||string.IsNullOrWhiteSpace(b.Title)||b.Link==null||b.Site==null||b.Category==null||b.Tags==null||b.Chapters==null||b.Status==null||b.Artist==null||b.Cover==null))
            throw new InvalidDataException("Invalid or incomplete title record.");
        var next=replace?new List<Book>():current.ToList();
        var ids=next.Select(x=>x.Id).ToHashSet();
        var links=next.Where(b=>b.ParentId==null).SelectMany(Keys).ToHashSet();
        int skipped=0;
        foreach(var b in incoming){
            if(!replace&&(ids.Contains(b.Id)||(b.ParentId==null&&Keys(b).Any(links.Contains)))){
                skipped++;assets.Remove($"Covers/{b.Id}.img");continue;
            }
            if(!ids.Add(b.Id))throw new InvalidDataException("Duplicate ID in backup.");
            if(b.ParentId==null)links.UnionWith(Keys(b));
            next.Add(b);
        }
        if(!replace&&next.Count==current.Count)
            return new(next,[],$"No new records. Skipped {skipped} duplicate or conflicting records. Your library and backup files are unchanged.",false,true);
        string msg=replace?$"Restore {next.Count(b=>b.InLibrary)} titles in place of the current library?":
            $"Add {next.Count-current.Count} records? {skipped} duplicate or conflicting records will be skipped. Existing progress stays unchanged.";
        var archives=assets.Keys.Where(key=>key.StartsWith("Mobile/",StringComparison.Ordinal)).ToArray();
        if(archives.Length>0){
            if(skipped>0){
                // A whole original would attach skipped titles, their progress and private settings.
                var accepted=next.Skip(current.Count).Select(b=>b.Id).ToHashSet();
                foreach(var key in archives){
                    var subset=AcceptedRecords(assets[key],accepted);
                    assets.Remove(key);
                    if(subset!=null)assets["Mobile/"+Hash(subset)+".bak"]=subset;
                }
                msg+="\nOnly the added records and their reading history will be retained from Android. Keep the source backup for bookmarks, settings and other sections.";
            }else msg+="\nThis will also keep the original Android backup sections on this PC. They may contain private settings and community identity.";
            foreach(var pair in assets)CheckSection(pair.Value.LongLength);
        }
        return new(next,assets,msg+"\n\nA local recovery copy will be saved before changes.",replace);
    }
    static byte[]? AcceptedRecords(byte[] bytes,HashSet<long> accepted)
    {
        using var input=new ZipArchive(new MemoryStream(bytes),ZipArchiveMode.Read);
        var favs=Rows(input,"favourites").Where(row=>accepted.Contains(Num(row,"manga_id"))).ToList();
        var history=Rows(input,"history").Where(row=>accepted.Contains(Num(row,"manga_id"))).ToList();
        if(favs.Count+history.Count==0)return null;
        var groups=favs.Select(r=>Num(r,"category_id")).ToHashSet();
        using var output=new MemoryStream();
        using(var z=new ZipArchive(output,ZipArchiveMode.Create,true)){
            Write(z,"categories",Json(Rows(input,"categories").Where(r=>groups.Contains(Num(r,"category_id")))));
            Write(z,"favourites",Json(favs));
            Write(z,"history",Json(history));
            Write(z,"scrobbling",Json(Rows(input,"scrobbling").Where(r=>accepted.Contains(Num(r,"manga_id")))));
        }
        return output.ToArray();
    }
    public static void Export(string file,List<Book> books,bool desktop,bool preserve)
    {
        var relative=Path.GetRelativePath(Store.Root,file);
        if(!Path.IsPathRooted(relative)&&!relative.StartsWith(".."+Path.DirectorySeparatorChar)&&!relative.StartsWith("Before-import-",StringComparison.Ordinal))
            throw new IOException("Save backups outside the active Data folder.");
        var isJson=!desktop&&file.EndsWith(".json",StringComparison.OrdinalIgnoreCase);
        var tmp=file+"."+Guid.NewGuid().ToString("N")+(isJson?".json":"");
        try{
            var copy=books.Select(b=>{var x=Copy(b);x.Kind=b.TypeName;return x;}).ToList();
            if(isJson)File.WriteAllBytes(tmp,Json(copy));
            else using(var z=ZipFile.Open(tmp,ZipArchiveMode.Create)){
                if(desktop){
                    var payload=Json(copy);
                    long total=payload.Length;
                    int count=1;
                    void AddFile(string source,string name,CompressionLevel level){
                        var size=new FileInfo(source).Length;
                        CheckSection(size);
                        total+=size;
                        if(total>MaxBytes||++count>MaxEntries)throw new InvalidDataException("Backup exceeds 512 MiB or 30,000 entries.");
                        z.CreateEntryFromFile(source,name,level);
                    }
                    Write(z,"Library.json",payload);
                    foreach(var book in books)if(File.Exists(book.CoverFile))AddFile(book.CoverFile,$"Covers/{book.Id}.img",CompressionLevel.NoCompression);
                    if(HasOriginal)foreach(var path in Directory.EnumerateFiles(Mobile,"*.bak"))AddFile(path,"Mobile/"+Path.GetFileName(path),CompressionLevel.Fastest);
                }else ExportMobile(z,copy,preserve);
            }
            // Reopen with the restore parser before replacing even a previous good backup.
            ReadArchive(tmp,[],desktop,true);
            File.Move(tmp,file,true);
        }finally{File.Delete(tmp);}
    }
    static void ExportMobile(ZipArchive output,List<Book> books,bool preserve)
    {
        var cats=new List<JsonObject>();
        var favs=new List<JsonObject>();
        var history=new Dictionary<long,JsonObject>();
        var tracking=new List<JsonObject>();
        var extra=new Dictionary<string,byte[]>();
        var originals=new Dictionary<(long,string),JsonObject>();
        JsonObject? originalIndex=null;
        long now=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if(preserve&&HasOriginal){
            foreach(string file in Directory.EnumerateFiles(Mobile,"*.bak").OrderBy(File.GetLastWriteTimeUtc)){
                using var z=Open(file);
                originalIndex??=Rows(z,"index").FirstOrDefault();
                var groups=Rows(z,"categories").ToDictionary(c=>Num(c,"category_id"),c=>Text(c,"title"));
                foreach(var c in Rows(z,"categories")){
                    if(cats.Any(x=>Text(x,"title")==Text(c,"title")))continue;
                    if(cats.Any(x=>Num(x,"category_id")==Num(c,"category_id")))c["category_id"]=NextCategory();
                    cats.Add(c);
                }
                foreach(var r in Rows(z,"favourites"))originals.TryAdd((Num(r,"manga_id"),groups.GetValueOrDefault(Num(r,"category_id"),"Imported")),r);
                foreach(var h in Rows(z,"history"))history.TryAdd(Num(h,"manga_id"),h);
                tracking.AddRange(Rows(z,"scrobbling"));
                foreach(var e in z.Entries.Where(e=>!string.IsNullOrEmpty(e.Name)&&Name(e) is not ("categories" or "favourites" or "history" or "scrobbling" or "index"))){
                    var data=ReadEntry(e);
                    if(extra.TryGetValue(e.FullName,out var prior)&&!prior.AsSpan().SequenceEqual(data))
                        throw new InvalidDataException("Two Android backups contain different "+e.Name+" sections. Use a desktop backup or export library records only.");
                    extra[e.FullName]=data;
                }
            }
        }
        int NextCategory()=>checked((int)cats.Select(x=>Num(x,"category_id")).DefaultIfEmpty(0).Max()+1);
        var byId=books.ToDictionary(b=>b.Id);
        var meta=originals.Values.GroupBy(x=>Num(x,"manga_id")).ToDictionary(g=>g.Key,g=>g.First());
        var pinned=originals.Values.Where(x=>x["pinned"]?.GetValue<bool>()==true).Select(x=>Num(x,"manga_id")).ToHashSet();
        var local=tracking.Where(x=>Num(x,"scrobbler")==0&&Num(x,"id")==0).GroupBy(x=>Num(x,"manga_id")).ToDictionary(g=>g.Key,g=>g.First());
        foreach(var b in books.Where(b=>b.InLibrary)){
            var old=meta.GetValueOrDefault(b.Id)??history.GetValueOrDefault(b.Id);
            var m=old?["manga"]?.DeepClone().AsObject()??new JsonObject();
            m["id"]=b.Id;m["title"]=b.Title;m["source"]=b.Site==""?"LOCAL":b.Site;
            if(Text(m,"public_url")!=b.Link||m["url"]==null)m["url"]=b.Link;
            m["public_url"]=b.Link;m["cover_url"]=b.Cover;
            if(Text(m,"author")!=b.Artist)m["author"]=b.Artist;
            var oldTags=m["tags"]?.AsArray()??[];
            if(string.Join(", ",oldTags.Select(x=>x!["title"]!.ToString()))!=b.Tags){
                var tags=new JsonArray();
                foreach(var name in b.Tags.Split(',',StringSplitOptions.TrimEntries|StringSplitOptions.RemoveEmptyEntries).Distinct()){
                    var existing=oldTags.FirstOrDefault(x=>x!["title"]?.ToString()==name);
                    tags.Add(existing?.DeepClone()??new JsonObject{["id"]=BitConverter.ToInt64(SHA256.HashData(Json(b.Site+"/"+name))),["title"]=name,["key"]=name,["source"]=b.Site});
                }
                m["tags"]=tags;
            }
            if(history.TryGetValue(b.Id,out var h)&&h["manga"] is JsonObject past&&old?["manga"] is JsonObject prior){
                foreach(var (key,value) in m)
                    if(!JsonNode.DeepEquals(value,prior[key]))past[key]=value?.DeepClone();
            }
            foreach(var name in b.Collections.DefaultIfEmpty("Library").Distinct()){
                var c=cats.FirstOrDefault(x=>Text(x,"title")==name);
                if(c==null){c=new JsonObject{["title"]=name,["category_id"]=NextCategory(),["sort_key"]=cats.Count,["created_at"]=now,["track"]=false};cats.Add(c);}
                var row=originals.GetValueOrDefault((b.Id,name))??new JsonObject{["manga_id"]=b.Id,["created_at"]=b.Added>0?b.Added:now};
                row["category_id"]=Num(c,"category_id");row["manga"]=m.DeepClone();
                if(b.Favorite!=pinned.Contains(b.Id)||!originals.ContainsKey((b.Id,name)))row["pinned"]=b.Favorite;
                favs.Add(row);
            }
            var r=local.GetValueOrDefault(b.Id);
            var tracked=b.Status is not ("" or "Unsorted")||b.Rating>0||b.ReadingChapter>0;
            var start=Date(b.Started);
            var finish=Date(b.Finished);
            if(start!=(b.Started??"")||finish!=(b.Finished??"")||(finish!=""&&string.CompareOrdinal(start,finish)>0))
                throw new InvalidDataException($"Check the reading dates for {b.Title} before exporting to Android.");
            if(r==null&&(tracked||start!=""||finish!="")){
                r=new JsonObject{["scrobbler"]=0,["id"]=0,["manga_id"]=b.Id,["target_id"]=b.Id,["chapter"]=(int)b.ReadingChapter,["comment"]=null,["rating"]=b.Rating/10d,["status"]=null};
                if(!tracked)r["dates_only"]=true;
                tracking.Add(r);
            }
            if(r!=null){
                if(tracked)r.Remove("dates_only");
                if(ReadState(Text(r,"status"))!=b.Status)r["status"]=b.Status=="Unsorted"?null:b.Status.ToLowerInvariant().Replace(' ','_').Replace('-','_');
                if(Math.Round(10*(r["rating"]?.GetValue<double>()??0))!=b.Rating)r["rating"]=b.Rating/10d;
                r["started_at"]=start!="" ? start : null;
                r["finished_at"]=finish!="" ? finish : null;
            }
            if(!history.ContainsKey(b.Id)&&b.Read>0)history[b.Id]=new JsonObject{["manga_id"]=b.Id,["created_at"]=b.Read,["updated_at"]=b.Read,["chapter_id"]=0,["page"]=b.Page,["scroll"]=0,["percent"]=b.Progress,["chapters"]=b.Chapters.Count,["manga"]=m.DeepClone()};
        }
        originalIndex??=new JsonObject {["app_id"]="com.tomeki.reader.debug",["app_version"]=2500};
        originalIndex["created_at"]=now;
        Write(output,"index",Json(new[]{originalIndex}));
        Write(output,"categories",Json(cats));Write(output,"favourites",Json(favs));
        Write(output,"history",Json(history.Values.Where(x=>byId.ContainsKey(Num(x,"manga_id")))));
        Write(output,"scrobbling",Json(tracking.DistinctBy(x=>(Num(x,"scrobbler"),Num(x,"id"),Num(x,"manga_id")))));
        foreach(var (name,data) in extra){
            if(Path.GetFileNameWithoutExtension(name).Equals("settings",StringComparison.OrdinalIgnoreCase)
                &&Settings(JsonNode.Parse(data)) is {} prefs){
                foreach(var b in books.Where(b=>b.InLibrary)){
                    UpdateExistingDate(prefs,"tomeki_started_"+b.Id,b.Started);
                    UpdateExistingDate(prefs,"tomeki_finished_"+b.Id,b.Finished);
                }
                Write(output,name,Json(prefs.Root));
            }else Write(output,name,data);
        }
    }
    static void UpdateExistingDate(JsonObject prefs,string key,string value)
    {
        if(!prefs.ContainsKey(key))return;
        if(Date(value)=="")prefs.Remove(key);
        else prefs[key]=value;
    }
}

