using System.Net.Http;
using System.Text.Json;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Text.RegularExpressions;

namespace Tomeki;

internal sealed class Preferences
{
    static string FileName => Path.Combine(Store.Root,"Settings.json");
    public static readonly string[] Types=["Manga","Manhwa","Manhua","Doujinshi","Adult manhwa","Other comics"];
    public static readonly Dictionary<long,string> Android=Load<Dictionary<long,string>>("AndroidTypes.json");
    public HashSet<string> Hidden {get;set;}=[];
    public bool Icons {get;set;}=true;
    public bool ListView {get;set;}
    public double Left {get;set;}
    public double Top {get;set;}
    public double Width {get;set;}
    public double Height {get;set;}
    public bool Maximized {get;set;}
    public string Sort {get;set;}="Recent activity";
    [System.Text.Json.Serialization.JsonExtensionData] public Dictionary<string,JsonElement>? Extra { get;set; }
    public bool FitWidth {get;set;}
    public bool Motion {get;set;}=true;
    public bool FollowWindowsMotion {get;set;}=true;
    public bool SidebarHidden {get;set;}
    public int Density {get;set;}=173;
    public string Browser {get;set;}="Windows default";
    public static T Load<T>(string name) where T:new()
    {
        string path=Path.Combine(Store.Root,name);
        if(!File.Exists(path))return new();
        try{return JsonSerializer.Deserialize<T>(File.ReadAllText(path))??new();}
        catch(JsonException){return new();}
    }
    public void Save()
    {
        File.WriteAllText(FileName+".new",JsonSerializer.Serialize(this));
        File.Move(FileName+".new",FileName,true);
    }
}

