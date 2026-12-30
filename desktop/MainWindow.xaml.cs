using System.Diagnostics;
using System.Globalization;
using System.Runtime.InteropServices;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media.Animation;
using System.Windows.Threading;
using Microsoft.Win32;

namespace Tomeki;

public partial class MainWindow : Window
{
    readonly Preferences prefs=Preferences.Load<Preferences>("Settings.json");
    List<Book> books=Store.Load();
    List<Book> visible=[], results=[];
    readonly Dictionary<Book,string> index=new();
    HashSet<Book> duplicates=[];
    bool unreadOnly,downloadedOnly;
    string view="Library",group="",status="All",source="",tag="",kind="";
    static readonly string[] Sorts=["Recent activity","Recently added","Title A–Z","Last read","Rating"];
    readonly DispatcherTimer debounce=new(){Interval=TimeSpan.FromMilliseconds(85)};
    public static readonly DependencyProperty CardHeightProperty=DependencyProperty.Register(nameof(CardHeight),typeof(double),typeof(MainWindow),new PropertyMetadata(216d));
    public double CardHeight {get=>(double)GetValue(CardHeightProperty);set=>SetValue(CardHeightProperty,value);}
    public record Row(int Columns,List<Book> Books);
    int columns;
    string? drawnStatus;
    TextBlock? favoriteCount;
    Brush Accent=>(Brush)Resources["Peach"];
    Brush Muted=>(Brush)Resources["Muted"];
    static Visibility Show(bool yes)=>yes?Visibility.Visible:Visibility.Collapsed;
    [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr window,int attr,ref int value,int size);

