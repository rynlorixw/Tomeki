using System.Diagnostics;
using System.IO.Compression;
using System.Text.Json;
using Microsoft.Data.Sqlite;
using Tomeki;

var root = Directory.CreateTempSubdirectory("tomeki-checks-");
try {
    Store.Root = Path.Combine(root.FullName,"Data");
    Store.Prepare();
    File.WriteAllText(Path.Combine(Store.Root,"test-only"),"");
    ArchiveChecks.VerifyArchives(root.FullName, Check);
    var gate=new CoverCooldown();
    var now=DateTimeOffset.UtcNow;
    gate.Record("a.example",new System.Net.Http.Headers.RetryConditionHeaderValue(TimeSpan.FromSeconds(90)),0,now);
    gate.Record("a.example",null,1000,now);
    Check(gate.Blocked("A.example",89999) && !gate.Blocked("a.example",90000) && !gate.Blocked("b.example",5),
        "Respect longest cover retry interval across books on the same host");
    gate.Record("b.example",new System.Net.Http.Headers.RetryConditionHeaderValue(now.AddSeconds(12)),100,now);
    gate.Record("c.example",null,100,now);
    Check(gate.Blocked("b.example",12099) && !gate.Blocked("b.example",12100) &&
        gate.Blocked("c.example",60099) && !gate.Blocked("c.example",60100),"HTTP date and fallback cover waits");
    ShelfTypes();
    RoundTrip();
    ComicTests();
    foreach (var count in new[] {1000,5000}) Benchmark(count);
} finally {
    root.Delete(true);
}

void Check(bool ok, string what)
{
    if (!ok) throw new InvalidDataException(what);
    Console.WriteLine("PASS " + what);
}

void ShelfTypes()
{
    const string adult="Adult manhwa", other="Other comics";
    var existing=new Book{Id=910,Site="ny_toontop_io_en",Tags="Drama, Mature",Page=7,Read=100};
    var before=JsonSerializer.Serialize(existing);
    Preferences.Android[existing.Id]=other;
    Check(existing.TypeName==adult && ShelfQuery.Filter([existing],kind:other).Count()==0 &&
        JsonSerializer.Serialize(existing)==before,"Correct stale generic cache without editing existing data");
    Preferences.Android[existing.Id]="Manhua";
    Check(existing.TypeName=="Manhua","Preserve specific cached types");
    Preferences.Android.Remove(existing.Id);
    existing.Kind=other;
    Check(existing.TypeName==other && Catalog.Copy(existing).TypeName==other,"Preserve deliberately chosen Other comics");
    Check(Book.SuggestedType("","https://www.revivalscans.com/series/1","")==adult &&
        Book.SuggestedType("","https://TOONTOP.io/titles/2","")==adult,"Suggest the type for both desktop URL forms");
    Check(Book.SuggestedType("","https://toontop.io.example.org/","")==null &&
        Book.SuggestedType("","https://user@toontop.io/","")==null &&
        Book.SuggestedType("","https://example.org/?url=revivalscans.com","")==null,"Ignore lookalike URLs");
    Check(Book.SuggestedType("ny_toontop_io_en","","Drama, MANHUA","ADULT")=="Manhua" &&
        Book.SuggestedType("ky_revivalscans_com_en","","Doujinshi","ADULT")=="Doujinshi",
        "Explicit format tags take precedence over source defaults");

    string input=Path.Combine(root.FullName,"types.bak");
    using(var zip=ZipFile.Open(input,ZipArchiveMode.Create)){
        object Row(long id,string source,string? rating,bool nsfw,params string[] tags)=>
            new {manga_id=id,category_id=1,manga=new {id,title="Sample "+id,source,public_url="https://example.org/"+id,
                content_rating=rating,nsfw,tags=tags.Select(title=>new {title})}};
        using var entry=zip.CreateEntry("favourites").Open();
        JsonSerializer.Serialize(entry,new[]{
            Row(911,"ny_toontop_io_en","ADULT",true,"Drama","Mature"),
            Row(912,"ky_revivalscans_com_en",null,true),
            Row(913,"unknown",null,true,"Webtoon"),
            Row(914,"unknown","ADULT",true),
            Row(915,"ny_toontop_io_en","SAFE",false)
        });
    }
    var imported=Catalog.Read(input,[],false).Next;
    Check(ShelfQuery.Filter(imported,kind:adult).Select(x=>x.Id).Order().SequenceEqual([911L,912L,913L]) &&
        ShelfQuery.Filter(imported,kind:other).Single().Id==914 && imported.Single(b=>b.Id==915).TypeName=="Manhwa",
        "Classify new and legacy imports while keeping unrelated and safe titles separate");
    var output=Path.Combine(root.FullName,"types-out.bak");
    Catalog.Export(output,imported,false,false);
    var again=Catalog.View(output).Books;
    Check(again.All(b=>b.TypeName==imported.Single(x=>x.Id==b.Id).TypeName) && again.Count==5,
        "Keep mobile type hints on library-only round trips");
}

