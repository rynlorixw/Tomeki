global using System.IO;
#if WINDOWS
global using System.Windows;
global using System.Windows.Media;
global using System.Windows.Media.Imaging;
#endif
using System.Formats.Tar;
using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Xml.Linq;
using Microsoft.Data.Sqlite;

namespace Tomeki;

public sealed record Chapter(string Label, string Url);
public sealed record AndroidResume(long ChapterId, long CreatedAt, double Scroll, int Chapters);

public sealed class Book : System.ComponentModel.INotifyPropertyChanged
{
    public event System.ComponentModel.PropertyChangedEventHandler? PropertyChanged;
    public bool Favorite { get;set; }
    public string Tags { get;set; } = "";
    public List<string>? Groups { get;set; }
    [JsonIgnore] public IEnumerable<string> Collections => Groups ?? Category.Split(',', StringSplitOptions.TrimEntries|StringSplitOptions.RemoveEmptyEntries).ToList();
    [JsonExtensionData] public Dictionary<string,JsonElement>? Extra {get;set;}
    [JsonIgnore] public string Star => Favorite ? "★" : "☆";
    [JsonIgnore] public string StarAction => Favorite ? $"Remove {Title} from favorites" : $"Add {Title} to favorites";
    [JsonIgnore] public string OpenAction => Offline && Site=="PC" ? $"Read {Title}" : string.IsNullOrWhiteSpace(Link) ? $"Add a link for {Title}" : $"Open {Title} in browser";
    [JsonIgnore] public string OpenHint => Offline && Site=="PC" ? $"Read {Title} · {Pages} pages" : $"{Title}\n{(string.IsNullOrWhiteSpace(Link)?"Add a link":Link)}\nF2 · Edit details";
    [JsonIgnore] public string ShortSource => Source switch
    {
        "comic.naver.com" or "m.comic.naver.com" => "NAVER",
        var host when host.StartsWith("www.",StringComparison.OrdinalIgnoreCase) => host[4..],
        var name => name
    };
    public void SetReadingState(bool favorite,string status)
    {
        Favorite=favorite;Status=status;
        PropertyChanged?.Invoke(this,new(string.Empty));
    }
    [JsonIgnore] public string Subtitle => Source + "   ·   " + Status;
    bool picked;
    [JsonIgnore] public bool Picked
    {
        get=>picked;
        set { picked=value; PropertyChanged?.Invoke(this,new(nameof(Picked))); }
    }
    public long? ParentId {get;set;}
    public string? SavedChapter {get;set;}
    public string? Kind {get;set;}
    public double Latest {get;set;}
    public string? MoeId {get;set;}
    public string? MoeSlug {get;set;}
    public bool DerivedLink {get;set;}
    public int? MoeFolder {get;set;}
    public string? Note {get;set;}
    [JsonIgnore(Condition=JsonIgnoreCondition.WhenWritingNull)]
    public string? AndroidContentRating {get;set;}
    [JsonIgnore] public string TypeName => ResolveType(Preferences.Android.GetValueOrDefault(Id));
    internal string ResolveType(string? cached)
    {
        if (!string.IsNullOrWhiteSpace(Kind)) return Kind;
        if (!string.IsNullOrWhiteSpace(cached) && cached!="Other comics") return cached;
        return SuggestedType(Site,Link,Tags,AndroidContentRating) ?? "Other comics";
    }

