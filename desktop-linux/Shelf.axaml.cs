using System.Text.Json;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Media;
using Avalonia.Media.Imaging;
using Avalonia.Platform.Storage;
using Avalonia.Threading;

namespace Tomeki;

public partial class Shelf : Window
{
    readonly DispatcherTimer debounce = new() { Interval = TimeSpan.FromMilliseconds(150) };
    List<Book> books = [];
    HashSet<string> hidden = [];
    Dictionary<Book,string> index = [];
    Dictionary<string,byte[]> covers = [];
    Dictionary<long,Catalog.ProgressChange> changes = [];
    string? libraryDir;
    bool busy;

    public Shelf()
    {
        InitializeComponent();
        StatusFilter.ItemsSource = new[] {"All statuses"}.Concat(Store.Statuses).ToList();
        ViewFilter.ItemsSource = new[] {"All titles","Favorites","Unread","Downloaded","Differences"};
        Sort.ItemsSource = new[] {"Recent activity","Title A–Z","Recently added","Last read","Rating"};
        Sort.SelectedIndex = StatusFilter.SelectedIndex = ViewFilter.SelectedIndex = 0;
        debounce.Tick += (_,_) => Refresh();
        Search.TextChanged += (_,_) => { debounce.Stop(); debounce.Start(); };
        foreach(var box in new[] {StatusFilter,ViewFilter,Sort}) box.SelectionChanged += (_,_) => Refresh();
        Titles.SelectionChanged += (_,_) => ShowDetails();
        KeyDown += async (_,e) => {
            if (e.KeyModifiers != KeyModifiers.Control) return;
            if (e.Key == Key.F && Workspace.IsVisible) { Search.Focus(); Search.SelectAll(); e.Handled=true; }
            if (e.Key == Key.O && !busy) { e.Handled=true; await Pick(false); }
        };
        Closed += (_,_) => { debounce.Stop(); (Artwork.Source as Bitmap)?.Dispose(); };
    }

    async void OpenClick(object? sender,RoutedEventArgs e) => await Pick(false);
    async void CompareClick(object? sender,RoutedEventArgs e) => await Pick(true);
    void ResetClick(object? sender,RoutedEventArgs e) => Reset();

    async Task Pick(bool compare)
    {
        try {
            var files = await StorageProvider.OpenFilePickerAsync(new FilePickerOpenOptions {
                Title = compare ? "Compare Android reading progress" : "Open a library or comic",
                FileTypeFilter = [new FilePickerFileType(compare ? "Android backup" : "Tomeki files") {
                    Patterns = compare ? ["*.bak","*.zip"] : ["*.json","*.tomeki","*.bak","*.zip","*.cbz"]
                }]
            });
            if (files.FirstOrDefault()?.TryGetLocalPath() is {} path) await Load(path,compare);
        } catch (Exception e) { Inform(e.Message); }
    }

    internal async Task Load(string path,bool compare = false)
    {
        if (busy) return;
        if (compare && Path.GetExtension(path).ToLowerInvariant() is not (".bak" or ".zip")) { Inform("Choose a Tomeki Android backup."); return; }
        busy = true;
        OpenButton.IsEnabled = CompareButton.IsEnabled = false;
        Inform("Opening " + Path.GetFileName(path) + "…");
        try {
            if (!compare && Path.GetExtension(path).Equals(".cbz",StringComparison.OrdinalIgnoreCase)) {
                Inform("");
                await ComicReader.Open(this,path);
                return;
            }
            var dir = Path.GetFileName(path).Equals("Library.json",StringComparison.OrdinalIgnoreCase)
                ? Path.GetDirectoryName(Path.GetFullPath(path)) : null;
            if (compare) {
                var batch = await Task.Run(() => Catalog.Read(path,books,false,hidden));
                changes = batch.Conflicts.ToDictionary(x=>x.Local.Id);
                Reset();
                if (changes.Count>0) ViewFilter.SelectedIndex=4;
                Inform(changes.Count switch {
                    0 => "No progress differences for matching library titles.",
                    1 => "One title has different progress. Your library is unchanged.",
                    _ => $"{changes.Count:N0} titles have different progress. Select a title to compare."
                });
                return;
            }
            var data = await Task.Run(() => Catalog.View(path));
            var settings = dir == null ? null : Path.Combine(dir,"Settings.json");
            var types = dir == null ? null : Path.Combine(dir,"AndroidTypes.json");
            var prefs = File.Exists(settings) ? JsonSerializer.Deserialize<Preferences>(await File.ReadAllBytesAsync(settings)) : null;
            var kinds = File.Exists(types) ? JsonSerializer.Deserialize<Dictionary<long,string>>(await File.ReadAllBytesAsync(types)) : null;
            foreach (var b in data.Books) b.Kind = b.ResolveType(kinds?.GetValueOrDefault(b.Id));
            hidden = prefs?.Hidden ?? [];
            libraryDir = dir;
            books = data.Books;
            covers = data.Covers;
            changes.Clear();
            index = books.Where(x=>x.InLibrary && !hidden.Contains(x.TypeName)).ToDictionary(x=>x,ShelfQuery.Text);
            Welcome.IsVisible=false;
            Workspace.IsVisible=CompareButton.IsVisible=true;
            FileLabel.Text=Path.GetFileName(path)+"   ·   Read-only";
            Reset();
            Inform(index.Count==0 ? "This file has no visible saved titles. History-only entries stay hidden." : "");
        } catch (Exception e) { Inform("Could not open the file. " + e.Message); }
        finally { busy=false; OpenButton.IsEnabled=CompareButton.IsEnabled=true; }
    }