    public MainWindow()
    {
        InitializeComponent();
        PreviewMouseDown+=(_,e)=>{if(busy)e.Handled=true;};
        SourceInitialized+=(_,_)=>{int yes=1;DwmSetWindowAttribute(new WindowInteropHelper(this).Handle,20,ref yes,4);};
        if(prefs.Width>=MinWidth && prefs.Height>=MinHeight)
        {
            WindowStartupLocation=WindowStartupLocation.Manual;
            Width=Math.Min(prefs.Width,SystemParameters.VirtualScreenWidth);
            Height=Math.Min(prefs.Height,SystemParameters.VirtualScreenHeight);
            Left=Math.Clamp(prefs.Left,SystemParameters.VirtualScreenLeft,SystemParameters.VirtualScreenLeft+SystemParameters.VirtualScreenWidth-120);
            Top=Math.Clamp(prefs.Top,SystemParameters.VirtualScreenTop,SystemParameters.VirtualScreenTop+SystemParameters.VirtualScreenHeight-80);
            if(prefs.Maximized)WindowState=WindowState.Maximized;
        }
        else
        {
            Width=Math.Min(Width,SystemParameters.WorkArea.Width*.95);
            Height=Math.Min(Height,SystemParameters.WorkArea.Height*.95);
            prefs.ListView=File.Exists(Path.Combine(Store.Root,"list"));
        }
        Closing+=(_,e)=>{
            if(busy){e.Cancel=true;return;}
            var r=RestoreBounds;
            prefs.Left=r.Left;prefs.Top=r.Top;prefs.Width=r.Width;prefs.Height=r.Height;
            prefs.Maximized=WindowState==WindowState.Maximized;
            Try(prefs.Save);
        };
        debounce.Tick+=(_,_)=>{debounce.Stop(); Refresh();};
        Reindex();
    }
    void Try(Action job)
    {
        try{job();}catch(Exception ex){MessageBox.Show(this,ex.Message,"Tomeki",MessageBoxButton.OK,MessageBoxImage.Warning);}
    }
    static string[] Split(string value)=>value.Split(',',StringSplitOptions.RemoveEmptyEntries|StringSplitOptions.TrimEntries).Distinct(StringComparer.OrdinalIgnoreCase).ToArray();
    void Reindex()
    {
        index.Clear();
        visible=books.Where(b=>b.InLibrary&&!prefs.Hidden.Contains(b.TypeName)).ToList();
        foreach(var b in visible)index[b]=ShelfQuery.Text(b);
        duplicates=visible.SelectMany(b=>Catalog.Keys(b).Select(k=>(k,b))).GroupBy(x=>x.k).Where(g=>g.Count()>1).SelectMany(g=>g.Select(x=>x.b)).ToHashSet();
        Navigate();Refresh();
    }
    void Navigate()
    {
        Rail.Visibility=Show(!prefs.SidebarHidden);
        Nav.Children.Clear();Footer.Children.Clear();Groups.Children.Clear();
        void Item(Panel panel,string name,string icon,Action action,int? count=null,bool active=false)
        {
            var line=new DockPanel();
            var glyph=new TextBlock{Text=icon,Width=28,FontFamily=new FontFamily("Segoe Fluent Icons, Segoe MDL2 Assets"),FontSize=16,VerticalAlignment=VerticalAlignment.Center};
            line.Children.Add(glyph);
            if(count!=null){
                var n=new TextBlock{Text=count.Value.ToString("N0"),FontSize=12,VerticalAlignment=VerticalAlignment.Center,Foreground=active?Accent:Muted};
                DockPanel.SetDock(n,Dock.Right);line.Children.Add(n);
                if(panel==Nav&&name=="Favorites")favoriteCount=n;
            }
            line.Children.Add(new TextBlock{Text=name,TextTrimming=TextTrimming.CharacterEllipsis,Margin=new Thickness(0,0,5,0)});
            var btn=new Button{Style=(Style)Resources["Flat"],Content=line,HorizontalContentAlignment=HorizontalAlignment.Stretch,Margin=new Thickness(0,2,0,2),ToolTip=name};
            AutomationProperties.SetName(btn,name);
            if(active)AutomationProperties.SetItemStatus(btn,"Selected");
            if(active){btn.Background=(Brush)Resources["NavActiveBg"];btn.Foreground=Accent;}
            btn.Click+=(_,_)=>action();panel.Children.Add(btn);
        }
        Item(Nav,"Library","\uE8F1",()=>Go("Library"),visible.Count,view=="Library");
        Item(Nav,"Favorites","\uE734",()=>Go("Favorites"),visible.Count(x=>x.Favorite),view=="Favorites");
        foreach(var g in visible.SelectMany(x=>x.Collections).GroupBy(x=>x,StringComparer.OrdinalIgnoreCase).OrderBy(x=>x.Key))
            Item(Groups,g.Key,"\uE8B7",()=>Go("Collection",g.Key),g.Count(),view=="Collection"&&group==g.Key);
        Item(Groups,"New collection","\uE710",NewCollection);
        Item(Footer,"Library tools","\uE90F",()=>FileMenu(Footer,new()));
        Item(Footer,"Settings","\uE713",Settings);
    }
    void Go(string next,string category="")
    {
        view=next;group=category;status="All";source=kind=tag=Search.Text="";unreadOnly=downloadedOnly=false;
        Navigate();Refresh();
    }
    void Refresh()
    {
        debounce.Stop();
        var terms=Search.Text.Split(' ',StringSplitOptions.RemoveEmptyEntries);
        IEnumerable<Book> items=view switch {
            "Favorites"=>visible.Where(x=>x.Favorite),
            "Collection"=>visible.Where(x=>x.Collections.Contains(group,StringComparer.OrdinalIgnoreCase)),
            "Duplicates"=>duplicates,
            "Missing links"=>visible.Where(x=>!x.Offline&&!IsWeb(x.Link)),
            _=>visible
        };
        var candidates=ShelfQuery.Filter(items,status,kind,source,tag,unreadOnly,downloadedOnly);
        var previous=results;
        results=ShelfQuery.Search(candidates,index,terms,prefs.Sort);
        Heading.Text=group==""?view:group;
        Count.Text=results.Count.ToString("N0")+" titles";
        Order.Content=prefs.Sort+"  ⌄";
        int count=new[]{tag,source,kind}.Count(x=>x!="")+(unreadOnly?1:0)+(downloadedOnly?1:0);
        FilterText.Text=count>0?$"Filter · {count}":"Filter";
        Filter.Foreground=count>0?Accent:Muted;
        Empty.Visibility=Show(results.Count==0);
        Suggestions.Children.Clear();
        if(results.Count==0){
            bool first=visible.Count==0&&!books.Any(b=>b.InLibrary);
            EmptyImport.Visibility=Show(first);
            EmptyAction.Content=first?"Add title":visible.Count==0?"Open settings":Filtering?"Clear filters":"Show library";
            EmptyText.Text=first?"Start your library":visible.Count==0?"All saved types are hidden":Filtering?"No matching titles":view switch {
                "Favorites"=>"Use the star to save a favorite",
                "Duplicates"=>"No duplicates found",
                "Missing links"=>"All titles have links",
                _=>"No titles here"
            };
            if(terms.Length>0){
                foreach(var title in SearchSuggestions.Suggest(Search.Text,candidates.Select(b=>b.Title))){
                    var button=new Button{Margin=new Thickness(0,6,0,0),ToolTip=title,
                        Content=new TextBlock{Text="Try “"+title+"”",TextTrimming=TextTrimming.CharacterEllipsis}};
                    AutomationProperties.SetName(button,"Search for "+title);
                    button.Click+=(_,_)=>{Search.Text=title;Search.Focus();Search.SelectAll();Refresh();};
                    Suggestions.Children.Add(button);
                }
            }
        }
        if(drawnStatus!=status)BuildTabs();
        if(previous.SequenceEqual(results)&&Shelf.ItemsSource!=null)return;
        LayoutBooks(true);
        // ScrollIntoView forces an immediate row realization on every query. Let WPF batch layout.
        if(results.Count>0&&FindScroll(Shelf) is {VerticalOffset:>0} scroll)scroll.ScrollToTop();
    }
    void BuildTabs()
    {
        drawnStatus=status;
        if(Tabs.Children.Count==0){
            foreach(var s in new[]{"All"}.Concat(Store.Statuses)){
                var tab=new Button{Style=(Style)Resources["Tab"],Content=s,FontSize=13,Margin=new Thickness(0,0,17,0),Padding=new Thickness(1,8,1,10),BorderThickness=new Thickness(0,0,0,2)};
                tab.Click+=(_,_)=>{if(status!=s){status=s;Refresh();}};
                Tabs.Children.Add(tab);
            }
        }
        foreach(Button tab in Tabs.Children){
            bool active=(string)tab.Content==status;
            tab.Foreground=active?Accent:Muted;
            tab.BorderBrush=active?Accent:Brushes.Transparent;
            AutomationProperties.SetItemStatus(tab,active?"Selected":"");
            if(active && tab.IsLoaded && Motion)tab.BeginAnimation(OpacityProperty,Ease(.65,1,145));
        }
    }
    // Only inspect realized rows. A virtualized list can contain thousands of books.
    Book? ShelfAnchor()
    {
        if(FindScroll(Shelf) is not {VerticalOffset:>0} scroll)return null;
        foreach(var item in RealizedRows(scroll)){
            if(item.TranslatePoint(new Point(0,item.ActualHeight),scroll).Y<=1)continue;
            return item.DataContext switch {Row row=>row.Books[0],Book book=>book,_=>null};
        }
        return null;
    }
    static IEnumerable<ListBoxItem> RealizedRows(DependencyObject node)
    {
        if(node is VirtualizingStackPanel panel)return panel.Children.OfType<ListBoxItem>();
        for(int i=0;i<VisualTreeHelper.GetChildrenCount(node);i++){
            var rows=RealizedRows(VisualTreeHelper.GetChild(node,i));
            if(rows.Any())return rows;
        }
        return [];
    }
    int layoutVersion;
    void RestoreAnchor(Book? anchor)
    {
        int version=++layoutVersion;
        if(anchor==null)return;
        Dispatcher.BeginInvoke(DispatcherPriority.Loaded,()=>{
            if(version!=layoutVersion)return;
            int index=results.IndexOf(anchor);
            if(index>=0)Shelf.ScrollIntoView(Shelf.Items[prefs.ListView?index:index/columns]);
        });
    }
    void LayoutBooks(bool force,Book? anchor=null)
    {
        double width=Math.Max(200,Shelf.ActualWidth-18);
        int n=Math.Max(1,(int)(width/Math.Clamp(prefs.Density,133,246)));
        CardHeight=Math.Floor((width/n-20)*1.38);
        if(!force && (columns==n||prefs.ListView))return;
        if(!force)anchor=ShelfAnchor();
        columns=n;
        GridMode.Foreground=prefs.ListView?Muted:Accent;ListMode.Foreground=prefs.ListView?Accent:Muted;
        AutomationProperties.SetItemStatus(GridMode,prefs.ListView?"":"Selected");
        AutomationProperties.SetItemStatus(ListMode,prefs.ListView?"Selected":"");
        Shelf.ItemTemplate=(DataTemplate)Resources[prefs.ListView?"Line":"ShelfRow"];
        Shelf.ItemsSource=prefs.ListView?results:results.Chunk(n).Select(c=>new Row(n,c.ToList())).ToList();
        RestoreAnchor(anchor);
    }
    void ResizeShelf(object s,SizeChangedEventArgs e){if(IsInitialized)LayoutBooks(false);}
    void ViewMode(object s,RoutedEventArgs e){
        if(prefs.ListView==(s==ListMode))return;
        var anchor=ShelfAnchor();
        prefs.ListView=s==ListMode;
        LayoutBooks(true,anchor);
    }
    void ToggleRail(object s,RoutedEventArgs e){prefs.SidebarHidden=!prefs.SidebarHidden;Navigate();}
    bool Filtering=>status!="All"||source!=""||kind!=""||tag!=""||unreadOnly||downloadedOnly||!string.IsNullOrWhiteSpace(Search.Text);
    void Reset(object s,RoutedEventArgs e)
    {
        if(visible.Count==0){if(books.Any(b=>b.InLibrary))Settings();else Editor(null);}
        else if(Filtering)Go(view,group);
        else Go("Library");
    }
    void ImportFirst(object s,RoutedEventArgs e)=>Import(null,false);
    void Query(object s,TextChangedEventArgs e)
    {
        if(!IsInitialized)return;
        Hint.Visibility=Show(Search.Text.Length==0);Clear.Content=Search.Text.Length==0?"Ctrl F":"✕";
        AutomationProperties.SetName(Clear,Search.Text.Length==0?"Focus search":"Clear search");
        debounce.Stop();debounce.Start();
    }
    void ClearQuery(object s,RoutedEventArgs e){Search.Clear();Search.Focus();}
    bool Motion=>prefs.Motion && (!prefs.FollowWindowsMotion || SystemParameters.ClientAreaAnimation)
        && !SystemParameters.HighContrast;
    static DoubleAnimation Ease(double from,double to,int ms)=>new(from,to,TimeSpan.FromMilliseconds(ms)){
        EasingFunction=new CubicEase{EasingMode=EasingMode.EaseOut},FillBehavior=FillBehavior.Stop
    };
    void CoverHover(object sender,MouseEventArgs e)
    {
        if(sender is not Border {Background:ImageBrush brush} box)return;
        if(!Motion){brush.RelativeTransform=Transform.Identity;return;}
        if(brush.RelativeTransform is not ScaleTransform scale || scale.IsFrozen)
            brush.RelativeTransform=scale=new ScaleTransform(1,1,.5,.5);
        double target=box.IsMouseOver?1.035:1;
        var tween=Ease(scale.ScaleX,target,box.IsMouseOver?165:200);
        scale.ScaleX=scale.ScaleY=target;
        scale.BeginAnimation(ScaleTransform.ScaleXProperty,tween);
        scale.BeginAnimation(ScaleTransform.ScaleYProperty,tween);
    }
    void LoadCover(object sender,RoutedEventArgs e)=>Paint((Border)sender);
    void ChangeCover(object sender,DependencyPropertyChangedEventArgs e){if(sender is Border {IsLoaded:true} b)Paint(b);}
    void ReleaseCover(object sender,RoutedEventArgs e)=>((Border)sender).Background=null;
    async void Paint(Border box)
    {
        box.Background=null;
        if(box.DataContext is not Book book)return;
        var image=await Images.Cover(book);
        if(box.IsLoaded&&box.DataContext==book&&image!=null)box.Background=new ImageBrush(image){Stretch=Stretch.UniformToFill};
    }
    void RefreshLogo(object s,DependencyPropertyChangedEventArgs e){if(s is Image {IsLoaded:true})Logo(s,new());}
    async void Logo(object s,RoutedEventArgs e)
    {
        var img=(Image)s;img.Source=null;img.Visibility=Visibility.Collapsed;
        if(!prefs.Icons||img.DataContext is not Book b)return;
        try{var icon=await SiteArt.Get(b.Source);if(img.DataContext==b&&icon!=null){img.Source=icon;img.Visibility=Visibility.Visible;}}catch(IOException){}
    }
    void Menu(FrameworkElement anchor,IEnumerable<(string label,Action choose)> choices,string current="")
    {
        var menu=new ContextMenu{Style=(Style)Resources["DarkMenu"],PlacementTarget=anchor,Placement=anchor is Button?PlacementMode.Bottom:PlacementMode.MousePoint,MaxHeight=480};
        foreach(var (name,action) in choices){
            var item=new MenuItem{Header=name,IsChecked=name==current,Style=(Style)Resources["MenuChoice"]};
            item.Click+=(_,_)=>Try(action);menu.Items.Add(item);
        }
        menu.IsOpen=true;
    }
    void Pick(FrameworkElement anchor,IEnumerable<string> options,string active,Action<string> change)=>
        Menu(anchor,options.Select<string,(string,Action)>(x=>(x,()=>change(x))),active);
    void SortMenu(object s,RoutedEventArgs e)=>Pick(Order,Sorts,prefs.Sort,x=>{prefs.Sort=x;Refresh();});
    void Context(object s,MouseButtonEventArgs e){e.Handled=true;Options(s,e);}
    static Book Target(object s)=>(Book)((FrameworkElement)s).DataContext;
    void Options(object s,RoutedEventArgs e)
    {
        var b=Target(s);
        Menu((FrameworkElement)s,[(b.Offline && File.Exists(b.Archive)?"Read comic":"Open in browser",()=>Open(b)),("Edit details    F2",()=>Editor(b)),(b.Favorite?"Remove favorite":"Add to favorites",()=>_ = Favorite(b)),
            ("Change status",()=>StatusPick(s,e)),("Copy link",()=>Clipboard.SetText(b.Link)),("Remove from library",()=>Remove(b))]);
    }
    void StatusPick(object s,RoutedEventArgs e)
    {
        var b=Target(s);Pick((FrameworkElement)s,Store.Statuses,b.Status,x=>_ = ChangeStatus(b,x));
    }
    async void Star(object s,RoutedEventArgs e){
        var book=Target(s);
        if(!busy && Motion && !book.Favorite && s is Button button){
            var scale=new ScaleTransform();
            button.RenderTransformOrigin=new Point(.5,.5);
            button.RenderTransform=scale;
            var tween=Ease(.86,1,155);
            scale.BeginAnimation(ScaleTransform.ScaleXProperty,tween);
            scale.BeginAnimation(ScaleTransform.ScaleYProperty,tween);
        }
        await Favorite(book);
    }
    Task Favorite(Book b)=>QuickUpdate(b,!b.Favorite,b.Status);
    Task ChangeStatus(Book b,string next)=>QuickUpdate(b,b.Favorite,next);
    Task QuickUpdate(Book b,bool favorite,string next)=>Run(async()=>{
        var old=(b.Favorite,b.Status);
        if(old==(favorite,next)||!index.ContainsKey(b))return;
        void Set(bool star,string state){
            b.SetReadingState(star,state);
            if(favoriteCount!=null&&favorite!=old.Favorite)favoriteCount.Text=visible.Count(x=>x.Favorite).ToString("N0");
        }
        // Neither field affects the search index, sort keys or collection membership.
        Set(favorite,next);
        try{await Task.Run(()=>Store.Save(books));}
        catch{Set(old.Favorite,old.Status);Refresh();throw;}
        if((view=="Favorites"&&!favorite)||(status!="All"&&status!=next)){
            var scroll=FindScroll(Shelf);
            var offset=scroll?.VerticalOffset??0;
            Refresh();
            scroll?.ScrollToVerticalOffset(offset);
        }
    },quick:true);
    void Remove(Book b)
    {
        if(Confirm($"Remove “{b.Title}” from your library? Your files and reading record will stay on this PC."))Modify(b,x=>x.InLibrary=false);
    }
    bool Confirm(string text)=>MessageBox.Show(this,text,"Tomeki",MessageBoxButton.YesNo,MessageBoxImage.Question,MessageBoxResult.No)==MessageBoxResult.Yes;
    void Modify(Book b,Action<Book> change)
    {
        var c=Catalog.Copy(b);change(c);Commit(books.Select(x=>x==b?c:x).ToList());
    }
    void Commit(List<Book> next)
    {
        var scroll=FindScroll(Shelf);
        var offset=scroll?.VerticalOffset??0;
        Store.Save(next);books=next;Reindex();
        scroll?.ScrollToVerticalOffset(offset);
    }
    static ScrollViewer? FindScroll(DependencyObject node)
    {
        if(node is ScrollViewer scroll)return scroll;
        for(int i=0;i<VisualTreeHelper.GetChildrenCount(node);i++)
            if(FindScroll(VisualTreeHelper.GetChild(node,i)) is {} child)return child;
        return null;
    }
    void Launch(object s,RoutedEventArgs e)=>Try(()=>Open(Target(s)));
    void Open(Book b)
    {
        if(b.Offline && File.Exists(b.Archive)){
            if(busy)return;
            var reader=new ComicReader(this,b);
            reader.ShowDialog();
            if(reader.LastViewed is int page && (b.Read==0 || page!=b.Page))
                Modify(b,x=>{
                    x.Page=page;
                    x.Progress=(double)(page+1)/x.Pages;
                    x.Read=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
                });
            return;
        }
        if(!IsWeb(b.Link)){Editor(b);Error.Text="Add a web address first.";return;}
        Process.Start(BrowserLaunch(prefs.Browser,b.Link));
    }