    // Imported titles can lack format tags. Only use exact source IDs or the actual URL host.
    internal static string? SuggestedType(string site,string link,string tags,string? rating=null)
    {
        string host="";
        if (Uri.TryCreate(link,UriKind.Absolute,out var uri) && uri.Scheme is "https" or "http" && uri.UserInfo=="")
            host=uri.Host.ToLowerInvariant();
        if (host.StartsWith("www.",StringComparison.Ordinal)) host=host[4..];
        bool adultSource=site is "ny_toontop_io_en" or "ky_revivalscans_com_en" or "mh_toongod_org_en"
            || host is "toontop.io" or "revivalscans.com" or "toongod.org";
        bool manhwa=adultSource || site=="mh_toonily_com_en" || host=="toonily.com";
        bool adult=rating=="ADULT" || (rating==null && adultSource);
        var labels=tags.Split(',',StringSplitOptions.TrimEntries|StringSplitOptions.RemoveEmptyEntries);
        bool Has(string name)=>labels.Contains(name,StringComparer.OrdinalIgnoreCase);
        if (Has("Doujinshi")) return "Doujinshi";
        if (Has("Adult manhwa")) return "Adult manhwa";
        if (Has("Manhua")) return "Manhua";
        if (Has("Manhwa")) return adult ? "Adult manhwa" : "Manhwa";
        if (Has("Manga")) return "Manga";
        if (Has("Webtoon")) return adult ? "Adult manhwa" : "Manhwa";
        if (Has("Other")) return "Other comics";
        return manhwa ? (adult ? "Adult manhwa" : "Manhwa") : null;
    }
    [JsonIgnore] public string SiteTint => new[]{"#704550","#40597C","#365F5B","#584988","#8C4D3D"}[Source.Sum(c=>(int)c)%5];
    public long Id { get; set; }
    public string Title { get; set; } = "";
    public string Artist { get; set; } = "";
    public string Site { get; set; } = "";
    public string Link { get; set; } = "";
    public string Cover { get; set; } = "";
    public string Category { get; set; } = "";
    public string Status { get; set; } = "";
    public string Started { get; set; } = "";
    public string Finished { get; set; } = "";
    public int Rating { get; set; }
    public long Added { get; set; }
    public long Read { get; set; }
    public AndroidResume? AndroidPosition { get; set; }
    public string? AndroidUrl { get; set; }
    public int Page { get; set; }
    public double Progress { get; set; }
    public int Pages { get; set; }
    public int Updates { get; set; }
    public double LastChapter { get; set; }
    public double HistoryChapter { get; set; }
    public List<Chapter> Chapters { get; set; } = [];
    public bool InLibrary { get; set; }
    [JsonIgnore] public bool Offline => Pages > 0;
    [JsonIgnore] public string Archive => Path.Combine(Store.BooksDir, Id + ".cbz");
    [JsonIgnore] public string CoverFile => Path.Combine(Store.CoversDir, Id + ".img");
    [JsonIgnore] public string Source => Site switch
    {
        "ny_nhentai_net_all" => "NHentai",
        "brand_mangafire" => "MangaFire",
        "em_toonkotsu_com_en" => "Toonkotsu",
        "em_mangadot_net_en" => "Mangadot",
        "mh_toonily_com_en" => "Toonily",
        "mh_toongod_org_en" => "ToonGod",
        "PC" => "On this PC",
        _ when MoeId!=null => Site,
        _ => Uri.TryCreate(Link, UriKind.Absolute, out var u) ? u.Host : Site
    };
    [JsonIgnore] public string Badge => Offline ? "Downloaded" : Source;
    [JsonIgnore] public string Initial => Title.Trim().Length > 0 ? System.Globalization.StringInfo.GetNextTextElement(Title.Trim()).ToUpperInvariant() : "T";
    [JsonIgnore] public string Tint => new[] { "#853B37","#21566A","#483854","#836135","#475C59","#2E465E","#664550","#48447A","#306266","#90514A" }[(int)((ulong)Id % 10)];
    [JsonIgnore] public double ReadingChapter => HistoryChapter>0 ? HistoryChapter : LastChapter;
    // Do not infer a reading position from the default "Ch. 1" caption.
    [JsonIgnore] public double ReadingFraction =>
        Status is "Reading" or "Re-reading" && !Offline && ReadingChapter>0 && Latest>=ReadingChapter
            ? ReadingChapter/Latest : 0;
    [JsonIgnore] public string LatestLabel => Latest>0 ? $"Ch. {Latest:0.###}" :
        Chapters.Count>0 && Site!="ny_nhentai_net_all" ? Chapters[0].Label : "";
    [JsonIgnore] public bool Unread
    {
        get
        {
            if(Updates>0 || Latest>ReadingChapter) return true;
            if(Status=="Completed") return false;
            if(ReadingChapter>0 && Latest>0) return false;
            if(ReadingChapter>0 && LatestLabel.StartsWith("Ch. ") &&
               double.TryParse(LatestLabel[4..],System.Globalization.NumberStyles.AllowDecimalPoint,
                   System.Globalization.CultureInfo.InvariantCulture,out var latest)) return latest>ReadingChapter;
            return MoeId!=null ? ReadingChapter==0 && Read==0 : Read==0 || Progress<0.999;
        }
    }
    [JsonIgnore] public string Caption
    {
        get
        {
            if(Offline) return Read>0 ? $"Page {Page+1} of {Pages}" : $"{Pages} pages";
            if(Site!="ny_nhentai_net_all")
            {
                var label=LatestLabel;
                var end=label.StartsWith("Ch. ") ? label[4..] : "";
                var current=ReadingChapter>0 ? ReadingChapter.ToString("0.###") :
                    Status=="Completed" ? end : "1";
                if(end!="")return $"Ch. {current}/{end}";
                if(ReadingChapter>0)return $"Ch. {current}";
                if(Read==0 && Status!="Completed")return "Ch. 1/?";
            }
            return Read>0 ? $"Page {Page+1}" : Status=="" ? Source : Status;
        }
    }
    [JsonIgnore] public long Recent => Math.Max(Read, Added);
}

