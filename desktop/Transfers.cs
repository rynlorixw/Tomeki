using System.Globalization;
using System.IO.Compression;
using System.Windows.Controls;
using System.Windows.Media.Animation;

namespace Tomeki;

public partial class MainWindow
{
    CancellationTokenSource? transferCancel;
    bool closeAfterTransfer;
    Book? SavedCopy(Book parent,Chapter chapter)=>books.FirstOrDefault(b=>b.ParentId==parent.Id && b.Link==chapter.Url && b.Offline);
    Chapter? Suggested(Book b)
    {
        if(b.Offline)return null;
        if(b.Site=="ny_nhentai_net_all" && ChapterBrowser.Supported(b.Link))return new Chapter("Gallery",b.Link);
        if(b.Site is not ("mh_toongod_org_en" or "mh_toonily_com_en"))return null;
        var link=b.Chapters.FirstOrDefault(c=>c.Label=="Ch. "+b.ReadingChapter.ToString("0.###",CultureInfo.InvariantCulture))
            ?? b.Chapters.LastOrDefault();
        return link!=null && ChapterBrowser.Supported(link.Url)?link:null;
    }
    void DownloadButton(Book b)
    {
        var ch=Suggested(b);
        SaveOffline.Visibility=Show(ch!=null);
        if(ch!=null)SaveOffline.Content=(SavedCopy(b,ch)!=null?"Read offline  ·  ":"Download  ·  ")+ch.Label;
    }
    async void DownloadSelected(object sender,RoutedEventArgs e)
    {
        if(selected is Book b && Suggested(b) is Chapter ch)await SaveOrRead(b,ch);
    }
    void ChapterRow(Book b,Chapter ch)
    {
        var row=new DockPanel {Tag=ch.Url,Margin=new Thickness(0,0,0,6)};
        if(ChapterBrowser.Supported(ch.Url)){
            var save=new Button{Content=SavedCopy(b,ch)==null?"Download":"Read offline",Foreground=Peach,
                Margin=new Thickness(6,0,0,0),FontSize=13,MinWidth=117};
            save.Click+=async (_,_)=>await SaveOrRead(b,ch);
            DockPanel.SetDock(save,Dock.Right);
            row.Children.Add(save);
        }
        var link=new Button{Content=ch.Label+"   ↗",HorizontalContentAlignment=HorizontalAlignment.Left,ToolTip=ch.Url};
        link.Click+=(_,_)=>OpenLink(ch.Url);
        row.Children.Add(link);
        Chapters.Children.Add(row);
    }
    void StopDownload(object sender,RoutedEventArgs e)
    {
        if(transferCancel!=null)transferCancel.Cancel();
        else Transfer.Visibility=Visibility.Collapsed;
    }
    void WaveProgress(double fraction)
    {
        var target=new Rect(0,0,319*Math.Clamp(fraction,0,1),16);
        var previous=WaveClip.Rect;
        WaveClip.Rect=target;
        WaveClip.BeginAnimation(RectangleGeometry.RectProperty,Motion && previous.Width>0 ?
            new RectAnimation(previous,target,TimeSpan.FromMilliseconds(120)){
                EasingFunction=new QuadraticEase{EasingMode=EasingMode.EaseOut},FillBehavior=FillBehavior.Stop
            }:null);
    }
    void BeginTransfer(string title)
    {
        Transfer.Visibility=Visibility.Visible;
        TransferName.Text=title;
        StopTransfer.Content="Cancel";
        TransferInfo.Text="Loading pages…";
        WaveTrack.Visibility=Visibility.Visible;
        WaveProgress(.075);
        // A single immutable strip moves under the progress clip. Only the leading cap moves vertically.
        const double period=42, amplitude=3;
        var strip=new StreamGeometry();
        using(var pen=strip.Open())
        {
            pen.BeginFigure(new Point(0,8),false,false);
            for(int x=1;x<=370;x++)
                pen.LineTo(new Point(x,8+(Motion?amplitude*Math.Sin(Math.Tau*x/period):0)),true,true);
        }
        strip.Freeze();
        Wave.Data=strip;
        if(Motion){
            var duration=TimeSpan.FromSeconds(Math.Tau/3.5);
            var cycle=new DoubleAnimation(0,-period,duration){RepeatBehavior=RepeatBehavior.Forever};
            var cap=new DoubleAnimationUsingKeyFrames{Duration=duration,RepeatBehavior=RepeatBehavior.Forever};
            for(int i=0;i<=32;i++)cap.KeyFrames.Add(new LinearDoubleKeyFrame(
                amplitude*Math.Sin(Math.Tau*i/32),KeyTime.FromPercent(i/32d)));
            WaveShift.BeginAnimation(TranslateTransform.XProperty,cycle);
            WaveStart.BeginAnimation(TranslateTransform.YProperty,cap);
        }
    }
    void EndTransfer(string message)
    {
        WaveShift.BeginAnimation(TranslateTransform.XProperty,null);
        WaveStart.BeginAnimation(TranslateTransform.YProperty,null);
        WaveClip.BeginAnimation(RectangleGeometry.RectProperty,null);
        WaveClip.Rect=new Rect(0,0,0,16);
        WaveTrack.Visibility=Visibility.Collapsed;
        StopTransfer.Content="Close";
        TransferInfo.Text=message;
    }
    async Task SaveOrRead(Book book,Chapter chapter,Action<ChapterBrowser>? fixture=null)
    {
        if(SavedCopy(book,chapter) is Book saved){await StartReading(saved);return;}
        if(transferCancel!=null){LogNote.Text="Finish or cancel the current download first.";return;}
        if(!ChapterBrowser.Supported(chapter.Url))return;
        using var cancel=new CancellationTokenSource();
        transferCancel=cancel;
        BeginTransfer(book.Title+"  ·  "+chapter.Label);
        var temp=Path.Combine(Store.BooksDir,Guid.NewGuid().ToString("N")+".part");
        string result="Download cancelled.";
        try
        {
            var uri=new Uri(chapter.Url);
            using var browser=new ChapterBrowser(this,uri,cancel,s=>TransferInfo.Text=s,fixture!=null);
            await browser.Init().WaitAsync(TimeSpan.FromSeconds(30),cancel.Token);
            fixture?.Invoke(browser);
            int count=await WriteArchive(browser,uri,temp,cancel.Token);
            cancel.Token.ThrowIfCancellationRequested();
            var gallery=book.Site=="ny_nhentai_net_all";
            var copy=gallery?book:new Book{Id=Random.Shared.NextInt64(1,long.MaxValue),ParentId=book.Id,Cover=book.Cover,
                Title=book.Title+"  ·  "+chapter.Label,Site=book.Site,Artist=book.Artist,Kind=book.TypeName,
                SavedChapter=chapter.Label,Link=chapter.Url,Status=book.Status,Added=DateTimeOffset.Now.ToUnixTimeMilliseconds()};
            if(!gallery && books.Any(x=>x.Id==copy.Id))throw new IOException("Try again to assign a different archive name.");
            File.Move(temp,copy.Archive,false);
            copy.Pages=count;
            if(!gallery)books.Add(copy);
            dirty=true;
            if(!Flush()){
                copy.Pages=0;
                if(!gallery)books.Remove(copy);
                File.Delete(copy.Archive);
                throw new IOException("Cannot save the library.");
            }
            result=$"{count} pages verified. Ready in Downloads.";
            BuildNav();Refresh(false);
            if(selected==book){
                DownloadButton(book);
                Read.Visibility=Show(book.Offline);
                foreach(var row in Chapters.Children.OfType<DockPanel>())
                    if(row.Tag as string==chapter.Url && row.Children[0] is Button action)action.Content="Read offline";
            }
        }
        catch(OperationCanceledException) when(cancel.IsCancellationRequested){ }
        catch(OperationCanceledException){result="The page request timed out. Try the download again.";}
        catch(TimeoutException){result="Loading timed out. Try again or check the source in your browser.";}
        catch(Exception ex){if(fixture!=null)throw;result="Download failed. "+ex.Message;}
        finally{
            transferCancel=null;
            EndTransfer(result);
            try{File.Delete(temp);}catch(IOException){}
            if(closeAfterTransfer)_=Dispatcher.InvokeAsync(Close);
        }
    }