    static bool IsWeb(string url)=>Uri.TryCreate(url,UriKind.Absolute,out var u)&&u.Scheme is "https" or "http" && u.UserInfo=="";
    static ProcessStartInfo BrowserLaunch(string browser,string url)
    {
        if(!IsWeb(url))throw new ArgumentException("Use an HTTP or HTTPS address.");
        if(browser=="Windows default")return new ProcessStartInfo(url){UseShellExecute=true};
        var exe=browser switch
        {
            "Floorp"=>Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),"Ablaze Floorp","floorp.exe"),
            "Helium"=>Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),"imput","Helium","Application","chrome.exe"),
            _=>throw new InvalidOperationException("Choose a browser in Tomeki Settings.")
        };
        return new ProcessStartInfo(exe){UseShellExecute=false,ArgumentList={new Uri(url).AbsoluteUri}};
    }

    Action? apply;
    bool busy;
    UIElement? returnFocus;
    void PanelFor(string title,string action)
    {
        Fields.Children.Clear();Error.Text="";PanelTitle.Text=title;Apply.Content=action;
        if(!Overlay.IsVisible)returnFocus=Keyboard.FocusedElement as UIElement;
        Body.IsEnabled=false;Overlay.Visibility=Visibility.Visible;PanelScroll.ScrollToTop();Apply.Focus();
        DrawerSlide.BeginAnimation(TranslateTransform.XProperty,Motion?Ease(16,0,190):null);
        Overlay.BeginAnimation(OpacityProperty,Motion?Ease(.65,1,145):null);
    }
    void Dismiss(object s,RoutedEventArgs e){
        Overlay.Visibility=Visibility.Collapsed;Body.IsEnabled=true;apply=null;
        if(returnFocus is {IsVisible:true,IsEnabled:true})returnFocus.Focus();
        returnFocus=null;
    }
    void Submit(object s,RoutedEventArgs e)
    {
        try{apply?.Invoke();Dismiss(s,e);}catch(Exception ex){Error.Text=ex.Message;}
    }
    T Put<T>(T element) where T:FrameworkElement {Fields.Children.Add(element);return element;}
    void Label(string text)=>Put(new TextBlock{Text=text,TextWrapping=TextWrapping.Wrap,Foreground=Muted,Margin=new Thickness(0,10,0,5),FontSize=13});
    TextBox Input(string label,string text){Label(label);var input=Put(new TextBox{Text=text,Height=40});AutomationProperties.SetName(input,label);return input;}
    CheckBox Toggle(string title,bool value)=>Put(new CheckBox{Content=title,IsChecked=value});
    static void SetChoice(Button button,string label,string value)
    {
        button.Tag=value;
        AutomationProperties.SetName(button,label+", "+value);
        button.Content=new TextBlock{Text="⌄    "+value,TextTrimming=TextTrimming.CharacterEllipsis};
    }
    Button Choice(string label,string active,IEnumerable<string> choices,Action? picked=null)
    {
        Label(label);
        var button=Put(new Button{HorizontalContentAlignment=HorizontalAlignment.Left});
        SetChoice(button,label,active);
        button.Click+=(_,_)=>Pick(button,choices,(string)button.Tag,x=>{SetChoice(button,label,x);picked?.Invoke();});
        return button;
    }
    void Filters(object s,RoutedEventArgs e)
    {
        PanelFor("Filter titles","Apply filters");
        Button OptionsFor(string label,string active,IEnumerable<string> values)=>Choice(label,active==""?"Any":active,new[]{"Any"}.Concat(values.Where(v=>v!="").Distinct().Order()));
        var site=OptionsFor("Source",source,visible.Select(b=>b.Source));
        var type=OptionsFor("Type",kind,visible.Select(b=>b.TypeName));
        var tags=OptionsFor("Tag",tag,visible.SelectMany(b=>Split(b.Tags)));
        var unread=Toggle("Unread only",unreadOnly);
        var downloaded=Toggle("Downloaded only",downloadedOnly);
        Label(" ");var clear=Put(new Button{Content="Clear filters"});
        clear.Click+=(_,_)=>{kind=source=tag="";unreadOnly=downloadedOnly=false;Dismiss(s,e);Refresh();};
        static string Value(Button b)=>(string)b.Tag=="Any"?"":(string)b.Tag;
        apply=()=>{source=Value(site);kind=Value(type);tag=Value(tags);
            unreadOnly=unread.IsChecked==true;downloadedOnly=downloaded.IsChecked==true;Refresh();};
    }
    void Settings()
    {
        PanelFor("Settings","Save settings");
        var browser=Choice("Open links with",prefs.Browser,["Windows default","Floorp","Helium"]);
        Label("Cover size");
        var scale=Put(new Slider{Minimum=133,Maximum=246,TickFrequency=10,Value=prefs.Density,Margin=new Thickness(0,0,0,6)});
        if(!SystemParameters.HighContrast)scale.Style=(Style)Resources["CoverSize"];
        AutomationProperties.SetName(scale,"Cover size");
        var icons=Toggle("Show website icons",prefs.Icons);
        var motion=Choice("Animations",!prefs.Motion?"Off":prefs.FollowWindowsMotion?"Follow Windows":"On in Tomeki",
            ["Follow Windows","On in Tomeki","Off"]);
        var net=Toggle("Fetch missing covers online",Images.Online);
        Label("Visible library types");
        var checks=Preferences.Types.ToDictionary(t=>t,t=>Toggle(t,!prefs.Hidden.Contains(t)));
        apply=()=>{
            if(!checks.Values.Any(c=>c.IsChecked==true))throw new InvalidDataException("Choose at least one type.");
            var anchor=ShelfAnchor();
            prefs.Density=(int)scale.Value;prefs.Browser=(string)browser.Tag;prefs.Icons=icons.IsChecked==true;
            prefs.Motion=(string)motion.Tag!="Off";
            prefs.FollowWindowsMotion=(string)motion.Tag!="On in Tomeki";
            Images.SetOnline(net.IsChecked==true);
            prefs.Hidden=checks.Where(x=>x.Value.IsChecked!=true).Select(x=>x.Key).ToHashSet();
            prefs.Save();Shelf.ItemsSource=null;Reindex();
            RestoreAnchor(anchor);
        };
    }
    void NewCollection()
    {
        PanelFor("New collection","Create collection");
        var name=Input("Name","");name.Focus();
        var find=Input("Find a title to include","");
        var list=Put(new ListBox{Height=255,DisplayMemberPath="Title",Foreground=Brushes.White,ItemContainerStyle=null,SelectionMode=SelectionMode.Multiple});
        var chosen=new HashSet<Book>();
        bool loading=false;
        list.SelectionChanged+=(_,e)=>{if(!loading){foreach(Book b in e.AddedItems)chosen.Add(b);foreach(Book b in e.RemovedItems)chosen.Remove(b);}};
        void Find(){loading=true;var found=visible.Where(x=>index[x].Contains(find.Text,StringComparison.OrdinalIgnoreCase)).ToList();list.ItemsSource=found;foreach(var b in found.Where(chosen.Contains))list.SelectedItems.Add(b);loading=false;}
        find.TextChanged+=(_,_)=>Find();Find();
        apply=()=>{
            string n=name.Text.Trim();
            if(n==""||n.Contains(',')||chosen.Count==0)throw new InvalidDataException("Enter a name without commas and select at least one title.");
            var next=books.Select(b=>{
                if(!chosen.Contains(b))return b;
                var c=Catalog.Copy(b);c.Groups=b.Collections.Append(n).Distinct(StringComparer.OrdinalIgnoreCase).ToList();c.Category=string.Join(", ",c.Groups);return c;
            }).ToList();
            Commit(next);Go("Collection",n);
        };
    }
    void Add(object s,RoutedEventArgs e)=>Editor(null);
    void Editor(Book? existing,string url="")
    {
        var initial=existing??new Book{Id=Catalog.NewId(),InLibrary=true,Added=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),Status="Plan to read",Category=group,Kind=Preferences.Types.FirstOrDefault(t=>!prefs.Hidden.Contains(t))??"Manga"};
        PanelFor(existing==null?"Add title":"Edit details",existing==null?"Add to library":"Save changes");
        var title=Input("Title",initial.Title);
        var link=Input("Website URL",existing==null?url:initial.Link);
        var artist=Input("Artist or author",initial.Artist);
        var state=Choice("Reading status",initial.Status,Store.Statuses);
        var initialChapter=initial.LastChapter>0?initial.LastChapter.ToString(CultureInfo.InvariantCulture):"";
        var tracker=Input("Tracked chapter · whole number",initialChapter);
        var initialPage=((long)initial.Page+1).ToString(CultureInfo.InvariantCulture);
        var page=initial.AndroidPosition is {ChapterId:not 0} && !initial.Offline?Input("Resume page in the imported chapter",initialPage):null;
        if(page!=null)Label("Changing the tracked number does not change the chapter you resume on Android.");
        var favorite=Toggle("Favorite",initial.Favorite);
        bool pickedType=false;
        var series=Choice("Type",initial.TypeName,Preferences.Types,()=>pickedType=true);
        var category=Input("Collections · comma separated",string.Join(", ",initial.Collections));
        var tags=Input("Tags · comma separated",initial.Tags);
        if(existing==null){
            void SuggestType(){
                if(pickedType)return;
                var suggested=Book.SuggestedType("",link.Text.Trim(),tags.Text) ?? initial.TypeName;
                if(suggested!=(string)series.Tag)SetChoice(series,"Type",suggested);
            }
            link.TextChanged+=(_,_)=>SuggestType();
            tags.TextChanged+=(_,_)=>SuggestType();
            SuggestType();
        }
        var cover=Input("Cover URL",initial.Cover);
        byte[]? image=null;
        Label("Use an HTTPS image from a supported source, or choose a cover from your PC.");
        var preview=Put(new Image{Height=108,Visibility=Visibility.Collapsed,Margin=new Thickness(0,4,0,4)});
        var browse=Put(new Button{Content="Choose cover from PC…",Margin=new Thickness(0,6,0,0)});
        browse.Click+=(_,_)=>Try(()=>{
            var open=new OpenFileDialog{Filter="Cover images|*.png;*.jpg;*.jpeg;*.webp"};
            if(open.ShowDialog(this)!=true)return;
            if(new FileInfo(open.FileName).Length>10*1024*1024)throw new InvalidDataException("Choose an image smaller than 10 MiB.");
            var bytes=File.ReadAllBytes(open.FileName);
            preview.Source=Images.Decode(bytes,288);preview.Visibility=Visibility.Visible;
            cover.Text=initial.Cover;cover.IsReadOnly=true;
            image=bytes;browse.Content=Path.GetFileName(open.FileName);
        });
        var rating=Choice("Rating",initial.Rating.ToString(),Enumerable.Range(0,11).Select(i=>i.ToString()));
        var started=Input("Started · YYYY-MM-DD",initial.Started);
        var finished=Input("Finished · YYYY-MM-DD",initial.Finished);
        var notes=Input("Notes",initial.Note??"");
        title.Focus();
        apply=()=>{
            var address=link.Text.Trim();
            if(title.Text.Trim()=="" || (address!=""&&address!=initial.Link&&!IsWeb(address)))throw new InvalidDataException("Enter a title and use HTTP or HTTPS for the link.");
            foreach(var date in new[]{started.Text,finished.Text})if(date!=""&&!DateOnly.TryParseExact(date,"yyyy-MM-dd",CultureInfo.InvariantCulture,DateTimeStyles.None,out _))throw new InvalidDataException("Use YYYY-MM-DD or leave dates blank.");
            if(started.Text!=""&&finished.Text!=""&&string.CompareOrdinal(started.Text,finished.Text)>0)
                throw new InvalidDataException("The finish date cannot be earlier than the start date.");
            static int? EditedNumber(string? value,string original){
                if(value==null||value.Trim()==original)return null;
                if(!int.TryParse(value,NumberStyles.Integer,CultureInfo.InvariantCulture,out var number)||number<=0)
                    throw new InvalidDataException("Enter a positive whole number for the chapter or page.");
                return number;
            }
            int? newChapter=EditedNumber(tracker.Text,initialChapter),newPage=EditedNumber(page?.Text,initialPage);
            if(newPage!=null && address!=existing?.Link)
                throw new InvalidDataException("Keep the original website link when editing the Android resume page.");
            var b=Catalog.EditLink(initial,address);
            b.Title=title.Text.Trim();b.Artist=artist.Text.Trim();b.Status=(string)state.Tag;b.Favorite=favorite.IsChecked==true;b.Kind=(string)series.Tag;
            if(category.Text!=string.Join(", ",b.Collections)){b.Groups=Split(category.Text).ToList();b.Category=string.Join(", ",b.Groups);}
            b.Tags=tags.Text.Trim();b.Note=notes.Text;b.Started=started.Text;b.Finished=finished.Text;b.Rating=int.Parse((string)rating.Tag);
            var old=existing!=null&&existing.Link==address?null:books.FirstOrDefault(x=>x!=existing&&x.ParentId==null&&Catalog.Same(x,b));
            if(old!=null){
                if(!old.InLibrary&&Confirm($"Restore the existing record for {old.Title} with its saved progress?")){Modify(old,c=>c.InLibrary=true);return;}
                throw new InvalidDataException("Already saved as "+old.Title+". Edit that record instead.");
            }
            if(existing==null&&books.Any(x=>x.InLibrary&&x.Title.Equals(b.Title,StringComparison.OrdinalIgnoreCase))&&!Confirm("Another title has this name. Save a separate entry?"))throw new InvalidDataException("Title not added.");
            var newCover=cover.Text.Trim();
            bool changed=newCover!=(existing?.Cover??"");
            if(changed&&newCover!=""&&!Images.CanFetch(newCover,out _)){
                cover.Focus();cover.BringIntoView();
                throw new InvalidDataException("Unsupported cover address. Use an HTTPS image from ToonGod, Toonily or NHentai, or choose a cover from your PC.");
            }
            b.Cover=newCover;
            Catalog.EditProgress(b,newChapter,newPage);
            var backup=b.CoverFile+"."+Guid.NewGuid().ToString("N")+".previous";
            if(changed||image!=null){
                Images.Reset();
                if(File.Exists(b.CoverFile))File.Move(b.CoverFile,backup);
            }
            try{
                if(image!=null)Store.SaveCover(b,image);
                Commit(existing==null?[..books,b]:books.Select(x=>x==existing?b:x).ToList());
            }catch{
                if(File.Exists(backup))File.Move(backup,b.CoverFile,true);
                else if(image!=null)File.Delete(b.CoverFile);
                throw;
            }
            if(existing==null)Go("Library");
        };
    }
    void FileMenu(object s,RoutedEventArgs e)=>Menu((FrameworkElement)s,[
        ("Find duplicates",()=>Go("Duplicates")),("Missing links",()=>Go("Missing links")),("Import CBZ…",()=>ImportComic(null)),
        ("Import library…",()=>Import(null,false)),("Export library…",()=>Export(false)),
        ("Back up library…",()=>Export(true)),("Restore backup…",()=>Import(null,true)),("Settings",Settings)]);
    async Task Run(Func<Task> task,bool quick=false)
    {
        if(busy)return;
        busy=true;
        // Keep scroll, keyboard focus and the selected item's feedback visible during a quick save.
        if(!quick){IsEnabled=false;Mouse.OverrideCursor=Cursors.Wait;}
        try{await task();}catch(Exception ex){MessageBox.Show(this,ex.Message,"Tomeki");}
        finally{busy=false;if(!quick){IsEnabled=true;Mouse.OverrideCursor=null;}}
    }
    async void Export(bool desktop)
    {
        var save=new SaveFileDialog{FileName=desktop?"Tomeki Desktop":"Tomeki Library",Filter=desktop?"Desktop backup|*.tomeki":"Tomeki Mobile|*.bak|Library JSON|*.json"};
        if(save.ShowDialog(this)!=true)return;
        if(!Catalog.MatchesFormat(save.FileName,desktop,save.FilterIndex)){
            MessageBox.Show(this,"The file extension must match the selected format. Choose .bak for Android, .json for JSON, or .tomeki for a desktop backup.","Tomeki");
            return;
        }
        if(prefs.Hidden.Count>0&&!Confirm("This file will include hidden library types. Keep it private. Continue?"))return;
        if(desktop && Catalog.HasOriginal && !Confirm("A full desktop backup also includes original Android backups, which may contain private settings and community identity. Include them and continue?"))return;
        bool preserve=desktop;
        if(!desktop&&Catalog.HasOriginal&&save.FilterIndex==1){
            var consent=MessageBox.Show(this,"Include preserved Android backup sections? These may contain private settings and community identity. Choose No to export only library records.",
                "Tomeki",MessageBoxButton.YesNoCancel,MessageBoxImage.Question,MessageBoxResult.No);
            if(consent==MessageBoxResult.Cancel)return;
            preserve=consent==MessageBoxResult.Yes;
        }
        await Run(()=>Task.Run(()=>Catalog.Export(save.FileName,books,desktop,preserve)));
    }
    async void ImportComic(string? path)
    {
        if(path==null){
            var open=new OpenFileDialog{Filter="Comic book archive|*.cbz"};
            if(open.ShowDialog(this)!=true)return;
            path=open.FileName;
        }
        await Run(async()=>{
            var added=await Task.Run(()=>ComicMetadata.Import(path,books));
            try{
                if(!Confirm($"Add “{added.Title}” with {added.Pages} pages to your library?"))return;
                Commit([..books,added]);
                Go("Library");
            }finally{
                if(!books.Contains(added))ComicMetadata.Rollback(added);
            }
        });
    }
    async void Import(string? path,bool replace)
    {
        if(path==null){
            var open=new OpenFileDialog{Filter=replace?"Desktop backup|*.tomeki":"Library files|*.bak;*.zip;*.json;*.tomeki"};
            if(open.ShowDialog(this)!=true)return;
            path=open.FileName;
        }
        Catalog.Batch? batch=null;
        await Run(async()=>batch=await Task.Run(()=>Catalog.Read(path,books,replace,prefs.Hidden)));
        if(batch==null)return;
        var data=batch;
        if(data.Conflicts.Count>0){ReviewProgress(data);return;}
        if(data.NoChanges){MessageBox.Show(this,data.Message,"Tomeki");return;}
        if(!Confirm(data.Message))return;
        SaveImport(data);
    }
    async void SaveImport(Catalog.Batch data)
    {
        await Run(async()=>{
            Images.Reset();
            await Task.Run(()=>data.Save(books));
            Images.Reset();books=Store.Load();Reindex();Go("Library");
        });
    }
    void ReviewProgress(Catalog.Batch data)
    {
        PanelFor("Review progress","Apply import");
        Label(data.Message);
        Label("Select the Android updates you want. Unchecked titles keep their PC progress. A recovery copy is saved before changes.");
        var chosen=new HashSet<long>();
        var count=Put(new TextBlock{Foreground=Accent,Margin=new Thickness(0,8,0,8)});
        void UpdateCount()=>count.Text=$"{chosen.Count} of {data.Conflicts.Count} updates selected";
        const int pageSize=20;
        int offset=0;
        var rows=Put(new StackPanel());
        var nav=Put(new StackPanel{Orientation=Orientation.Horizontal,Margin=new Thickness(0,12,0,0)});
        var previous=new Button{Content="Previous"};
        var next=new Button{Content="Next",Margin=new Thickness(8,0,0,0)};
        nav.Children.Add(previous);nav.Children.Add(next);
        void ShowPage()
        {
            rows.Children.Clear();
            foreach(var change in data.Conflicts.Skip(offset).Take(pageSize)){
                var id=change.Local.Id;
                var update=new CheckBox{IsChecked=chosen.Contains(id),ToolTip=change.Local.Title,
                    Content=new TextBlock{Text=change.Local.Title,TextTrimming=TextTrimming.CharacterEllipsis}};
                AutomationProperties.SetName(update,"Use Android progress for "+change.Local.Title);
                AutomationProperties.SetHelpText(update,change.Summary);
                update.Checked+=(_,_)=>{chosen.Add(id);UpdateCount();};
                update.Unchecked+=(_,_)=>{chosen.Remove(id);UpdateCount();};
                rows.Children.Add(update);
                rows.Children.Add(new TextBlock{Text=change.Summary,TextWrapping=TextWrapping.Wrap,Foreground=Muted,
                    FontSize=13,Margin=new Thickness(2,0,0,10)});
            }
            previous.IsEnabled=offset>0;
            next.IsEnabled=offset+pageSize<data.Conflicts.Count;
            nav.Visibility=Show(data.Conflicts.Count>pageSize);
            PanelScroll.ScrollToTop();
            UpdateCount();
        }
        previous.Click+=(_,_)=>{offset-=pageSize;ShowPage();};
        next.Click+=(_,_)=>{offset+=pageSize;ShowPage();};
        ShowPage();
        apply=()=>{
            var resolved=data.ResolveProgress(chosen);
            if(!resolved.NoChanges)SaveImport(resolved);
        };
    }
    void DropFile(object s,DragEventArgs e)
    {
        if(apply!=null||busy)return;
        if(e.Data.GetData(DataFormats.FileDrop) is string[] {Length:1} files){
            if(Path.GetExtension(files[0]).Equals(".cbz",StringComparison.OrdinalIgnoreCase))ImportComic(files[0]);
            else Import(files[0],false);
        }
        else if(e.Data.GetData(DataFormats.Text) is string link&&IsWeb(link))Editor(null,link);
    }
    void Keys(object s,KeyEventArgs e)
    {
        if(busy){e.Handled=true;return;}
        if(e.Key==Key.Escape){if(apply!=null)Dismiss(s,e);else ClearQuery(s,e);e.Handled=true;return;}
        if(apply!=null){if(e.Key==Key.Enter&&Keyboard.Modifiers==ModifierKeys.Control)Submit(s,e);return;}
        if(e.Key==Key.F2&&Keyboard.FocusedElement is FrameworkElement {DataContext:Book b}){Editor(b);e.Handled=true;return;}
        if(e.Key==Key.Enter&&Search.IsKeyboardFocused){Refresh();if(results.Count>0)Try(()=>Open(results[0]));return;}
        if(Keyboard.Modifiers!=ModifierKeys.Control)return;
        switch(e.Key){
            case Key.F:Search.Focus();Search.SelectAll();break;
            case Key.N:Editor(null);break;
            case Key.B:ToggleRail(s,e);break;
            case Key.D1:ViewMode(GridMode,e);break;
            case Key.D2:ViewMode(ListMode,e);break;
            case Key.OemComma:Settings();break;
            case Key.O:Import(null,false);break;
            case Key.E:Export(false);break;
            default:return;
        }
        e.Handled=true;
    }
}