void RoundTrip()
{
    var input = Path.Combine(root.FullName,"mobile.bak");
    using (var zip = ZipFile.Open(input,ZipArchiveMode.Create)) {
        void Put(string key, object rows) {
            using var stream = zip.CreateEntry(key).Open();
            JsonSerializer.Serialize(stream,rows);
        }
        var manga = new {id=42,title="夜空",url="/42",public_url="https://example.org/42",cover_url="",source="TEST",content_rating="SAFE",nsfw=false};
        Put("categories",new[] {new {category_id=1,title="A",created_at=1,sort_key=1},new {category_id=2,title="B",created_at=1,sort_key=2}});
        Put("favourites",new[] {new {manga_id=42,category_id=1,created_at=1,pinned=true,manga},
            new {manga_id=42,category_id=2,created_at=1,pinned=false,manga}});
        Put("settings",new[] {new {placeholder="synthetic"}});
        Put("history",new[] {new {manga_id=42,chapter_id=71,created_at=100,updated_at=200,page=3,scroll=.1,percent=.4,manga}});
    }
    var batch=Catalog.Read(input,[],false);
    batch.Save([]);
    var title=batch.Next.Single();
    title.Groups=["B"]; title.Category="B"; title.Status="Re-reading";
    Catalog.EditProgress(title,9,8);
    foreach(bool preserve in new[] {true,false}) {
        var output=Path.Combine(root.FullName,$"export-{preserve}.bak");
        Catalog.Export(output,[title],false,preserve);
        using var zip=ZipFile.OpenRead(output);
        var saved=Catalog.Read(output,[],false).Next.Single();
        Check(saved.Favorite && saved.Collections.SequenceEqual(["B"]) && saved.Status=="Re-reading" &&
            saved.Page==7 && saved.AndroidPosition?.ChapterId==71 && (zip.GetEntry("settings")!=null)==preserve,
            $"Moved favorite, status, page and privacy with original sections = {preserve}");
        if (!preserve && args.Length==1) File.Copy(output,args[0],true);
    }
    var dropped=Catalog.EditLink(new Book(),"https://example.org/42");
    Check(dropped.Site=="example.org" && dropped.Link==title.Link,"Dropped URLs have a source on first save");
    var draft=Catalog.EditLink(title,"https://toontop.io/42");
    var restored=Catalog.EditLink(title,title.Link);
    Check(draft.AndroidPosition==null && restored.AndroidPosition!=null && restored.AndroidUrl=="/42" &&
        restored.AndroidContentRating=="SAFE","Restoring the original URL after an invalid edit keeps mobile metadata");
    var moved=Path.Combine(root.FullName,"moved.bak");
    Catalog.Export(moved,[draft],false,true);
    Check(Catalog.View(moved).Books.Single().AndroidContentRating==null,"Changed source cannot inherit a former rating");
    var wrong=Catalog.Copy(title);
    wrong.Site="OTHER";
    Check(Catalog.Read(input,[wrong],false).Conflicts.Count==0,"Reject a mismatched source");
    var preview=Catalog.Read(input,[title],false);
    try {preview.ResolveProgress([99]); throw new Exception("Unknown ID accepted");}
    catch (InvalidDataException) {Check(title.Page==7,"Invalid selection cannot mutate the library");}
    var untracked=Catalog.Copy(title);
    untracked.AndroidPosition=null;
    try {Catalog.EditProgress(untracked,null,8);throw new Exception("Missing chapter accepted");}
    catch (InvalidDataException) {Check(true,"Missing chapter identity blocks page edits");}
    var noChapter=Path.Combine(root.FullName,"noChapter.bak");
    Catalog.Export(noChapter,[untracked],false,false);
    Check(Catalog.Read(noChapter,[],false).Next.Single().AndroidPosition==null,"No fabricated resume point");
    var snapshot=Path.Combine(root.FullName,"without-cover.tomeki");
    Catalog.Export(snapshot,[title],true,true);
    Store.SaveCover(title,[1,2,3]);
    var other=new Book {Id=43};
    Store.SaveCover(other,[4]);
    Catalog.Read(snapshot,[title],true).Save([title]);
    Check(!File.Exists(title.CoverFile) && File.Exists(other.CoverFile),"Restoring a missing cover leaves unrelated files intact");
}