internal static class SiteArt
{
    static readonly HttpClient Http=new(new HttpClientHandler{AllowAutoRedirect=false,UseCookies=false})
        {Timeout=TimeSpan.FromSeconds(6),MaxResponseContentBufferSize=1024*1024};
    static readonly SemaphoreSlim Limit=new(3);
    static readonly Dictionary<string,Task<BitmapSource?>> Pending=new();
    static readonly Dictionary<string,string> Sites=new(){
        ["NHentai"]="nhentai.net",["ToonGod"]="toongod.org",["Toonily"]="toonily.com",
        ["Comick"]="comick.io",["Qi Scans"]="qimanga.com",["Reset Scans"]="reset-scans.xyz",
        ["Toonkotsu"]="toonkotsu.com",["Mangadot"]="mangadot.net",
        ["MangaFire"]="mangafire.to",["Asura Scans"]="asurascans.com",["MangaDex"]="mangadex.org",
        ["Drake Scans"]="drakecomic.net",["Thunder Scans"]="en-thunderscans.com",["Rolia Scan"]="roliascan.com",
        ["Hive Scans"]="hivetoons.org",["ManhuaRMTL"]="manhuarmtl.com",["Flame Comics"]="flamecomics.xyz",
        ["Vortex Scans"]="vortexscans.org",["RizzComic"]="rizzfables.com",["Comix"]="comix.li",
        ["ManhuaUS"]="manhuaus.com",["ManhuaPlus"]="manhuaplus.com"
    };
    static BitmapSource Decode(byte[] bytes)
    {
        var image=ReadImage(bytes);
        if(image.PixelWidth<8 || image.PixelHeight<8)throw new InvalidDataException("Placeholder");
        var small=new FormatConvertedBitmap(image,PixelFormats.Bgra32,null,0);
        var pixels=new int[small.PixelWidth*small.PixelHeight];
        small.CopyPixels(pixels,small.PixelWidth*4,0);
        if(!pixels.Any(p=>(p>>>24)>48) || pixels.All(p=>p==pixels[0]))throw new InvalidDataException("Empty icon");
        return image;
    }
    static BitmapSource ReadImage(byte[] bytes)
    {
        if(bytes.Length<16)throw new InvalidDataException();
        if(bytes[0]==0 && bytes[1]==0 && bytes[2]==1)
        {
            using var input=new MemoryStream(bytes);
            var ico=new IconBitmapDecoder(input,BitmapCreateOptions.PreservePixelFormat,BitmapCacheOption.OnLoad);
            var frame=ico.Frames.OrderBy(f=>Math.Abs(f.PixelWidth-40)).First();
            frame.Freeze();return frame;
        }
        return Images.Decode(bytes,56);
    }
    public static void Reset()=>Pending.Clear();
    internal static BitmapSource? Bundled(string host)
    {
        var key="Sites.site_"+host.Replace('.','_').Replace('-','_')+".png";
        using var input=typeof(SiteArt).Assembly.GetManifestResourceStream(key);
        if(input==null)return null;
        using var bytes=new MemoryStream();
        input.CopyTo(bytes);
        return Decode(bytes.ToArray());
    }
    internal static int CheckBundled()
    {
        foreach(var site in Sites)
            if(Bundled(site.Value)==null)throw new InvalidDataException("Missing site icon for "+site.Key);
        return Sites.Count;
    }
    // Some sites link a versioned PNG from their header. Only use the same HTTPS origin.
    static async Task<List<Uri>> Discover(string host)
    {
        var root=new Uri("https://"+host+"/");
        var icons=new List<Uri>();
        try
        {
            using var response=await Http.GetAsync(root);
            if(!response.IsSuccessStatusCode || response.Content.Headers.ContentType?.MediaType!="text/html")return icons;
            var html=await response.Content.ReadAsStringAsync();
            html=html[..Math.Min(html.Length,98304)];
            foreach(Match tag in Regex.Matches(html,@"<link\b[^>]{1,1200}>",RegexOptions.IgnoreCase,TimeSpan.FromMilliseconds(100)))
            {
                string Attr(string key)=>Regex.Match(tag.Value,"\\s"+key+"\\s*=\\s*['\"]([^'\"]+)['\"]",RegexOptions.IgnoreCase).Groups[1].Value;
                if(!Attr("rel").EndsWith("icon",StringComparison.OrdinalIgnoreCase))continue;
                string href=System.Net.WebUtility.HtmlDecode(Attr("href"));
                if(href!="" && Uri.TryCreate(root,href,out var icon) && icon.Scheme=="https" &&
                    icon.Host==host && icon.IsDefaultPort && icon.UserInfo=="" && !icons.Contains(icon))
                    icons.Add(icon);
                if(icons.Count==2)break;
            }
        }
        catch(HttpRequestException){}
        catch(TaskCanceledException){}
        catch(RegexMatchTimeoutException){}
        return icons;
    }
    public static Task<BitmapSource?> Get(string site)
    {
        if (!Sites.TryGetValue(site,out var host))return Task.FromResult<BitmapSource?>(null);
        if(!Pending.TryGetValue(host,out var t))Pending[host]=t=Fetch(host);
        return t;
    }
    static async Task<BitmapSource?> Fetch(string host)
    {
        var local=Bundled(host);
        if(local!=null)return local;
        var file=Path.Combine(Store.Root,"SiteIcons",host+".img");
        await Limit.WaitAsync();
        try
        {
            if(File.Exists(file))try{return Decode(await File.ReadAllBytesAsync(file));}catch{}
            if(!Images.Online)return null;
            Directory.CreateDirectory(Path.GetDirectoryName(file)!);
            var candidates=new List<Uri>{new("https://"+host+"/favicon.ico")};
            for(int i=0;i<candidates.Count;i++)
            {
                if(!Images.Online)break;
                try
                {
                    using var response=await Http.GetAsync(candidates[i]);
                    if(response.StatusCode is System.Net.HttpStatusCode.Forbidden or System.Net.HttpStatusCode.TooManyRequests)break;
                    response.EnsureSuccessStatusCode();
                    if(response.Content.Headers.ContentType?.MediaType=="text/html")throw new InvalidDataException();
                    var bytes=await response.Content.ReadAsByteArrayAsync();
                    var icon=await Task.Run(()=>Decode(bytes));
                    await File.WriteAllBytesAsync(file,bytes);
                    return icon;
                }
                catch { }
                if(i==0 && Images.Online)
                {
                    candidates.AddRange(await Discover(host));
                    foreach(var path in new[]{"/apple-touch-icon.png","/favicon.png"})
                    {
                        var url=new Uri("https://"+host+path);
                        if(!candidates.Contains(url)) candidates.Add(url);
                    }
                }
            }
        }
        catch(IOException){}
        catch(UnauthorizedAccessException){}
        finally{Limit.Release();}
        return null;
    }
}

