using System.IO.Compression;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Security.Cryptography;
using System.Text.RegularExpressions;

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
    static byte[] ReadEntry(ZipArchiveEntry e)
    {
        if(e.Length>128*1024*1024)throw new InvalidDataException("Backup section too large.");
        var bytes=new byte[(int)e.Length];
        using var stream=e.Open();stream.ReadExactly(bytes);
        if(stream.ReadByte()!=-1)throw new InvalidDataException("Incorrect entry size.");
        return bytes;
    }
    static ZipArchive Open(byte[] bytes)
    {
        var z=new ZipArchive(new MemoryStream(bytes),ZipArchiveMode.Read);
        if(z.Entries.Count>30000||z.Entries.Sum(e=>e.Length)>512L*1024*1024){z.Dispose();throw new InvalidDataException("Backup exceeds size limit.");}
        return z;
    }
    static void Write(ZipArchive z,string name,byte[] bytes)
    {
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
        foreach(var r in Rows(z,"scrobbling")){
            if(Num(r,"scrobbler")!=0||!titles.TryGetValue(Num(r,"manga_id"),out var b))continue;
            b.Status=ReadState(Text(r,"status"));b.LastChapter=Num(r,"chapter");b.Rating=(int)Math.Round(10*(r["rating"]?.GetValue<double>()??0));
        }
        if(titles.Count==0)throw new InvalidDataException("No library or history records in this backup.");
        return titles.Values.ToList();
    }

    public sealed record Batch(List<Book> Next,Dictionary<string,byte[]> Assets,string Message,bool Replace)
    {
        public void Save(List<Book> current)
        {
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
    public static Batch Read(string file,List<Book> current,bool replace)
    {
        if(new FileInfo(file).Length>512L*1024*1024)throw new InvalidDataException("Library backup exceeds 512 MiB.");
        var bytes=File.ReadAllBytes(file);
        var assets=new Dictionary<string,byte[]>();
        List<Book> incoming;
        bool desktop=false;
        if(Path.GetExtension(file).Equals(".json",StringComparison.OrdinalIgnoreCase)){
            incoming=JsonSerializer.Deserialize<List<Book>>(bytes)??throw new InvalidDataException();
        }else{
            using var z=Open(bytes);
            if(z.GetEntry("Library.json") is {} catalog){
                desktop=true;
                incoming=JsonSerializer.Deserialize<List<Book>>(ReadEntry(catalog))??throw new InvalidDataException();
                foreach(var e in z.Entries){
                    if(Regex.IsMatch(e.FullName,@"^Covers/-?\d+\.img\z")){
                        var image=ReadEntry(e);
                        if(!long.TryParse(Path.GetFileNameWithoutExtension(e.Name),out var coverId)||!incoming.Any(x=>x.Id==coverId))
                            throw new InvalidDataException("Orphaned cover.");
                        assets.Add(e.FullName,image);
                    }
                    if(Regex.IsMatch(e.FullName,@"^Mobile/[A-F0-9]{64}\.bak\z")){
                        var data=ReadEntry(e);
                        if(Hash(data)!=Path.GetFileNameWithoutExtension(e.Name))throw new InvalidDataException("Damaged Android section.");
                        assets.Add(e.FullName,data);
                    }
                }
            }else{
                incoming=FromMobile(z);
                assets["Mobile/"+Hash(bytes)+".bak"]=bytes;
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
        string msg=replace?$"Restore {next.Count(b=>b.InLibrary)} titles in place of the current library?":
            $"Add {next.Count-current.Count} records? {skipped} duplicate or conflicting records will be skipped. Existing progress stays unchanged.";
        
        return new(next,assets,msg+"\n\nA local recovery copy will be saved before changes.",replace);
    }
    public static void Export(string file,List<Book> books,bool desktop,bool preserve)
    {
        var relative=Path.GetRelativePath(Store.Root,file);
        if(!Path.IsPathRooted(relative)&&!relative.StartsWith(".."+Path.DirectorySeparatorChar)&&!relative.StartsWith("Before-import-",StringComparison.Ordinal))
            throw new IOException("Save backups outside the active Data folder.");
        var tmp=file+"."+Guid.NewGuid().ToString("N");
        try{
            var copy=books.Select(b=>{var x=Copy(b);x.Kind=b.TypeName;return x;}).ToList();
            if(!desktop&&file.EndsWith(".json",StringComparison.OrdinalIgnoreCase))File.WriteAllBytes(tmp,Json(copy));
            else using(var z=ZipFile.Open(tmp,ZipArchiveMode.Create)){
                if(desktop){
                    Write(z,"Library.json",Json(copy));
                    foreach(var book in books)if(File.Exists(book.CoverFile))z.CreateEntryFromFile(book.CoverFile,$"Covers/{book.Id}.img",CompressionLevel.NoCompression);
                    if(HasOriginal)foreach(var path in Directory.EnumerateFiles(Mobile,"*.bak"))z.CreateEntryFromFile(path,"Mobile/"+Path.GetFileName(path));
                }else ExportMobile(z,copy,preserve);
            }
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
                using var z=Open(File.ReadAllBytes(file));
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
        var local=tracking.Where(x=>Num(x,"scrobbler")==0).GroupBy(x=>Num(x,"manga_id")).ToDictionary(g=>g.Key,g=>g.First());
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
            if(r==null&&(b.Status!="Unsorted"||b.Rating>0||b.ReadingChapter>0)){
                r=new JsonObject{["scrobbler"]=0,["id"]=0,["manga_id"]=b.Id,["target_id"]=b.Id,["chapter"]=(int)b.ReadingChapter,["comment"]=null,["rating"]=b.Rating/10d,["status"]=null};
                tracking.Add(r);
            }
            if(r!=null){
                if(ReadState(Text(r,"status"))!=b.Status)r["status"]=b.Status=="Unsorted"?null:b.Status.ToLowerInvariant().Replace(' ','_').Replace('-','_');
                if(Math.Round(10*(r["rating"]?.GetValue<double>()??0))!=b.Rating)r["rating"]=b.Rating/10d;
            }
            if(!history.ContainsKey(b.Id)&&b.Read>0)history[b.Id]=new JsonObject{["manga_id"]=b.Id,["created_at"]=b.Read,["updated_at"]=b.Read,["chapter_id"]=0,["page"]=b.Page,["scroll"]=0,["percent"]=b.Progress,["chapters"]=b.Chapters.Count,["manga"]=m.DeepClone()};
        }
        originalIndex??=new JsonObject {["app_id"]="com.tomeki.reader.debug",["app_version"]=2500};
        originalIndex["created_at"]=now;
        Write(output,"index",Json(new[]{originalIndex}));
        Write(output,"categories",Json(cats));Write(output,"favourites",Json(favs));
        Write(output,"history",Json(history.Values.Where(x=>byId.ContainsKey(Num(x,"manga_id")))));
        Write(output,"scrobbling",Json(tracking.DistinctBy(x=>(Num(x,"scrobbler"),Num(x,"id"),Num(x,"manga_id")))));
        foreach(var (name,data) in extra)Write(output,name,data);
    }
}

