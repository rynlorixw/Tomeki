using System.Windows.Controls;
using System.Windows.Input;

namespace Tomeki;

internal sealed class ComicReader : Window
{
    readonly Archive archive;
    readonly Button previous = new() { Content = "Previous", Padding = new Thickness(16,6,16,6) };
    readonly Button next = new() { Content = "Next", Padding = new Thickness(16,6,16,6) };
    readonly TextBlock position = new() { Margin = new Thickness(18,0,18,0), VerticalAlignment = VerticalAlignment.Center };
    readonly Image image = new() { Stretch = Stretch.Uniform };
    int page;
    bool loading, closed;
    public int? LastViewed { get; private set; }

    public ComicReader(Window owner, Book book)
    {
        Owner=owner; Title=book.Title+" · Tomeki";
        Width=Math.Min(960,SystemParameters.WorkArea.Width*.94);
        Height=SystemParameters.WorkArea.Height*.92;
        WindowStartupLocation=WindowStartupLocation.CenterOwner;
        Background=new SolidColorBrush(Color.FromRgb(21,20,25));
        Foreground=Brushes.White;
        var controls=new StackPanel {Orientation=Orientation.Horizontal,Margin=new Thickness(12),
            HorizontalAlignment=HorizontalAlignment.Center, Children={previous,position,next}};
        DockPanel.SetDock(controls,Dock.Bottom);
        Content=new DockPanel {Children={controls,image}};
        archive=new Archive(book.Archive);
        Loaded+=async (_,_)=>await Read(Math.Clamp(book.Page,0,archive.Count-1));
        previous.Click+=async (_,_)=>await Read(page-1);
        next.Click+=async (_,_)=>await Read(page+1);
        PreviewKeyDown+=async (_,e)=>{
            if(e.Key==Key.Escape)Close();
            if(e.Key is Key.Left or Key.PageUp){e.Handled=true;await Read(page-1);}
            if(e.Key is Key.Right or Key.PageDown){e.Handled=true;await Read(page+1);}
        };
        Closed+=(_,_)=>{closed=true;if(!loading)archive.Dispose();};
    }

    async Task Read(int target)
    {
        if(closed||loading||target<0||target>=archive.Count)return;
        loading=true;
        previous.IsEnabled=next.IsEnabled=false;
        page=target;
        position.Text=$"{page+1} / {archive.Count}";
        image.Source=null;
        try{
            var bitmap=await Task.Run(()=>Images.Decode(archive.Page(target),2000));
            if(!closed){image.Source=bitmap;LastViewed=page;}
        }catch(Exception){position.Text+="  ·  Cannot display page";}
        finally{
            loading=false;
            if(closed)archive.Dispose();
            previous.IsEnabled=page>0;
            next.IsEnabled=page+1<archive.Count;
        }
    }
}
