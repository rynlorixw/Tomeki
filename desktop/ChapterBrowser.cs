using System.Diagnostics;
using System.Net.Http;
using System.Text.Json;
using System.Text.RegularExpressions;
using Microsoft.Web.WebView2.Core;
using Microsoft.Web.WebView2.Wpf;

namespace Tomeki;

// One isolated browser per active transfer. Verification is completed by the reader.
internal sealed class ChapterBrowser : IDisposable
{
    static readonly HttpClient GalleryImages=new(new HttpClientHandler{UseCookies=false,AllowAutoRedirect=false}){
        Timeout=TimeSpan.FromSeconds(30),MaxResponseContentBufferSize=48*1024*1024};
    readonly WebView2 web=new();
    readonly Window window;
    readonly CancellationToken token;
    readonly Dictionary<string,Task<Stream?>> images=new();
    readonly Action<string> message;
    readonly string host;
    readonly bool sample;
    bool challenged;
    bool diagnostics=>!sample && File.Exists(Path.Combine(Store.Root,"test-only"));
    void Note(string text)
    {
        if(diagnostics)File.AppendAllText(Path.Combine(Store.Root,"test.log"),"\n"+text);
    }
    public ChapterBrowser(Window owner,Uri start,CancellationTokenSource cancel,Action<string> status,bool sample=false)
    {
        host=start.Host;
        this.sample=sample;
        token=cancel.Token;
        message=status;
        window=new Window{Owner=owner,Title="Tomeki  ·  "+host,Content=web,Width=690,Height=580,
            WindowStartupLocation=WindowStartupLocation.CenterOwner,ShowInTaskbar=false};
        window.Closing+=(_,e)=>{if(!disposed){cancel.Cancel();e.Cancel=true;window.Hide();}};
    }
    bool disposed;
    static async Task<Stream?> Capture(CoreWebView2WebResourceResponseView response)
    {
        try{return await response.GetContentAsync();}
        catch(System.Runtime.InteropServices.COMException){return null;}
        catch(InvalidOperationException){return null;}
    }
    static async Task Release(Task<Stream?> task)
    {
        try{(await task)?.Dispose();}catch(Exception){}
    }
    void ClearImages()
    {
        foreach(var task in images.Values)_=Release(task);
        images.Clear();
    }
    public void Dispose(){disposed=true;ClearImages();web.Dispose();window.Close();}
    public static bool Supported(string url)=>Uri.TryCreate(url,UriKind.Absolute,out var u) &&
        u.Scheme=="https" && u.UserInfo=="" && u.IsDefaultPort && u.Host switch
        {
            "nhentai.net" => Regex.IsMatch(u.AbsolutePath,@"^/g/[0-9]+/?$"),
            "www.toongod.org" or "toongod.org" or "toonily.com" or "www.toonily.com" =>
                Regex.IsMatch(u.AbsolutePath,@"^/(webtoon|serie|series)/[^/]+/[^/]+/?$"),
            _=>false
        };
    public async Task Init()
    {
        // WPF must attach the browser to a window before its controller can initialize.
        window.ShowActivated=false;
        window.Opacity=0;
        window.Show();
        window.Hide();
        window.Opacity=1;
        window.ShowActivated=true;
        var env=await CoreWebView2Environment.CreateAsync(null,Path.Combine(Store.Root,sample?"TestWeb":"DownloadBrowser"));
        token.ThrowIfCancellationRequested();
        var controller=env.CreateCoreWebView2ControllerOptions();
        controller.IsInPrivateModeEnabled=true;
        await web.EnsureCoreWebView2Async(env,controller);
        var core=web.CoreWebView2;
        core.Settings.AreDevToolsEnabled=false;
        core.Settings.AreDefaultScriptDialogsEnabled=false;
        core.Settings.IsWebMessageEnabled=false;
        core.Settings.AreHostObjectsAllowed=false;
        core.Settings.IsPasswordAutosaveEnabled=false;
        core.Settings.IsGeneralAutofillEnabled=false;
        core.NavigationCompleted+=(_,e)=>{
            if(!e.IsSuccess || e.HttpStatusCode>=400)Note($"Navigation {e.HttpStatusCode} {e.WebErrorStatus}");
        };
        core.NewWindowRequested+=(_,e)=>e.Handled=true;
        core.DownloadStarting+=(_,e)=>e.Cancel=true;
        core.PermissionRequested+=(_,e)=>e.State=CoreWebView2PermissionState.Deny;
        core.LaunchingExternalUriScheme+=(_,e)=>e.Cancel=true;
        core.NavigationStarting+=(_,e)=>{
            if(!Uri.TryCreate(e.Uri,UriKind.Absolute,out var u)||u.Scheme!="https"||
                !u.IsDefaultPort || u.UserInfo!="" || u.Host!=host)e.Cancel=true;
        };
        core.WebResourceResponseReceived+=(_,e)=>{
            if(e.Request.Uri==core.Source && e.Response.Headers.Contains("cf-mitigated"))
                challenged=e.Response.Headers.GetHeader("cf-mitigated")=="challenge";
            if(e.Response.StatusCode==200 && e.Response.Headers.Contains("Content-Type") && e.Response.Headers.GetHeader("Content-Type").StartsWith("image/",StringComparison.OrdinalIgnoreCase))
            {
                if(images.Remove(e.Request.Uri,out var old))_=Release(old);
                images[e.Request.Uri]=Capture(e.Response);
            }
        };
    }
    public CoreWebView2 Core=>web.CoreWebView2;
    async Task<string[]> Load(Uri url,string expression)
    {
        token.ThrowIfCancellationRequested();
        ClearImages();
        challenged=false;
        var ready=new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        void Loaded(object? sender,CoreWebView2DOMContentLoadedEventArgs e)=>ready.TrySetResult(true);
        Core.DOMContentLoaded+=Loaded;
        try{
            Core.Navigate(url.AbsoluteUri);
            await ready.Task.WaitAsync(TimeSpan.FromSeconds(35),token);
        }finally{Core.DOMContentLoaded-=Loaded;}
        var clock=Stopwatch.StartNew();
        bool verify=false;
        while(clock.Elapsed.TotalSeconds<(verify?150:18))
        {
            await Task.Delay(verify?900:320,token);
            string raw=await Core.ExecuteScriptAsync("(()=>{if(document.querySelector('#challenge-running,#challenge-stage,#cf-challenge-running,iframe[src*=\"challenges.cloudflare.com\"],script[src*=\"/cdn-cgi/challenge-platform/\"]') && !document.querySelector('.reading-content img,#thumbnail-container a,#image-container img') || /just a moment|security verification|verify you are human/i.test(document.title))return ['verify'];"+expression+"})()");
            var urls=JsonSerializer.Deserialize<string[]>(raw)??[];
            if(urls.Length==0 && !verify && !challenged && clock.Elapsed.TotalSeconds>3)
            {
                var text=JsonSerializer.Deserialize<string>(await Core.ExecuteScriptAsync("document.body?.innerText.slice(0,220)"))??"";
                challenged=Regex.IsMatch(text,"verify you|verification|checking your browser|just a moment|confirm you|captcha|human check|enable javascript and cookies|18 or older|adults only|date of birth",RegexOptions.IgnoreCase);
            }
            if(urls.Length==0 && challenged)urls=["verify"];
            if(urls.Length==0)continue;
            if(urls[0]=="verify"){
                if(!verify){
                    Note("Verification required");
                    message("Complete verification in the browser window.");
                    window.ShowInTaskbar=true;
                    window.Show();
                    window.Activate();
                    verify=true;
                }
                continue;
            }
            if(window.IsVisible)window.Hide();
            if(new Uri(Core.Source).AbsolutePath.TrimEnd('/')!=url.AbsolutePath.TrimEnd('/'))
                throw new InvalidDataException("The website redirected to a different page. Check the source link.");
            return urls;
        }
        if(diagnostics)Note("Page status "+await Core.ExecuteScriptAsync("JSON.stringify([location.protocol,document.images.length,document.body.innerText.length,document.querySelectorAll('#thumbnail-container a').length,document.querySelector('#main-frame-error .error-code')?.innerText])"));
        throw new InvalidDataException(verify?"Verification did not finish. Try again.":"No readable pages found. Check the chapter in your browser.");
    }

