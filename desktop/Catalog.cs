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
    internal static string ReadState(string state)=>state.ToLowerInvariant() switch {
        "reading" or "current" or "watching"=>"Reading","completed"=>"Completed",
        "plan_to_read" or "planned" or "planning"=>"Plan to read","on_hold" or "paused"=>"On hold",
        "dropped"=>"Dropped","re_reading" or "rereading" or "repeating" or "rewatching"=>"Re-reading",_=>"Unsorted"};
    static string? AndroidState(string status)=>status switch {
        "Reading"=>"reading","Completed"=>"completed","Plan to read"=>"plan_to_read",
        "On hold"=>"on_hold","Dropped"=>"dropped","Re-reading"=>"rereading",_=>null};

    // A tracker number does not identify a chapter. A page correction stays in
    // the chapter that Android actually exported, even when the tracker changes.
    // Every save attempt starts with the original metadata, even after a validation error.
    public static Book EditLink(Book initial,string address)
    {
        var book=Copy(initial);
        if(address!=book.Link){
            book.Link=address;
            book.Site=address==""?"PC":new Uri(address).Host;
            book.DerivedLink=false;
            book.AndroidUrl=null;
            book.AndroidPosition=null;
            book.AndroidContentRating=null;
        }
        return book;
    }

    public static void EditProgress(Book book,int? trackedChapter,int? pageNumber)
    {
        if(trackedChapter is <=0 || pageNumber is <=0)
            throw new InvalidDataException("Enter a positive whole number for the chapter or page.");
        if(pageNumber!=null && (book.AndroidPosition is not {ChapterId:not 0} || book.Offline))
            throw new InvalidDataException("Import a reading position from Android before editing its page.");
        if(trackedChapter is int number && book.LastChapter!=number){
            book.LastChapter=number;
            book.HistoryChapter=0;
        }
        if(pageNumber is int page && book.Page!=page-1){
            book.Page=page-1;
            book.Progress=-1; // The new page count is unknown until the chapter is opened.
            book.Read=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            book.AndroidPosition=book.AndroidPosition! with {Scroll=0};
        }
    }

    static string Date(string? value) => DateOnly.TryParseExact(value,"yyyy-MM-dd",CultureInfo.InvariantCulture,DateTimeStyles.None,out _) ? value : "";
    static JsonObject? Settings(JsonNode? root) => root is JsonArray {Count:>0} array ? array[0] as JsonObject : root as JsonObject;
    static List<Book> FromMobile(ZipArchive z,HashSet<long> localTracking)
    {
        var groups=Rows(z,"categories").ToDictionary(c=>Num(c,"category_id"),c=>Text(c,"title"));
        var titles=new Dictionary<long,Book>();
        Book Get(JsonObject entry)
        {
            var id=Num(entry,"manga_id");
            var m=entry["manga"]!.AsObject();
            if(Num(m,"id")!=id)throw new InvalidDataException("Inconsistent manga ID.");
            if(titles.TryGetValue(id,out var found)){
                if(found.Site!=Text(m,"source"))throw new InvalidDataException("Conflicting sources for a manga ID.");
                return found;
            }
            var book=new Book{Id=id,Title=Text(m,"title"),Artist=Text(m,"author"),Site=Text(m,"source"),Link=Text(m,"public_url"),
                AndroidUrl=Text(m,"url"),Cover=Text(m,"cover_url"),Groups=[],Status="Unsorted",Tags=string.Join(", ",(m["tags"]?.AsArray()??[]).Select(t=>t!["title"]!.ToString()))};
            book.AndroidContentRating=Text(m,"content_rating") switch {
                "ADULT" or "SAFE" or "SUGGESTIVE" => Text(m,"content_rating"),
                _ => Text(m,"nsfw") is "true" or "1" ? "ADULT" : null
            };
            titles.Add(id,book);return book;
        }
        foreach(var entry in Rows(z,"favourites")){
            var b=Get(entry);b.InLibrary=true;b.Added=Math.Max(b.Added,Num(entry,"created_at"));
            b.Favorite|=entry["pinned"]?.GetValue<bool>()??false;
            var group=groups.GetValueOrDefault(Num(entry,"category_id"),"Imported");
            if(!b.Groups!.Contains(group))b.Groups.Add(group);
            b.Category=string.Join(", ",b.Groups);
        }
        var seen=new HashSet<long>();
        foreach(var h in Rows(z,"history")){
            var b=Get(h);
            if(!seen.Add(b.Id))throw new InvalidDataException("Duplicate reading history for a manga ID.");
            b.Read=Num(h,"updated_at");b.Page=checked((int)Num(h,"page"));b.Progress=h["percent"]?.GetValue<double>()??-1;
            var chapter=Num(h,"chapter_id");
            if(chapter!=0 && b.Read>0 && b.Page>=0 && (b.Progress==-1 || b.Progress is >=0 and <=1))
                b.AndroidPosition=new AndroidResume(chapter,Num(h,"created_at"),h["scroll"]?.GetValue<double>()??0,checked((int)Num(h,"chapters")));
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
            if(r["dates_only"]?.GetValue<bool>()!=true && b.LastChapter is >=0 and <=int.MaxValue &&
               (b.Status!="Unsorted" || (r["status"]==null && b.LastChapter>0)))
                localTracking.Add(b.Id);
            if(r.ContainsKey("started_at"))b.Started=Date(Text(r,"started_at"));
            if(r.ContainsKey("finished_at"))b.Finished=Date(Text(r,"finished_at"));
        }
        if(titles.Count==0)throw new InvalidDataException("No library or history records in this backup.");
        return titles.Values.ToList();
    }

    public sealed record ProgressChange(Book Local,Book Incoming,bool HasHistory,bool HasTracking)
    {
        public bool IsNewer=>HasHistory && Incoming.Read>Local.Read;
        public string Summary {
            get {
                var parts=new List<string>();
                if(HasHistory){
                    string Position(Book b){
                        if(b.Read<=0)return "no history";
                        string chapter=b.AndroidPosition is {} p?$"chapter ID {p.ChapterId}, ":"";
                        string date=b.Read<=253402300799999L?DateTimeOffset.FromUnixTimeMilliseconds(b.Read).ToLocalTime().ToString("g"):"unknown date";
                        return $"{chapter}page {(long)b.Page+1} ({date})";
                    }
                    var age=IsNewer?"newer":Incoming.Read==Local.Read?"same timestamp":"older";
                    parts.Add($"PC {Position(Local)}\nAndroid {Position(Incoming)} · {age}");
                }
                if(HasTracking){
                    if(Incoming.Status!="Unsorted" && Local.Status!=Incoming.Status)
                        parts.Add($"{Local.Status} → {Incoming.Status}");
                    if(Incoming.LastChapter>0 && Local.LastChapter!=Incoming.LastChapter)
                        parts.Add($"Tracked chapter {Local.LastChapter:0.###} → {Incoming.LastChapter:0.###}");
                }
                return string.Join("\n",parts);
            }
        }
        internal Book Apply()
        {
            var result=Copy(Local);
            if(HasHistory){
                result.AndroidPosition=Incoming.AndroidPosition;
                if(!string.IsNullOrWhiteSpace(Incoming.AndroidUrl))result.AndroidUrl=Incoming.AndroidUrl;
                result.Read=Incoming.Read;
                result.Page=Incoming.Page;
                result.Progress=Incoming.Progress;
                result.HistoryChapter=0; // The previous chapter number may describe a different ID.
            }
            if(HasTracking){
                if(Incoming.Status!="Unsorted")result.Status=Incoming.Status;
                if(Incoming.LastChapter>0 && result.LastChapter!=Incoming.LastChapter){
                    result.LastChapter=Incoming.LastChapter;
                    result.HistoryChapter=0;
                }
            }
            return result;
        }
    }

    static ProgressChange? CompareProgress(Book local,Book incoming,bool tracked,IReadOnlySet<string>? hiddenTypes)
    {
        // A matching URL alone cannot establish that chapter IDs share the same source.
        if(!local.InLibrary || local.Offline || local.ParentId!=null || hiddenTypes?.Contains(local.TypeName)==true ||
            local.Site=="" || local.Site!=incoming.Site || local.Site is "PC" or "LOCAL" ||
            (local.Link!=incoming.Link && !Same(local,incoming)) ||
            (!string.IsNullOrWhiteSpace(local.AndroidUrl) && !string.IsNullOrWhiteSpace(incoming.AndroidUrl) &&
             local.AndroidUrl!=incoming.AndroidUrl) ||
            (string.IsNullOrWhiteSpace(local.Link) && (string.IsNullOrWhiteSpace(local.AndroidUrl)||local.AndroidUrl!=incoming.AndroidUrl)))
            return null;
        bool history=incoming.AndroidPosition!=null && (local.Read!=incoming.Read || local.Page!=incoming.Page ||
            local.Progress!=incoming.Progress || local.AndroidPosition!=incoming.AndroidPosition);
        bool tracking=tracked && ((incoming.Status!="Unsorted" && local.Status!=incoming.Status) ||
            (incoming.LastChapter>0 && local.LastChapter!=incoming.LastChapter));
        return history||tracking ? new(local,incoming,history,tracking) : null;
    }

    public sealed record Batch(List<Book> Next,Dictionary<string,byte[]> Assets,string Message,bool Replace,bool NoChanges=false)
    {
        public IReadOnlyList<ProgressChange> Conflicts {get;init;}=[];
        public Batch ResolveProgress(IEnumerable<long> takeAndroid)
        {
            var selected=takeAndroid.ToHashSet();
            var updates=Conflicts.Where(x=>selected.Contains(x.Local.Id)).ToDictionary(x=>x.Local.Id);
            if(selected.Count!=updates.Count)throw new InvalidDataException("Choose only titles in this preview.");
            if(updates.Count==0)return this with {Conflicts=[]};
            var next=Next.Select(book=>updates.TryGetValue(book.Id,out var change)?change.Apply():book).ToList();
            return new(next,Assets,$"Update reading progress for {updates.Count} titles.",false);
        }
        public void Save(List<Book> current)
        {
            if(NoChanges)return;
            if(File.Exists(Store.Catalog))
                Export(Path.Combine(Store.Root,"Before-import-"+DateTime.Now.ToString("yyyyMMdd-HHmmss-fff")+".tomeki"),current,true,true);
            var changed=new List<(string path,string? previous)>();
            try{
                void SetAside(string path){
                    var saved=path+"."+Guid.NewGuid().ToString("N")+".previous";
                    File.Move(path,saved);
                    changed.Add((path,saved));
                }
                if(Replace){
                    if(HasOriginal)
                        foreach(var old in Directory.EnumerateFiles(Mobile,"*.bak").ToArray())SetAside(old);
                    foreach(var book in Next)
                        if(!Assets.ContainsKey($"Covers/{book.Id}.img") && File.Exists(book.CoverFile))
                            SetAside(book.CoverFile);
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
    public static Batch Read(string file,List<Book> current,bool replace,IReadOnlySet<string>? hiddenTypes=null) =>
        ReadArchive(file,current,replace,false,hiddenTypes);
    // A viewer must not coalesce editions that share a URL, or stage private Android files.
    public static (List<Book> Books,Dictionary<string,byte[]> Covers) View(string file)
    {
        var data=ReadArchive(file,[],false,false,viewOnly:true);
        return (data.Next,data.Assets);
    }
    static Batch ReadArchive(string file,List<Book> current,bool replace,bool verifyOnly,IReadOnlySet<string>? hiddenTypes=null,bool viewOnly=false)
    {
        if(new FileInfo(file).Length>MaxBytes)throw new InvalidDataException("Library backup exceeds 512 MiB.");
        var assets=new Dictionary<string,byte[]>();
        List<Book> incoming;
        bool desktop=false,mobile=false;
        var localTracking=new HashSet<long>();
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
                        if(!verifyOnly && !viewOnly)assets.Add(e.FullName,ReadEntry(e));
                    }
                }
            }else{
                mobile=true;
                incoming=FromMobile(z,localTracking);
                if(!verifyOnly && !viewOnly){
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
        var existing=mobile?current.ToDictionary(b=>b.Id):null;
        var conflicts=new List<ProgressChange>();
        int skipped=0;
        foreach(var b in incoming){
            if(!replace&&!viewOnly&&(ids.Contains(b.Id)||(b.ParentId==null&&Keys(b).Any(links.Contains)))){
                if(existing!=null && existing.TryGetValue(b.Id,out var local) &&
                   CompareProgress(local,b,localTracking.Contains(b.Id),hiddenTypes) is {} change)
                    conflicts.Add(change);
                skipped++;assets.Remove($"Covers/{b.Id}.img");continue;
            }
            if(!ids.Add(b.Id))throw new InvalidDataException("Duplicate ID in backup.");
            if(b.ParentId==null)links.UnionWith(Keys(b));
            next.Add(b);
        }
        if(!replace&&next.Count==current.Count)
            return new(next,[],conflicts.Count>0?"No new titles. Keep your PC progress or choose Android updates below.":
                $"No new records. Skipped {skipped} duplicate or conflicting records. Your library and backup files are unchanged.",false,true){Conflicts=conflicts};
        string msg=replace?$"Restore {next.Count(b=>b.InLibrary)} titles in place of the current library?":
            conflicts.Count>0?$"Add {next.Count-current.Count} records. Keep existing progress unless selected below.":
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
        return new(next,assets,msg+"\n\nA local recovery copy will be saved before changes.",replace){Conflicts=conflicts};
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
    public static bool MatchesFormat(string file,bool desktop,int filterIndex)
    {
        var expected=desktop?".tomeki":filterIndex==1?".bak":".json";
        return Path.GetExtension(file).Equals(expected,StringComparison.OrdinalIgnoreCase);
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
            if(m["source"]!=null && Text(m,"source")!=b.Site){
                m.Remove("content_rating");
                m.Remove("nsfw");
            }
            m["id"]=b.Id;m["title"]=b.Title;m["source"]=b.Site==""?"LOCAL":b.Site;
            if(!string.IsNullOrEmpty(b.AndroidUrl))m["url"]=b.AndroidUrl;
            else if(Text(m,"public_url")!=b.Link||m["url"]==null)m["url"]=b.Link;
            m["public_url"]=b.Link;m["cover_url"]=b.Cover;
            if(Text(m,"author")!=b.Artist)m["author"]=b.Artist;
            if(b.AndroidContentRating is "ADULT" or "SAFE" or "SUGGESTIVE" && m["content_rating"]==null){
                m["content_rating"]=b.AndroidContentRating;
                m["nsfw"]??=b.AndroidContentRating=="ADULT";
            }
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
                // Replacing a source link cannot make the old chapter ID valid on the new source.
                if(Text(past,"source")!=b.Site || (Text(past,"public_url")!=b.Link && b.AndroidPosition==null))
                    history.Remove(b.Id);
                foreach(var (key,value) in m)
                    if(!JsonNode.DeepEquals(value,prior[key]))past[key]=value?.DeepClone();
            }
            var memberships=b.Collections.DefaultIfEmpty("Library").Distinct().ToList();
            bool retainedPin=b.Favorite && memberships.Any(name=>originals.GetValueOrDefault((b.Id,name))?["pinned"]?.GetValue<bool>()==true);
            foreach(var name in memberships){
                var c=cats.FirstOrDefault(x=>Text(x,"title")==name);
                if(c==null){c=new JsonObject{["title"]=name,["category_id"]=NextCategory(),["sort_key"]=cats.Count,["created_at"]=now,["track"]=false};cats.Add(c);}
                var row=originals.GetValueOrDefault((b.Id,name))??new JsonObject{["manga_id"]=b.Id,["created_at"]=b.Added>0?b.Added:now};
                row["category_id"]=Num(c,"category_id");row["manga"]=m.DeepClone();
                if(b.Favorite!=pinned.Contains(b.Id)||!originals.ContainsKey((b.Id,name)))row["pinned"]=b.Favorite;
                if(b.Favorite && !retainedPin && name==memberships[0])row["pinned"]=true;
                favs.Add(row);
            }
            var r=local.GetValueOrDefault(b.Id);
            var tracked=b.Status is not ("" or "Unsorted")||b.Rating>0||b.ReadingChapter>0;
            var start=Date(b.Started);
            var finish=Date(b.Finished);
            if(start!=(b.Started??"")||finish!=(b.Finished??"")||(finish!=""&&string.CompareOrdinal(start,finish)>0))
                throw new InvalidDataException($"Check the reading dates for {b.Title} before exporting to Android.");
            if(r==null&&(tracked||start!=""||finish!="")){
                r=new JsonObject{["scrobbler"]=0,["id"]=0,["manga_id"]=b.Id,["target_id"]=b.Id,["chapter"]=0,["comment"]=null,["rating"]=b.Rating/10d,["status"]=null};
                if(!tracked)r["dates_only"]=true;
                tracking.Add(r);
            }
            if(r!=null){
                if(tracked)r.Remove("dates_only");
                // Preserve unknown statuses unless the user chose a known replacement.
                if(AndroidState(b.Status) is {} state)r["status"]=state;
                else if(ReadState(Text(r,"status"))!="Unsorted")r["status"]=null;
                if(b.LastChapter is >0 and <=int.MaxValue && Math.Truncate(b.LastChapter)==b.LastChapter)
                    r["chapter"]=(int)b.LastChapter;
                if(Math.Round(10*(r["rating"]?.GetValue<double>()??0))!=b.Rating)r["rating"]=b.Rating/10d;
                r["started_at"]=start!="" ? start : null;
                r["finished_at"]=finish!="" ? finish : null;
            }
            // Page indices and display chapter numbers cannot stand in for Android chapter IDs.
            if(!b.Offline && b.AndroidPosition is {ChapterId:not 0} position && b.Read>0){
                var row=history.GetValueOrDefault(b.Id)??new JsonObject();
                row["manga_id"]=b.Id;row["created_at"]=position.CreatedAt;row["updated_at"]=b.Read;
                row["chapter_id"]=position.ChapterId;row["page"]=b.Page;row["scroll"]=position.Scroll;
                row["percent"]=b.Progress;row["chapters"]=position.Chapters;
                row["manga"]??=m.DeepClone();
                history[b.Id]=row;
            }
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

