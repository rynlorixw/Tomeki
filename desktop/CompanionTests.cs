using System.Diagnostics;
using System.IO.Compression;
using System.Text.Json;

namespace Tomeki;
public partial class MainWindow
{
    static void VerifyArchives(string export, Action<bool,string> check)
    {
        // Smoke runs in an isolated library. Never create test covers outside that sandbox.
        if(!File.Exists(Path.Combine(Store.Root,"test-only")))throw new InvalidOperationException();
        var temp=new Book{Id=Catalog.NewId(),InLibrary=true,Title="Archive test",Status="Unsorted",Started="2026-03-04",Finished="2026-04-05"};
        var target=Path.Combine(export,"protected.tomeki");
        Catalog.Export(target,[temp],true,true);
        var original=File.ReadAllBytes(target);
        using(var huge=new FileStream(temp.CoverFile,FileMode.CreateNew,FileAccess.Write,FileShare.Read,4096,FileOptions.DeleteOnClose)){
            huge.SetLength(128L*1024*1024+1);
            try {Catalog.Export(target,[temp],true,true);throw new Exception("Oversized cover accepted");}
            catch(InvalidDataException){}
        }
        check(File.ReadAllBytes(target).SequenceEqual(original)&&Catalog.Read(target,[],true).Next.Single().Id==temp.Id,"Oversize export preserves previous backup");
        try{Catalog.Export(target,[temp,temp],true,true);throw new Exception("Duplicate IDs accepted");}
        catch(InvalidDataException){}
        check(File.ReadAllBytes(target).SequenceEqual(original),"Read-back failure preserves previous backup");
        var mobile=Path.Combine(export,"dates.bak");
        var other=new Book{Id=Catalog.NewId(),InLibrary=true,Title="Second title",Status="Reading",Rating=8};
        Catalog.Export(mobile,[temp,other],false,false);
        var batch=Catalog.Read(mobile,[],false);
        var restored=batch.Next.Single(b=>b.Id==temp.Id);
        check(restored.Started==temp.Started&&restored.Finished==temp.Finished,"Date-only mobile record");
        var duplicate=Catalog.Read(mobile,batch.Next,false);
        check(duplicate.NoChanges&&duplicate.Assets.Count==0,"Duplicate-only import retains no private sections");
        var partial=Catalog.Read(mobile,[other],false);
        using var filtered=new ZipArchive(new MemoryStream(partial.Assets.Single().Value));
        using var rows=JsonDocument.Parse(filtered.GetEntry("scrobbling")!.Open());
        check(rows.RootElement.EnumerateArray().Single().GetProperty("manga_id").GetInt64()==temp.Id,"Partial mobile import excludes skipped tracker records");
    }