    const string ChapterScript="""
        const preferred=document.querySelectorAll('.reading-content img.wp-manga-chapter-img, .page-break img, #readerarea img, .chapter-content img');
        const pages=[...(preferred.length ? preferred : document.querySelectorAll('.reading-content img, .read-container img'))];
        if(!pages.length)return [];
        const urls=pages.map(img=>{
          const src=(img.getAttribute('data-src')||img.getAttribute('data-lazy-src')||img.getAttribute('data-original')||img.currentSrc||img.src||'').trim();
          if(!src||src.startsWith('data:'))return '';
          const url=new URL(src,location.href).href;
          img.loading='eager';
          if(img.src!==url)img.src=url;
          return url;
        });
        return urls.includes('')?[]:urls;
        """;
    const string GalleryScript="""
        return [...new Set([...document.querySelectorAll('#thumbnail-container a[href],a.gallerythumb[href]')].map(a=>a.href))];
        """;
    const string PageScript="""
        const img=document.querySelector('#image-container img, img#image');
        if(!img)return [];
        const src=img.currentSrc||img.src;
        return src.startsWith('https://') ? [src] : [];
        """;
    public async Task<Uri[]> Pages(Uri url)
    {
        bool gallery=host=="nhentai.net";
        var raw=await Load(url,gallery?GalleryScript:ChapterScript);
        if(raw.Length>2500 || raw.Distinct().Count()!=raw.Length)throw new InvalidDataException("Unexpected or repeated pages.");
        var pages=raw.Select(s=>new Uri(s)).ToArray();
        if(gallery)
        {
            var prefix=url.AbsolutePath.TrimEnd('/')+"/";
            for(int i=0;i<pages.Length;i++)
                if(pages[i].Host!=host || pages[i].AbsolutePath.TrimEnd('/')!=prefix+(i+1))
                    throw new InvalidDataException("Gallery page numbers are incomplete.");
        }
        return pages;
    }
    public async Task<byte[]> Page(Uri page)
    {
        var reader=page;
        if(host=="nhentai.net")page=new Uri((await Load(page,PageScript))[0]);
        if(page.Scheme!="https" || !page.IsDefaultPort || page.UserInfo!="" || page.IsLoopback || page.HostNameType!=UriHostNameType.Dns)
            throw new InvalidDataException("Unsupported page address.");
        bool cdn=host=="nhentai.net" && !sample && Regex.IsMatch(page.Host,@"^i[0-9]*\.nhentai\.net$") &&
            page.AbsolutePath.StartsWith("/galleries/") && page.IsDefaultPort;
        for(int i=0;i<(cdn?20:150);i++){
            token.ThrowIfCancellationRequested();
            if(images.Remove(page.AbsoluteUri,out var response)){
                using var stream=await response.WaitAsync(TimeSpan.FromSeconds(38),token);
                if(stream==null)
                {
                    if(cdn)break;
                    // Some browser responses have no exposed stream. Use only readable, loaded images.
                    var address=JsonSerializer.Serialize(page.AbsoluteUri);
                    var json=await Core.ExecuteScriptAsync("(()=>{const i=[...document.images].find(x=>x.src==="+address+"||x.currentSrc==="+address+"); if(!i?.complete||!i.naturalWidth||i.naturalWidth*i.naturalHeight>18000000)return null;const c=document.createElement('canvas');c.width=i.naturalWidth;c.height=i.naturalHeight;c.getContext('2d').drawImage(i,0,0);return c.toDataURL('image/png').split(',')[1]})()");
                    if(JsonSerializer.Deserialize<string>(json) is { Length:>0 and <67108864 } data)return Convert.FromBase64String(data);
                    break;
                }
                using var memory=new MemoryStream();
                var block=new byte[65536];
                int n;
                while((n=await stream.ReadAsync(block,token))>0){
                    if(memory.Length+n>48*1024*1024)throw new InvalidDataException("Page exceeds 48 MB.");
                    memory.Write(block,0,n);
                }
                return memory.ToArray();
            }
            await Task.Delay(160,token);
        }
        // A prefetched image may be present in WebView's memory cache without a response stream.
        // Fetch only the exact public image URL advertised by this reader page.
        if(cdn){
            using var request=new HttpRequestMessage(HttpMethod.Get,page);
            request.Headers.Referrer=reader;
            using var response=await GalleryImages.SendAsync(request,token);
            response.EnsureSuccessStatusCode();
            if(response.Content.Headers.ContentType?.MediaType?.StartsWith("image/")==true)
                return await response.Content.ReadAsByteArrayAsync(token);
        }
        throw new InvalidDataException("The site did not return a page image. Retry the download.");
    }
}