    async Task<int> WriteArchive(ChapterBrowser browser,Uri uri,string file,CancellationToken token)
    {
        var pages=await browser.Pages(uri);
        if(pages.Length==0)throw new InvalidDataException("No pages found.");
        long total=0;
        using(var zip=ZipFile.Open(file,ZipArchiveMode.Create))
        {
            for(int i=0;i<pages.Length;i++)
            {
                TransferInfo.Text=$"Page {i+1} of {pages.Length}   ·   {total/1048576d:0.0} MB";
                var bytes=await browser.Page(pages[i]);
                if(File.Exists(Path.Combine(Store.Root,"test-only")) && File.Exists(Path.Combine(Store.Root,"test.log")))
                    File.AppendAllText(Path.Combine(Store.Root,"test.log"),$"\nPage {i+1} of {pages.Length}");
                total+=bytes.Length;
                await Task.Run(()=>{
                    var image=Images.Decode(bytes,160);
                    if(image.PixelWidth<32 || image.PixelHeight<32)throw new InvalidDataException("The source returned a placeholder.");
                    using var codec=SkiaSharp.SKCodec.Create(new MemoryStream(bytes));
                    var ext=codec.EncodedFormat switch {
                        SkiaSharp.SKEncodedImageFormat.Png=>"png", SkiaSharp.SKEncodedImageFormat.Webp=>"webp",
                        SkiaSharp.SKEncodedImageFormat.Gif=>"gif", SkiaSharp.SKEncodedImageFormat.Jpeg=>"jpg",
                        _=>throw new InvalidDataException("Unsupported page format.")};
                    using var entry=zip.CreateEntry($"{i+1:D5}.{ext}",CompressionLevel.NoCompression).Open();
                    entry.Write(bytes);
                },token);
                WaveProgress((i+1d)/pages.Length);
            }
        }
        TransferInfo.Text="Checking saved pages…";
        await Task.Run(()=>{
            using var saved=new Archive(file);
            if(saved.Count!=pages.Length)throw new InvalidDataException("Incomplete archive.");
            for(int i=0;i<saved.Count;i++){token.ThrowIfCancellationRequested();Images.Decode(saved.Page(i),80);}
        },token);
        return pages.Length;
    }
}