    internal async Task Smoke()
    {
        var dir=Store.Root;
        void Check(bool ok,string what){if(!ok)throw new InvalidDataException(what);File.AppendAllText(Path.Combine(dir,"results.txt"),what+" passed\n");}
        void Capture(string name)
        {
            var root=(FrameworkElement)Content;root.UpdateLayout();
            var frame=new RenderTargetBitmap((int)root.ActualWidth,(int)root.ActualHeight,96,96,PixelFormats.Pbgra32);
            frame.Render(root);var png=new PngBitmapEncoder();png.Frames.Add(BitmapFrame.Create(frame));
            using var f=File.Create(Path.Combine(dir,name+".png"));png.Save(f);
        }
        try{
            await Task.Delay(650);
            var timer=Stopwatch.StartNew();
            for(int i=0;i<50;i++){Search.Text="test"+i;Refresh();}
            timer.Stop();File.WriteAllText(Path.Combine(dir,"results.txt"),$"{books.Count} records, 50 searches in {timer.ElapsedMilliseconds} ms\n");
            Check(books.Count>1000,"Large library");
            Search.Clear();Refresh();await Task.Delay(500);
            if(File.Exists(Path.Combine(dir,"sample")))Capture("grid");
            ViewMode(ListMode,new());Check(Shelf.Items.Count==visible.Count,"List");
            if(File.Exists(Path.Combine(dir,"sample"))){await Task.Delay(600);Capture("list");}
            ViewMode(GridMode,new());Settings();Dismiss(this,new());
            Editor(null,"https://example.org/companion-test");
            Fields.Children.OfType<System.Windows.Controls.TextBox>().First().Text="Temporary companion test";
            Submit(this,new());
            var added=books.Single(b=>b.Title=="Temporary companion test");
            Editor(added);
            Fields.Children.OfType<System.Windows.Controls.TextBox>().First().Text="Edited companion test";
            Submit(this,new());
            Check(Store.Load().Single(b=>b.Id==added.Id).Title=="Edited companion test","Add and edit");
            Go("Missing links");Check(results.All(b=>!IsWeb(b.Link)),"Missing links filter");
            Go("Library");
            var a=new Book{Id=Catalog.NewId(),Title="Sample exclusive",Link="https://example.org/1",Status="Reading",Kind="Manhwa",InLibrary=true,Tags="Sketchbook",Category="Favorites",Page=12,Read=444};
            Commit([..books,a]);Search.Text="Sketchbook";Refresh();Check(results.Contains(a),"Tag search");
            await Favorite(a);Go("Favorites");Check(results.Any(b=>b.Id==a.Id),"Favorite");
            Go("Collection","Favorites");Check(results.Any(b=>b.Id==a.Id),"Collection");
            await ChangeStatus(books.Single(b=>b.Id==a.Id),"Completed");
            Check(Store.Load().Single(b=>b.Id==a.Id).Status=="Completed","Status persisted");
            Editor(a);Dismiss(this,new());Filters(this,new());Dismiss(this,new());NewCollection();Dismiss(this,new());
            Check(Catalog.Same(new(){Link="https://nhentai.net/g/123/2"},new(){Link="https://www.nhentai.net/g/123/"}),"Gallery equivalence");
            Check(!Catalog.Same(new(){Link="https://nhentai.net/g/123/"},new(){Link="https://nhentai.net/g/124/"}),"Separate IDs");
            var export=Path.Combine(Path.GetDirectoryName(dir)!,"exports-"+Path.GetFileName(dir));
            Directory.CreateDirectory(export);
            VerifyArchives(export,Check);
            var backup=Path.Combine(export,"sample.tomeki");Catalog.Export(backup,books,true,true);
            var restored=Catalog.Read(backup,[],true);
            Check(restored.Next.Count==books.Count&&restored.Next.Single(b=>b.Id==a.Id).Page==12,"Desktop backup");
            Check(Catalog.Read(backup,books,false).Next.Count==books.Count,"Repeat import");
            var sample=books.Single(b=>b.Id==a.Id);
            Modify(sample,x=>x.InLibrary=false);
            Check(!Store.Load().Single(b=>b.Id==a.Id).InLibrary,"Soft removal");
            restored.Save(books);
            Check(Store.Load().Single(b=>b.Id==a.Id).InLibrary,"Restore commit");
            Check(restored.Assets.All(x=>File.ReadAllBytes(Path.Combine(dir,x.Key)).SequenceEqual(x.Value)),"Cover bytes");
            Check(BrowserLaunch("Windows default","https://example.org").UseShellExecute&&!IsWeb("file:///test"),"Default browser routing");
            var malformed=Path.Combine(export,"broken.json");
            File.WriteAllText(malformed,"[");
            try{Catalog.Read(malformed,books,false);throw new Exception("Accepted damaged file");}catch(JsonException){}
            Check(Store.Load().Count==books.Count,"Malformed import rejected");
            var mobile=Path.Combine(dir,"fixture.bak");
            var imported=Catalog.Read(mobile,[],false);
            var dated=imported.Next.SingleOrDefault(b=>b.Title=="Dates only fixture");
            if(dated!=null)dated.Rating=7;
            var legacy=imported.Next.SingleOrDefault(b=>b.Title=="Legacy dates fixture");
            if(legacy!=null){
                Check(legacy.Started=="2025-11-19"&&legacy.Finished=="2026-01-02","Wrapped Android settings dates");
                legacy.Started="2025-11-21";
                legacy.Finished="";
            }
            imported.Save([]);
            var path=Path.Combine(export,"roundtrip.bak");Catalog.Export(path,imported.Next,false,true);
            var second=Catalog.Read(path,[],false);
            Check(second.Next.Count==imported.Next.Count&&second.Next.All(x=>imported.Next.Any(y=>x.Id==y.Id&&x.Page==y.Page&&x.Link==y.Link&&x.Progress==y.Progress&&x.Category==y.Category)),"Mobile round trip");
            using var z=ZipFile.OpenRead(path);
            if(dated!=null){
                using var tracked=JsonDocument.Parse(z.GetEntry("scrobbling")!.Open());
                var row=tracked.RootElement.EnumerateArray().Single(r=>r.GetProperty("manga_id").GetInt64()==dated.Id);
                Check(!row.TryGetProperty("dates_only",out _)&&row.GetProperty("rating").GetDouble()==.7
                    &&row.GetProperty("started_at").GetString()=="2026-01-30","New rating promotes date-only record");
            }
            if(legacy!=null){
                var edited=second.Next.Single(b=>b.Id==legacy.Id);
                using var settings=JsonDocument.Parse(z.GetEntry("settings")!.Open());
                var map=settings.RootElement[0];
                Check(edited.Started==legacy.Started&&edited.Finished==""
                    &&map.GetProperty("tomeki_started_"+legacy.Id).GetString()==legacy.Started
                    &&!map.TryGetProperty("tomeki_finished_"+legacy.Id,out _)
                    &&map.GetProperty("theme").GetString()=="sample","Edit and clear wrapped Android settings dates");
            }
            using var custom=new StreamReader(z.GetEntry("custom-section")!.Open());
            Check(custom.ReadToEnd()=="preserve me","Opaque section");
            var fresh=Path.Combine(export,"export.bak");
            Catalog.Export(fresh,restored.Next,false,false);
            var reimport=Catalog.Read(fresh,[],false).Next.Single(x=>x.Id==a.Id);
            Check(reimport.Favorite&&reimport.Status=="Completed"&&reimport.Tags==a.Tags&&reimport.Page==a.Page,"New mobile record");
            File.AppendAllText(Path.Combine(dir,"results.txt"),"PASS\n");
            Application.Current.Shutdown(0);
        }catch(Exception ex){File.WriteAllText(Path.Combine(dir,"Error.txt"),ex.ToString());Application.Current.Shutdown(1);}
    }
}

