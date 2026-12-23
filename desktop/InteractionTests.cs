using Microsoft.Web.WebView2.Core;
using System.Text;
using System.Windows.Controls;
using System.Windows.Media.Imaging;

namespace Tomeki;

public partial class MainWindow
{
    internal async Task CheckDownload()
    {
        var log=Path.Combine(Store.Root,"test.log");
        try
        {
            var b=books.Single();
            var chapter=Suggested(b)??throw new InvalidDataException("No chapter.");
            File.WriteAllText(log,"Started "+b.Source);
            await SaveOrRead(b,chapter);
            File.AppendAllText(log,"\n"+TransferInfo.Text);
            if(!Store.Load().Any(x=>x.Offline)){Application.Current.Shutdown(1);return;}
            var saved=Store.Load().Single(x=>x.Offline);
            using var archive=new Archive(saved.Archive);
            if(archive.Count!=saved.Pages)throw new InvalidDataException("Wrong number of pages");
            Images.Decode(archive.Page(0),120);Images.Decode(archive.Page(archive.Count-1),120);
            File.AppendAllText(log,"\nReopened first and last pages.");
            Application.Current.Shutdown(0);
        }
        catch(Exception e){File.AppendAllText(log,"\n"+e.Message);Application.Current.Shutdown(1);}
    }
    async Task TestInteractions(Action<string> capture)
    {
        if(!File.Exists(Path.Combine(Store.Root,"test-only")))throw new InvalidOperationException("Disposable test library required");
        var originalWidth=Shelf.ActualWidth;
        SidebarButton.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await Task.Delay(180);
        if(Sidebar.IsVisible || !SidebarButton.IsVisible || Shelf.ActualWidth<originalWidth+210 ||
           !Preferences.Load<Preferences>("Settings.json").SidebarHidden)throw new InvalidOperationException("Sidebar collapse failed.");
        capture("sidebar-hidden");
        SidebarButton.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        await Task.Delay(180);
        if(!Sidebar.IsVisible || Math.Abs(originalWidth-Shelf.ActualWidth)>1 || Preferences.Load<Preferences>("Settings.json").SidebarHidden)
            throw new InvalidOperationException("Sidebar restore failed.");
        var sample=books.Where(b=>b.InLibrary && VisibleBook(b)).Take(2).ToArray();
        var before=sample.Select(b=>b.Status).ToArray();
        var art=new ImageBrush();
        AnimateCover(art,true);
        await Task.Delay(230);
        if(Motion && ((ScaleTransform)art.RelativeTransform).ScaleX<=1)throw new InvalidOperationException("Hover failed.");
        AnimateCover(art,false);
        await Task.Delay(230);
        if(((ScaleTransform)art.RelativeTransform).ScaleX!=1)throw new InvalidOperationException("Zoom reset failed.");
        ShowDetails(sample[0]);
        var single=StatusMenu();
        single.Items.OfType<MenuItem>().Single(x=>Equals(x.Header,"On hold")).RaiseEvent(new RoutedEventArgs(MenuItem.ClickEvent));
        single.IsOpen=false;
        HideDetails();
        if(Store.Load().Single(x=>x.Id==sample[0].Id).Status!="On hold")throw new InvalidDataException("Status did not save.");
        foreach(var b in sample)Pick(b);
        var menu=Menu(MoveButton,Store.Statuses,"",s=>SetStatus(picks,s));
        await Task.Delay(120);
        menu.Items.OfType<MenuItem>().Single(x=>Equals(x.Header,"Plan to read")).RaiseEvent(new RoutedEventArgs(MenuItem.ClickEvent));
        menu.IsOpen=false;
        if(selecting || Store.Load().Where(b=>sample.Any(s=>s.Id==b.Id)).Any(b=>b.Status!="Plan to read"))
            throw new InvalidDataException("Move failed.");
        for(int i=0;i<sample.Length;i++)SetStatus([sample[i]],before[i]);
        BeginTransfer("Sample series  ·  Ch. 112");
        WaveProgress(.64);TransferInfo.Text="Page 16 of 25   ·   8.4 MB";
        await Task.Delay(250);capture("wave");
        var position=WaveShift.X;
        await Task.Delay(250);capture("wave-next");
        if(Motion && !(WaveShift.X<position && WaveShift.X>=-42))throw new InvalidDataException("Progress wave did not move left.");
        EndTransfer("Ready");Transfer.Visibility=Visibility.Collapsed;
        if(WaveShift.HasAnimatedProperties || WaveStart.HasAnimatedProperties || WaveClip.HasAnimatedProperties)
            throw new InvalidOperationException("Wave still running.");
        var png=new PngBitmapEncoder();
        png.Frames.Add(BitmapFrame.Create(BitmapSource.Create(96,128,96,96,PixelFormats.Bgra32,null,
            Enumerable.Repeat(unchecked((int)0xffaa8833),96*128).ToArray(),96*4)));
        using var output=new MemoryStream();
        png.Save(output);
        bool corrupt=false;
        void Mock(ChapterBrowser browser)
        {
            var core=browser.Core;
            core.AddWebResourceRequestedFilter("*",CoreWebView2WebResourceContext.All);
            core.WebResourceRequested+=(_,e)=>{
                var uri=new Uri(e.Request.Uri);
                string html=uri.AbsolutePath switch {
                    "/g/10/"=>"<div id='thumbnail-container'><a href='/g/10/1/'>1</a><a href='/g/10/2/'>2</a></div>",
                    "/g/10/1/"=>"<div id='image-container'><img src='/1.png'></div>",
                    "/g/10/2/"=>"<div id='image-container'><img src='/2.png'></div>",
                    _=>"<div class='reading-content'><div class='page-break'><img data-src='/1.png'><img src='/2.png'></div></div>"
                };
                bool image=uri.AbsolutePath.EndsWith(".png");
                byte[] bytes=image ? corrupt && uri.AbsolutePath=="/2.png" ? [1,2,3] : output.ToArray() : Encoding.UTF8.GetBytes(html);
                e.Response=core.Environment.CreateWebResourceResponse(new MemoryStream(bytes),200,"OK",
                    "Content-Type: "+(image?"image/png":"text/html")+"\r\nCache-Control: no-store");
            };
        }
        foreach(var (site,url) in new[]{("mh_toongod_org_en","https://www.toongod.org/webtoon/test/chapter-1/"),
            ("mh_toonily_com_en","https://toonily.com/serie/test/chapter-1/"),("ny_nhentai_net_all","https://nhentai.net/g/10/")})
        {
            var chapter=new Chapter("Ch. 1",url);
            var parent=new Book{Id=Random.Shared.NextInt64(),Title="Sample",Site=site,Link=url,Status="Reading",Chapters=[chapter],InLibrary=true};
            books.Add(parent);
            try{
                if(site=="mh_toongod_org_en"){
                    ShowDetails(parent);await Task.Delay(120);capture("chapter");HideDetails();
                    await SaveOrRead(parent,chapter,browser=>{Mock(browser);StopDownload(this,new RoutedEventArgs());});
                    if(transferCancel!=null || SavedCopy(parent,chapter)!=null || Directory.EnumerateFiles(Store.BooksDir,"*.part").Any())
                        throw new InvalidDataException("Cancel failed");
                    corrupt=true;
                    bool rejected=false;
                    try {await SaveOrRead(parent,chapter,Mock);}catch(InvalidDataException){rejected=true;}
                    if(!rejected || SavedCopy(parent,chapter)!=null || Directory.EnumerateFiles(Store.BooksDir,"*.part").Any())
                        throw new InvalidDataException("Bad page not rejected.");
                    corrupt=false;
                }
                await SaveOrRead(parent,chapter,Mock);
                var copy=parent.Offline?parent:SavedCopy(parent,chapter);
                if(copy==null || copy.Pages!=2)throw new InvalidDataException(site+" "+TransferInfo.Text);
                using(var archive=new Archive(copy.Archive))Images.Decode(archive.Page(1),120);
                File.Delete(copy.Archive);
                books.Remove(copy);
            }finally{books.Remove(parent);dirty=true;Flush();Transfer.Visibility=Visibility.Collapsed;}
        }
        Refresh();
    }
}
