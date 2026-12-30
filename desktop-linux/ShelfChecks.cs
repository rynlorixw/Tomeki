using System.Text.Json;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Media.Imaging;
using Avalonia.Input;
using System.IO.Compression;
using Avalonia.VisualTree;

namespace Tomeki;

internal static class ShelfChecks
{
    public static async Task Run(Shelf window,string folder,IClassicDesktopStyleApplicationLifetime app)
    {
        var root=Directory.CreateTempSubdirectory("tomeki-ui-");
        int exit=1;
        try {
            Store.Root=Path.Combine(root.FullName,"Data");
            Directory.CreateDirectory(folder);
            void Check(bool pass,string name) {
                if (!pass) throw new InvalidDataException(name);
                Console.WriteLine("PASS "+name);
            }
            async Task Capture(string name) {
                await Task.Delay(250);
                window.UpdateLayout();
                var size=window.ClientSize;
                using var bmp=new RenderTargetBitmap(new PixelSize((int)size.Width,(int)size.Height));
                bmp.Render(window);
                bmp.Save(Path.Combine(folder,name+".png"));
            }
            await Capture("welcome");
            var names=new[]{"Lanterns at Dawn","The Glass Harbor","Northbound","A field guide to the quiet constellations beyond the edge of the known galaxy","River of Stars","Cloud Atlas","The Last Orchard","Stargazer","Blue Hour"};
            var people=new[]{"Aya Ono","Min Seo","M. Liu","Lena Park","I. Song"};
            var books=Enumerable.Range(0,5000).Select(i=>new Book {
                Id=i+1,Title=i<names.Length ? names[i] : $"Sample volume {i}", Artist=people[i%people.Length],
                InLibrary=true,Status=Store.Statuses[1+i%5],Site="TEST",Link=$"https://example.org/{i}",
                LastChapter=i%7+2,Latest=24+i%9,Added=5000-i,Tags="Adventure, Fantasy",Favorite=i==0
            }).ToList();
            books[5].Link=books[4].Link; // Separate editions must survive a read-only open.
            var file=Path.Combine(root.FullName,"Library.json");
            File.WriteAllBytes(file,JsonSerializer.SerializeToUtf8Bytes(books));
            var original=File.ReadAllBytes(file);
            await window.Load(file);
            await Capture("library");
            Check(window.Titles.ItemCount==5000 && window.Titles.GetVisualDescendants().OfType<ListBoxItem>().Count() is >0 and <50,
                "Virtualized 5,000-title shelf");
            window.Width=850; window.Height=580;
            window.Titles.SelectedIndex=3;
            await Capture("compact");
            Check(window.BookTitle.Text==names[3] && window.Details.Bounds.Width>240 && window.Search.Bounds.Width>400,
                "Selected long title and search fit compact layout");
            window.ViewFilter.SelectedIndex=1;
            Check(window.Titles.ItemCount==1,"Favorites filter");
            window.Search.Text="Lantens"; window.Refresh();
            await Capture("suggestions");
            Check(window.Suggestions.Children.Count==1 && !window.Details.IsVisible,"Typo suggestion from filtered titles");
            window.Search.Text="Northboun"; window.Refresh();
            Check(window.Suggestions.Children.Count==0,"Exclude filtered-out suggestions");
            window.Search.Text=""; window.ViewFilter.SelectedIndex=0;
            var incoming=books.First();
            incoming.Page=7;incoming.AndroidPosition=new(73,1,.5,29);incoming.Read=1782460800000;
            var mobile=Path.Combine(root.FullName,"progress.bak");
            Catalog.Export(mobile,[incoming],false,false);
            await window.Load(mobile,true);
            await Capture("compare");
            Check(window.Titles.ItemCount==1 && window.Difference.Text!.Contains("page 8") &&
                File.ReadAllBytes(file).SequenceEqual(original) && !Directory.Exists(Store.Root),"Read-only Android comparison");
            var cbz=Path.Combine(root.FullName,"reader.cbz");
            using(var zip=ZipFile.Open(cbz,ZipArchiveMode.Create)){
                zip.CreateEntryFromFile(Path.Combine(folder,"welcome.png"),"1.png");
                zip.CreateEntryFromFile(Path.Combine(folder,"compact.png"),"2.png");
            }
            var opening=window.Load(cbz);
            for(int i=0;i<50 && !window.OwnedWindows.Any();i++)await Task.Delay(50);
            var reader=window.OwnedWindows.OfType<ComicReader>().Single();
            async Task WaitForPage(int number) {
                for(int i=0;i<50;i++) {
                    if(reader.GetVisualDescendants().OfType<TextBlock>().Any(x=>x.Text==$"{number} / 2") &&
                        reader.GetVisualDescendants().OfType<Image>().Any(x=>x.Source!=null))return;
                    await Task.Delay(50);
                }
                var labels=reader.GetVisualDescendants().OfType<TextBlock>().Select(t=>t.Text);
                throw new Exception($"Page {number} did not render. Visible text was {string.Join(", ",labels)}");
            }
            await WaitForPage(1);
            reader.RaiseEvent(new KeyEventArgs { RoutedEvent=InputElement.KeyDownEvent, Key=Key.Right });
            await WaitForPage(2);
            reader.RaiseEvent(new KeyEventArgs { RoutedEvent=InputElement.KeyDownEvent, Key=Key.Escape });
            await opening.WaitAsync(TimeSpan.FromSeconds(3));
            Check(!window.OwnedWindows.Any(),"CBZ decoding, right arrow and Escape");
            exit=0;
        } catch (Exception ex) { Console.Error.WriteLine(ex); }
        finally {root.Delete(true);app.Shutdown(exit);}
    }
}
