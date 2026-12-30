using Avalonia;
using Avalonia.Controls;
using Avalonia.Input;
using Avalonia.Interactivity;
using Avalonia.Layout;
using Avalonia.Media;
using Avalonia.Media.Imaging;

namespace Tomeki;

internal sealed class ComicReader : Window
{
    readonly Archive archive;
    readonly Image image = new() {Stretch=Stretch.Uniform};
    readonly Button previous = new() {Content="Previous"};
    readonly Button next = new() {Content="Next"};
    readonly TextBlock position = new() {VerticalAlignment=VerticalAlignment.Center};
    bool loading;
    bool closed;
    int page;

    public static async Task Open(Window owner,string file,int start=0)
    {
        var source=await Task.Run(()=>new Archive(file));
        var reader=new ComicReader(source,Path.GetFileName(file),start);
        await reader.ShowDialog(owner);
    }

    ComicReader(Archive source,string name,int start)
    {
        archive=source;
        Width=850; Height=800; MinWidth=450; MinHeight=350;
        Title=name+" · Tomeki";
        Background=Brush.Parse("#151419");
        WindowStartupLocation=WindowStartupLocation.CenterOwner;
        var controls=new StackPanel {
            Orientation=Orientation.Horizontal, HorizontalAlignment=HorizontalAlignment.Center,
            Spacing=20, Margin=new Thickness(12), Children={previous,position,next}
        };
        DockPanel.SetDock(controls,Dock.Bottom);
        Content=new DockPanel { Children={controls,image} };
        Opened+=async (_,_)=>await Read(Math.Clamp(start,0,archive.Count-1));
        Closed+=(_,_)=>{
            closed=true;
            (image.Source as Bitmap)?.Dispose();
            if (!loading) archive.Dispose();
        };
        previous.Click+=async (_,_)=>await Read(page-1);
        next.Click+=async (_,_)=>await Read(page+1);
        // Arrow keys must reach the reader before button focus navigation consumes them.
        AddHandler(KeyDownEvent, OnReaderKey, RoutingStrategies.Tunnel);
    }

    async void OnReaderKey(object? sender,KeyEventArgs e)
    {
        if (e.Key is not (Key.Escape or Key.Left or Key.PageUp or Key.Right or Key.PageDown)) return;
        e.Handled=true;
        if (e.Key==Key.Escape) Close();
        else await Read(page + (e.Key is Key.Left or Key.PageUp ? -1 : 1));
    }

    async Task Read(int target)
    {
        if (closed || loading || target<0 || target>=archive.Count) return;
        loading=true;
        previous.IsEnabled=next.IsEnabled=false;
        page=target;
        position.Text=$"{page+1} / {archive.Count}";
        (image.Source as Bitmap)?.Dispose();
        image.Source=null;
        try {
            var bitmap=await Task.Run(()=>{
                using var stream=new MemoryStream(archive.Page(target));
                return Bitmap.DecodeToWidth(stream,1600);
            });
            if (closed) bitmap.Dispose(); else image.Source=bitmap;
        } catch(Exception) { position.Text+="  ·  Cannot display page"; }
        finally {
            loading=false;
            if (closed) archive.Dispose();
            previous.IsEnabled=page>0;
            next.IsEnabled=page+1<archive.Count;
        }
    }
}
