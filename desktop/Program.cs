using System.Net.Http;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using SkiaSharp;

namespace Tomeki;

internal static class Program
{
    [STAThread]
    public static int Main(string[] args)
    {
        var tool = args.Length > 0;
        if (args.Length >= 2) Store.Root = Path.GetFullPath(args[1]);
        using var gate = new Mutex(true, "Local\\TomekiDesktop-" + Convert.ToHexString(
            System.Security.Cryptography.SHA256.HashData(System.Text.Encoding.UTF8.GetBytes(Store.Root.ToUpperInvariant()))),out bool first);
        if (!first)
        {
            if (!tool) MessageBox.Show("Tomeki is already open.", "Tomeki");
            return 2;
        }
        try
        {
            Store.Prepare();
            if (tool && args[0] is "--import" or "--verify")
            {
                var result = args[0]=="--import" ? Store.Import(args[2]) : Verify();
                File.WriteAllText(Path.Combine(Store.Root,"Check.txt"),result);
                return 0;
            }
            var app = new Application();
            var window = new MainWindow();
            if (tool && args[0]=="--smoke" && File.Exists(Path.Combine(Store.Root,"test-only")))
                window.Loaded += async (_,_)=>await window.Smoke();
            return app.Run(window);
        }
        catch(Exception ex)
        {
            if (tool) File.WriteAllText(Path.Combine(Store.Root,"Error.txt"),ex.ToString());
            else MessageBox.Show("Could not open Tomeki.\n"+ex.Message, "Tomeki");
            return 1;
        }
    }
    static string Verify()
    {
        var books = Store.Load();
        int pages=0,badCovers=0,invalid=0;
        foreach(var book in books)
        {
            if (File.Exists(book.CoverFile))
                try { Images.Decode(File.ReadAllBytes(book.CoverFile),120); } catch { badCovers++; }
            if (!book.Offline) continue;
            using var cbz = new Archive(book.Archive);
            if (cbz.Count!=book.Pages) throw new InvalidDataException("Page count mismatch");
            if (book.Page>=cbz.Count) invalid++;
            for(int i=0;i<cbz.Count;i++) { Images.Decode(cbz.Page(i),80); pages++; }
        }
        return Store.Summary(books)+$"\nDecoded {pages} pages. Bad covers {badCovers}. Out of range positions {invalid}.";
    }
}

internal static class Images
{
    public static BitmapSource Decode(byte[] bytes,int target)
    {
        using var buffer = SKData.CreateCopy(bytes);
        using var codec = SKCodec.Create(buffer) ?? throw new InvalidDataException("Unsupported picture.");
        var size = codec.Info;
        if (size.Width<=0 || size.Height<=0 || (long)size.Width*size.Height>110_000_000)
            throw new InvalidDataException("Picture has invalid dimensions.");
        var scale = Math.Min(1f, (float)target / size.Width);
        var scaled = codec.GetScaledDimensions(scale);
        var fmt = new SKImageInfo(scaled.Width,scaled.Height,SKColorType.Bgra8888,SKAlphaType.Premul);
        using var bitmap = new SKBitmap(fmt);
        if (codec.GetPixels(fmt,bitmap.GetPixels()) != SKCodecResult.Success)
            throw new InvalidDataException("Could not decode the image.");
        using var smaller = bitmap.Width > target ? bitmap.Resize(
            new SKImageInfo(target,Math.Max(1,(int)(bitmap.Height*scale*size.Width/bitmap.Width)),SKColorType.Bgra8888,SKAlphaType.Premul),
            new SKSamplingOptions(SKFilterMode.Linear,SKMipmapMode.Linear)) : null;
        var use = smaller ?? bitmap;
        var src = BitmapSource.Create(use.Width,use.Height,96,96,PixelFormats.Pbgra32,null,
            use.GetPixels(),use.ByteCount,use.RowBytes);
        src.Freeze();
        return src;
    }