    void Inform(string text) { Notice.IsVisible=text.Length!=0; Message.Text=text; }

    void Reset()
    {
        Search.Text="";
        ViewFilter.SelectedIndex=StatusFilter.SelectedIndex=0;
        Refresh();
    }

    internal void Refresh()
    {
        debounce.Stop();
        IEnumerable<Book> source=index.Keys;
        if (ViewFilter.SelectedIndex==1) source=source.Where(b=>b.Favorite);
        if (ViewFilter.SelectedIndex==4) source=source.Where(b=>changes.ContainsKey(b.Id));
        var candidates=ShelfQuery.Filter(source,StatusFilter.SelectedIndex<=0 ? "All" : StatusFilter.SelectedItem!.ToString()!,
            unread:ViewFilter.SelectedIndex==2,downloaded:ViewFilter.SelectedIndex==3);
        var query=Search.Text?.Trim()??"";
        var results=ShelfQuery.Search(candidates,index,query.Split(' ',StringSplitOptions.RemoveEmptyEntries),Sort.SelectedItem!.ToString()!);
        CountLabel.Text=results.Count==1 ? "1 title" : $"{results.Count:N0} titles";
        Empty.IsVisible=results.Count==0;
        Suggestions.Children.Clear();
        if (Empty.IsVisible && query.Length>0) {
            foreach(var match in SearchSuggestions.Suggest(query,candidates.Select(x=>x.Title))) {
                var button=new Button {Content=new TextBlock { Text="Try “"+match+"”",TextTrimming=TextTrimming.CharacterEllipsis },MaxWidth=360};
                button.Click+=(_,_)=>{Search.Text=match;Refresh();};
                Suggestions.Children.Add(button);
            }
        }
        Titles.ItemsSource=results;
        if (results.Count>0) { Titles.SelectedIndex=0; Titles.ScrollIntoView(0); }
        else ShowDetails();
    }

    static Uri? Link(Book b) => Uri.TryCreate(b.Link,UriKind.Absolute,out var uri)
        && uri.Scheme is "https" or "http" && uri.Host.Length>0 && uri.UserInfo=="" ? uri : null;
    string? LocalBook(Book b) => libraryDir!=null && b.Offline ? Path.Combine(libraryDir,"Books",b.Id+".cbz") : null;

    void ShowDetails()
    {
        (Artwork.Source as Bitmap)?.Dispose();
        Artwork.Source=null;
        Details.IsVisible=Titles.SelectedItem is Book;
        if (Titles.SelectedItem is not Book book) return;
        Cover.Background=Brush.Parse(book.Tint);
        Initial.Text=book.Initial;
        try {
            if (covers.TryGetValue($"Covers/{book.Id}.img",out var bytes)) {
                using var stream=new MemoryStream(bytes);
                Artwork.Source=Bitmap.DecodeToWidth(stream,316);
            } else if (libraryDir!=null) {
                var file=new FileInfo(Path.Combine(libraryDir,"Covers",book.Id+".img"));
                if (file.Exists && file.Length<=16*1024*1024) {
                    using var stream=file.OpenRead();
                    Artwork.Source=Bitmap.DecodeToWidth(stream,316);
                }
            }
        } catch (Exception) { /* Missing or unsupported covers use the title initial. */ }
        Initial.IsVisible=Artwork.Source==null;
        BookTitle.Text=book.Title;
        Byline.Text=string.Join("  ·  ",new[]{book.Artist,book.Source}.Where(s=>!string.IsNullOrWhiteSpace(s)));
        Reading.Text=string.Join("  ·  ", new[]{book.Status,book.Caption}.Where(s=>s.Length>0).Distinct());
        LastRead.Text=book.Read is >0 and <=253402300799999 ? "Last read "+DateTimeOffset.FromUnixTimeMilliseconds(book.Read).ToLocalTime().ToString("d") : "";
        Tags.Text=book.Tags;
        Difference.Text=changes.GetValueOrDefault(book.Id)?.Summary??"";
        Cover.Height=Difference.Text.Length>0 ? 112 : 220;
        Cover.Width=Difference.Text.Length>0 ? 80 : 158;
        Initial.FontSize=Difference.Text.Length>0 ? 40 : 72;
        foreach(var label in new[]{Byline,LastRead,Tags,Difference}) label.IsVisible=!string.IsNullOrWhiteSpace(label.Text);
        bool local=File.Exists(LocalBook(book));
        Launch.IsVisible=local || Link(book)!=null;
        Launch.Content=local ? "Read comic" : "Open source";
        ToolTip.SetTip(Launch,local ? null : Link(book)?.Host);
    }

    async void LaunchClick(object? sender,RoutedEventArgs e)
    {
        if (Titles.SelectedItem is not Book book) return;
        try {
            var file=LocalBook(book);
            if (File.Exists(file)) await ComicReader.Open(this,file,book.Page);
            else if (Link(book) is {} uri && !await Launcher.LaunchUriAsync(uri)) Inform("Could not open the browser.");
        } catch (Exception ex) { Inform(ex.Message); }
    }
}
