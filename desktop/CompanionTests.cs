using System.Diagnostics;
using System.IO.Compression;
using System.Text.Json;

namespace Tomeki;
public partial class MainWindow
{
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
            if(File.Exists(Path.Combine(dir,"sample")))Capture("list");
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
            Favorite(a);Go("Favorites");Check(results.Any(b=>b.Id==a.Id),"Favorite");
            Go("Collection","Favorites");Check(results.Any(b=>b.Id==a.Id),"Collection");
            Modify(books.Single(b=>b.Id==a.Id),b=>b.Status="Completed");
            Check(Store.Load().Single(b=>b.Id==a.Id).Status=="Completed","Status persisted");
            Editor(a);Dismiss(this,new());Filters(this,new());Dismiss(this,new());NewCollection();Dismiss(this,new());
            Check(Catalog.Same(new(){Link="https://nhentai.net/g/123/2"},new(){Link="https://www.nhentai.net/g/123/"}),"Gallery equivalence");
            Check(!Catalog.Same(new(){Link="https://nhentai.net/g/123/"},new(){Link="https://nhentai.net/g/124/"}),"Separate IDs");
            var export=Path.Combine(Path.GetDirectoryName(dir)!,"exports-"+Path.GetFileName(dir));
            Directory.CreateDirectory(export);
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
            imported.Save([]);
            var path=Path.Combine(export,"roundtrip.bak");Catalog.Export(path,imported.Next,false,true);
            var second=Catalog.Read(path,[],false);
            Check(second.Next.Count==imported.Next.Count&&second.Next.All(x=>imported.Next.Any(y=>x.Id==y.Id&&x.Page==y.Page&&x.Link==y.Link&&x.Progress==y.Progress&&x.Category==y.Category)),"Mobile round trip");
            using var z=ZipFile.OpenRead(path);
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