    static readonly HttpClient Http = new(new HttpClientHandler{AllowAutoRedirect=false,UseCookies=false})
        {Timeout=TimeSpan.FromSeconds(12),MaxResponseContentBufferSize=10*1024*1024};
    static readonly SemaphoreSlim Network = new(3);
    static readonly CoverCooldown Cooldown = new();
    static readonly SemaphoreSlim Disk = new(4);
    // Keep the working set near the viewport warm when the user scrolls back.
    const int CacheLimit=96;
    static readonly LinkedList<long> Recency=new();
    static readonly Dictionary<long,(BitmapSource Image,LinkedListNode<long> Node)> Cache=new();
    static readonly Dictionary<long,long> RetryAfter = new();
    static readonly Dictionary<long,Task<BitmapSource?>> Running = new();
    // Accessed on the dispatcher. Only decoding and temporary files run off-thread.
    static long generation;
    public static bool Online => !File.Exists(Path.Combine(Store.Root,"offline"));
    public static void SetOnline(bool online)
    {
        var file = Path.Combine(Store.Root,"offline");
        if(online==Online)return;
        if (online) File.Delete(file); else File.WriteAllText(file,"");
        Reset();
    }
    public static void Reset(){generation++;Running.Clear();Cache.Clear();Recency.Clear();RetryAfter.Clear();}
    public static async Task<BitmapSource?> Cover(Book book)
    {
        if (Cache.TryGetValue(book.Id,out var hit))
        {
            Recency.Remove(hit.Node);
            Recency.AddLast(hit.Node);
            return hit.Image;
        }
        var request=generation;
        if (Running.TryGetValue(book.Id,out var task))
            try {var shared=await task;return request==generation?shared:null;}catch{return null;}
        if (RetryAfter.TryGetValue(book.Id,out var retry))
        {
            // A local restore can arrive while the website is unavailable.
            if (Environment.TickCount64<retry && !File.Exists(book.CoverFile)) return null;
            RetryAfter.Remove(book.Id);
        }
        try
        {
            var loading = GetCover(book,request);
            Running[book.Id] = loading;
            var result = await loading;
            if(request!=generation)return null;
            if (result!=null)
            {
                if (Cache.Count>=CacheLimit)
                {
                    Cache.Remove(Recency.First!.Value);
                    Recency.RemoveFirst();
                }
                Cache.Add(book.Id,(result,Recency.AddLast(book.Id)));
            }
            return result;
        }
        catch(Exception error)
        {
            if(request!=generation)return null;
            var delay=error is HttpRequestException { StatusCode: System.Net.HttpStatusCode.Forbidden }
                ? TimeSpan.FromMinutes(30) : TimeSpan.FromMinutes(2);
            RetryAfter[book.Id]=Environment.TickCount64+(long)delay.TotalMilliseconds;
            return null;
        }
        finally { if(request==generation)Running.Remove(book.Id); }
    }
    public static bool CanFetch(string url,[System.Diagnostics.CodeAnalysis.NotNullWhen(true)] out Uri? uri)=>
        Uri.TryCreate(url,UriKind.Absolute,out uri)&&uri.Scheme=="https"&&uri.IsDefaultPort&&uri.UserInfo==""&&
            uri.Host is ("t1.nhentai.net" or "t2.nhentai.net" or "t3.nhentai.net" or "t4.nhentai.net" or "t.nhentai.net"
                or "static.tnlycdn.com" or "www.toongod.org" or "toonily.com");
    static async Task<BitmapSource?> GetCover(Book b,long requestId)
    {
        if (File.Exists(b.CoverFile))
        {
            await Disk.WaitAsync();
            try { return await Task.Run(()=>Decode(File.ReadAllBytes(b.CoverFile),288)); }
            finally { Disk.Release(); }
        }
        if(b.ParentId is long parentId)return await Cover(new Book{Id=parentId,Cover=b.Cover});
        if (!Online || !CanFetch(b.Cover,out var uri))return null;
        await Network.WaitAsync();
        try
        {
            if (requestId!=generation||!Online||Cooldown.Blocked(uri.Host,Environment.TickCount64)) return null;
            using var request = new HttpRequestMessage(HttpMethod.Get,uri);
            request.Headers.UserAgent.ParseAdd($"TomekiDesktop/{typeof(Images).Assembly.GetName().Version} (https://github.com/rynlorixw/Tomeki)");
            using var response = await Http.SendAsync(request);
            if(response.StatusCode==System.Net.HttpStatusCode.TooManyRequests){
                Cooldown.Record(uri.Host,response.Headers.RetryAfter,Environment.TickCount64,DateTimeOffset.UtcNow);
                return null;
            }
            response.EnsureSuccessStatusCode();
            var bytes=await response.Content.ReadAsByteArrayAsync();
            if(requestId!=generation)return null;
            var image=await Task.Run(()=>Decode(bytes,360));
            var tmp=b.CoverFile+"."+Guid.NewGuid().ToString("N");
            try{
                await File.WriteAllBytesAsync(tmp,bytes);
                // Never replace a restored or manually chosen cover with an older request.
                if(requestId!=generation||!Online||File.Exists(b.CoverFile))return null;
                File.Move(tmp,b.CoverFile);
                return image;
            }
            finally{File.Delete(tmp);}
        }
        finally { Network.Release(); }
    }
}