void ComicTests()
{
    var file=Path.Combine(root.FullName,"comic.cbz");
    void Create(string xml,string? index=null,bool pages=true) {
        using var zip=new ZipArchive(File.Create(file),ZipArchiveMode.Create);
        void Write(string name,string text) {
            using var w=new StreamWriter(zip.CreateEntry(name).Open());
            w.Write(text);
        }
        Write("COMICINFO.xml",xml);
        if (index!=null) Write("index.json",index);
        if (pages) { Write("page10.png","ten"); Write("page2.png","two"); }
    }
    const string metadata="<ComicInfo><Series>夜空</Series><Number>2.5</Number><Writer>A, B; A</Writer><Genre>Fantasy; Drama</Genre></ComicInfo>";
    Create(metadata);
    var b=ComicMetadata.Import(file,[]);
    Check(b.Title=="夜空 #2.5" && b.Artist=="A, B" && b.Tags=="Fantasy, Drama" && b.Pages==2 &&
        File.ReadAllText(b.CoverFile)=="two","ComicInfo and natural page order");
    try {ComicMetadata.Import(file,[b]);throw new Exception("Duplicate CBZ");}
    catch (InvalidDataException) { Check(File.Exists(b.Archive),"Duplicate CBZ leaves first archive intact"); }
    ComicMetadata.Rollback(b);
    Check(!File.Exists(b.CoverFile) && !File.Exists(b.Archive) && File.Exists(file),"Cancel removes only staged copies");
    Create(metadata,"""{"title":"Native","authors":["C"],"tags":[{"title":"Mystery"}]}""");
    b=ComicMetadata.Import(file,[]);
    Check(b.Title=="Native" && b.Artist=="C" && b.Tags=="Mystery","Native index wins");
    ComicMetadata.Rollback(b);
    Create("<!DOCTYPE ComicInfo><ComicInfo><Title>Invalid</Title></ComicInfo>");
    b=ComicMetadata.Import(file,[]);
    Check(b.Title=="comic","Unsupported sidecar falls back to filename");
    ComicMetadata.Rollback(b);
    Create(metadata,pages:false);
    try {ComicMetadata.Import(file,[]);throw new Exception("No pages");}
    catch (InvalidDataException) { Check(!Directory.EnumerateFiles(Store.BooksDir).Any(),"Broken CBZ leaves no staged archive"); }
}

void Benchmark(int count)
{
    var books=Enumerable.Range(1,count).Select(i=>new Book {Id=i,Title=$"Travels in the sky {i}",
        Link=$"https://example.org/{i}", Site="TEST", Status="Reading", Artist="A. Sample", Tags="Action, Drama",
        InLibrary=true, Added=i, LastChapter=i%27, Groups=["Read"], AndroidPosition=new AndroidResume(i,1,0,50)}).ToList();
    Store.Save(books);
    var path=Path.Combine(root.FullName,$"{count}.db");
    using var db=new SqliteConnection($"Data Source={path};Pooling=False");
    db.Open();
    using var cmd=db.CreateCommand();
    cmd.CommandText="CREATE TABLE books (id INTEGER PRIMARY KEY, payload BLOB NOT NULL)";
    cmd.ExecuteNonQuery();
    cmd.CommandText="INSERT INTO books VALUES ($id, $book)";
    var key=cmd.Parameters.Add("$id",SqliteType.Integer);
    var payload=cmd.Parameters.Add("$book",SqliteType.Blob);
    using (var tx=db.BeginTransaction()) {
        cmd.Transaction=tx;
        foreach(var book in Store.Load()) {
            key.Value=book.Id;
            payload.Value=JsonSerializer.SerializeToUtf8Bytes(book);
            cmd.ExecuteNonQuery();
        }
        tx.Commit();
    }
    cmd.Transaction=null;
    cmd.CommandText="SELECT payload FROM books ORDER BY id";
    using(var rows=cmd.ExecuteReader()) {
        int n=0;
        while(rows.Read()) {
            var item=JsonSerializer.Deserialize<Book>((byte[])rows[0])!;
            if(JsonSerializer.Serialize(item)!=JsonSerializer.Serialize(books[n++]))throw new Exception("Migration mismatch");
        }
        Check(n==count,$"Verified {n} migrated books");
    }
    cmd.CommandText="UPDATE books SET payload=$book WHERE id=$id";
    var first=books[0];
    void SaveOne(bool commit) {
        using var tx=db.BeginTransaction();
        cmd.Transaction=tx;
        key.Value=first.Id;payload.Value=JsonSerializer.SerializeToUtf8Bytes(first);
        if(cmd.ExecuteNonQuery()!=1)throw new Exception("Update failed");
        if(commit)tx.Commit(); else tx.Rollback();
        cmd.Transaction=null;
    }
    first.Favorite=true;
    SaveOne(false);
    using(var query=db.CreateCommand()){
        query.CommandText="SELECT payload FROM books WHERE id=1";
        Check(!JsonSerializer.Deserialize<Book>((byte[])query.ExecuteScalar()!)!.Favorite,"Rollback preserves original");
    }
    double Median(Action action) {
        action();
        var samples=new List<double>();
        for(int i=0;i<11;i++) {
            var watch=Stopwatch.StartNew();action();samples.Add(watch.Elapsed.TotalMilliseconds);
        }
        return samples.Order().ElementAt(5);
    }
    var index=books.ToDictionary(x=>x,ShelfQuery.Text);
    var json=Median(()=>{first.Favorite=!first.Favorite;Store.Save(books);});
    var sqlite=Median(()=>{first.Favorite=!first.Favorite;SaveOne(true);});
    var search=Median(()=>ShelfQuery.Search(books,index,["sky","42"],"Recent activity"));
    var suggest=Median(()=>SearchSuggestions.Suggest("Travles",books.Select(b=>b.Title)));
    Console.WriteLine($"{count} titles, median ms | full JSON {json:F2} | SQLite single update {sqlite:F2} | search {search:F2} | suggestions {suggest:F2}");
}