internal static class Store
{
    public static string Root = Path.Combine(AppContext.BaseDirectory, "Data");
    public static string BooksDir => Path.Combine(Root, "Books");
    public static string CoversDir => Path.Combine(Root, "Covers");
    public static string Catalog => Path.Combine(Root, "Library.json");
    public static void Prepare()
    {
        Directory.CreateDirectory(BooksDir);
        Directory.CreateDirectory(CoversDir);
    }
    public static List<Book> Load() => !File.Exists(Catalog) ? [] :
        JsonSerializer.Deserialize<List<Book>>(File.ReadAllBytes(Catalog)) ?? throw new InvalidDataException("Empty library.");
    public static void Save(List<Book> books)
    {
        string tmp = Catalog + ".new";
        using (var s = File.Create(tmp)) { JsonSerializer.Serialize(s, books); s.Flush(true); }
        if (File.Exists(Catalog)) File.Replace(tmp, Catalog, Catalog + ".previous");
        else File.Move(tmp, Catalog);
    }
    public static void SaveCover(Book book, byte[] bytes)
    {
        var tmp = book.CoverFile + "." + Guid.NewGuid().ToString("N");
        try { File.WriteAllBytes(tmp, bytes); File.Move(tmp, book.CoverFile, true); }
        finally { File.Delete(tmp); }
    }
    public static readonly string[] Statuses = ["Unsorted","Reading","Plan to read","Completed","On hold","Re-reading","Dropped"];
    public static string Import(string folder)
    {
        if (File.Exists(Catalog)) throw new IOException("A library already exists. Import into a new data folder to avoid overwriting progress.");
        var dir = new[] { "post","pre","" }.Select(n => Path.Combine(folder,n))
            .First(p => File.Exists(Path.Combine(p,"databases","kotatsu-db")));
        var temp = Directory.CreateTempSubdirectory("Tomeki-");
        List<Book> books;
        try
        {
            foreach (string suffix in new[] { "", "-wal" })
            {
                string file = Path.Combine(dir,"databases","kotatsu-db"+suffix);
                if (File.Exists(file)) File.Copy(file, Path.Combine(temp.FullName,"snapshot"+suffix));
            }
            using var db = new SqliteConnection(new SqliteConnectionStringBuilder {
                DataSource = Path.Combine(temp.FullName,"snapshot"), Pooling=false, Mode=SqliteOpenMode.ReadOnly }.ToString());
            db.Open();
            using var cmd = db.CreateCommand();
            cmd.CommandText = "pragma integrity_check";
            if (cmd.ExecuteScalar()?.ToString() != "ok") throw new InvalidDataException("The library backup failed its integrity check.");
            var dates = new Dictionary<string,string>();
            foreach (var file in Directory.EnumerateFiles(Path.Combine(dir,"shared_prefs"),"*_preferences.xml"))
            foreach (var e in XDocument.Load(file).Descendants("string"))
            {
                string? key = (string?)e.Attribute("name");
                if (key != null && (key.StartsWith("tomeki_started_") || key.StartsWith("tomeki_finished_"))) dates[key] = e.Value;
            }
            cmd.CommandText = """
                WITH shelf AS (
                  SELECT f.manga_id,max(f.created_at) added,group_concat(distinct c.title) categories
                  FROM favourites f LEFT JOIN favourite_categories c ON c.category_id=f.category_id AND c.deleted_at=0
                  WHERE f.deleted_at=0 GROUP BY f.manga_id
                )
                SELECT m.manga_id,coalesce(nullif(p.title_override,''),m.title),m.author,m.source,m.public_url,
                  coalesce(nullif(p.cover_override,''),nullif(m.cover_url,''),m.large_cover_url),
                  s.added,s.categories,h.updated_at,h.page,h.percent,r.status,r.rating,t.chapters_new,r.chapter,hc.number,
                  h.chapter_id,h.created_at,h.scroll,h.chapters,m.url
                FROM manga m LEFT JOIN shelf s USING(manga_id)
                LEFT JOIN history h ON h.manga_id=m.manga_id AND h.deleted_at=0
                LEFT JOIN chapters hc ON hc.manga_id=h.manga_id AND hc.chapter_id=h.chapter_id
                LEFT JOIN scrobblings r ON r.manga_id=m.manga_id AND r.scrobbler=0
                LEFT JOIN preferences p ON p.manga_id=m.manga_id
                LEFT JOIN tracks t ON t.manga_id=m.manga_id
                WHERE s.manga_id IS NOT NULL OR h.manga_id IS NOT NULL
                """;
            books = [];
            using (var r = cmd.ExecuteReader())
            {
                while (r.Read())
                {
                    string S(int n) => r.IsDBNull(n) ? "" : r.GetString(n);
                    long L(int n) => r.IsDBNull(n) ? 0 : r.GetInt64(n);
                    double D(int n) => r.IsDBNull(n) ? 0 : r.GetDouble(n);
                    long id = L(0);
                    var b = new Book { Id=id, Title=S(1), Artist=S(2), Site=S(3), Link=S(4), Cover=S(5),
                        Added=L(6), InLibrary=!r.IsDBNull(6), Category=S(7), Read=L(8), Page=Math.Max(0,(int)L(9)),
                        Progress=D(10), Status=Tomeki.Catalog.ReadState(S(11)), Rating=(int)Math.Round(10*D(12)), Updates=(int)L(13),
                        AndroidPosition=L(16)==0?null:new AndroidResume(L(16),L(17),D(18),checked((int)L(19))), AndroidUrl=S(20),
                        LastChapter=D(14), HistoryChapter=D(15), Started=dates.GetValueOrDefault("tomeki_started_"+id,""),
                        Finished=dates.GetValueOrDefault("tomeki_finished_"+id,"") };
                    if (b.Cover.StartsWith("data:image/") && b.Cover.Contains(";base64,"))
                    {
                        SaveCover(b, Convert.FromBase64String(b.Cover[(b.Cover.IndexOf(',')+1)..]));
                        b.Cover="";
                    }
                    books.Add(b);
                }
            }
            var map = books.ToDictionary(b=>b.Id);
            cmd.CommandText = "select manga_id,name,number,url from chapters order by manga_id, [index] desc";
            using var chapters = cmd.ExecuteReader();
            while (chapters.Read())
            {
                if (!map.TryGetValue(chapters.GetInt64(0),out var b)) continue;
                double n = chapters.IsDBNull(2) ? 0 : chapters.GetDouble(2);
                string text = n>0 ? $"Ch. {n:0.###}" : chapters[1].ToString() ?? "Chapter";
                var href = chapters[3].ToString() ?? "";
                if (Uri.TryCreate(b.Link,UriKind.Absolute,out var baseUri) && Uri.TryCreate(baseUri,href,out var link) &&
                    link.Host == baseUri.Host && link.Scheme is "http" or "https")
                    b.Chapters.Add(new Chapter(text,link.AbsoluteUri));
            }
        }
        finally { temp.Delete(true); }
        var tar = Path.Combine(folder,"downloads.tar");
        if (File.Exists(tar))
        {
            var hashes = JsonSerializer.Deserialize<Dictionary<string,string>>(File.ReadAllText(Path.Combine(folder,"downloads.json")))!.Values.ToHashSet();
            using var stream = File.OpenRead(tar);
            using var reader = new TarReader(stream);
            while (reader.GetNextEntry() is { } entry)
            {
                if (entry.DataStream == null || !entry.Name.EndsWith(".cbz",StringComparison.OrdinalIgnoreCase)) continue;
                string tmp = Path.Combine(BooksDir, "incoming.tmp");
                try
                {
                    using (var output = File.Create(tmp)) entry.DataStream.CopyTo(output);
                    using (var input = File.OpenRead(tmp))
                    {
                        var key = Convert.ToHexStringLower(SHA256.HashData(input));
                        if (!hashes.Remove(key)) throw new InvalidDataException("Unexpected download checksum.");
                    }
                    long id;
                    using (var zip = ZipFile.OpenRead(tmp))
                    using (var index = JsonDocument.Parse(Archive.Read(zip.GetEntry("index.json")!)))
                        id = index.RootElement.GetProperty("id").GetInt64();
                    var book = books.SingleOrDefault(b=>b.Id==id) ?? throw new InvalidDataException("A download did not match this library.");
                    if (book.Offline) throw new InvalidDataException("Duplicate downloaded book.");
                    Archive.Index(book,tmp);
                    File.Move(tmp,book.Archive,true);
                }
                finally { File.Delete(tmp); }
            }
            if (hashes.Count != 0) throw new InvalidDataException("Incomplete download backup.");
        }
        if (books.Count == 0) throw new InvalidDataException("Nothing to import.");
        Save(books);
        return Summary(books);
    }
    public static string Summary(List<Book> books) =>
        $"Library {books.Count(x=>x.InLibrary)}, history {books.Count(x=>x.Read>0)}, downloads {books.Count(x=>x.Offline)}, pages {books.Sum(x=>x.Pages)}, local covers {books.Count(x=>File.Exists(x.CoverFile))}, rated {books.Count(x=>x.Rating>0)}, dates {books.Count(x=>x.Started!="" || x.Finished!="")}";
}

internal sealed class Archive : IDisposable
{
    readonly ZipArchive zip;
    readonly List<ZipArchiveEntry> pages;
    public int Count => pages.Count;
    public static byte[] Read(ZipArchiveEntry entry)
    {
        if (entry.Length > 96*1024*1024) throw new InvalidDataException("Page exceeds the size limit.");
        using var bytes = new MemoryStream((int)entry.Length);
        using var input = entry.Open();
        input.CopyTo(bytes);
        return bytes.ToArray();
    }
    public Archive(string file)
    {
        zip = ZipFile.OpenRead(file);
        try
        {
            var images = zip.Entries.Where(e=> e.Name.Length>0 && !e.FullName.StartsWith("__MACOSX/") &&
                Path.GetExtension(e.Name).ToLowerInvariant() is ".jpg" or ".jpeg" or ".png" or ".webp" or ".bmp" or ".gif" or ".avif")
                .OrderBy(e=>System.Text.RegularExpressions.Regex.Replace(e.FullName, "[0-9]+",
                    m=>m.Value.PadLeft(20,'0')), StringComparer.OrdinalIgnoreCase).ToList();
            var meta = zip.GetEntry("index.json");
            if (meta!=null)
            {
                using var json = JsonDocument.Parse(Read(meta));
                if (json.RootElement.TryGetProperty("cover_entry",out var c) && c.ValueKind==JsonValueKind.String)
                    Cover = images.FirstOrDefault(x=>x.FullName==c.GetString());
            }
            pages = images.Where(x=>x!=Cover || images.Count==1).ToList();
            if (Count==0) throw new InvalidDataException("No readable images were found.");
        }
        catch { zip.Dispose(); throw; }
    }
    public ZipArchiveEntry? Cover { get; }
    public byte[] Page(int index) => Read(pages[index]);
    public static void Index(Book b,string file)
    {
        using var a = new Archive(file);
        b.Pages = a.Count;
        if (!File.Exists(b.CoverFile)) Store.SaveCover(b,a.Cover==null?a.Page(0):Read(a.Cover));
    }
    public void Dispose() => zip.Dispose();
}


