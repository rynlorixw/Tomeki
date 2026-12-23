using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media.Animation;
using System.Windows.Media.Effects;
using System.Windows.Media.Imaging;

namespace Tomeki;

public partial class MainWindow
{
    bool selecting;
    readonly HashSet<Book> picks=new();
    bool Motion => prefs.Motion && !SystemParameters.HighContrast;
    void ZoomCover(object sender,MouseEventArgs e)
    {
        if(sender is not Border {Background:ImageBrush brush} box)return;
        AnimateCover(brush,box.IsMouseOver);
    }
    void AnimateCover(ImageBrush brush,bool over)
    {
        if(brush.RelativeTransform is not ScaleTransform scale || scale.IsFrozen)
            brush.RelativeTransform=scale=new ScaleTransform(1,1,.5,.5);
        double target=Motion && over ? 1.065 : 1;
        var anim=new DoubleAnimation(scale.ScaleX,target,TimeSpan.FromMilliseconds(175))
            { EasingFunction=new QuadraticEase{EasingMode=EasingMode.EaseOut},FillBehavior=FillBehavior.Stop };
        scale.ScaleX=scale.ScaleY=target;
        scale.BeginAnimation(ScaleTransform.ScaleXProperty,Motion?anim:null);
        scale.BeginAnimation(ScaleTransform.ScaleYProperty,Motion?anim:null);
    }

    void OverlayChanged(object sender,DependencyPropertyChangedEventArgs e)
    {
        Frost.Visibility=Visibility.Collapsed;
        Frost.Source=null;
        if(!(bool)e.NewValue || !Motion || RenderCapability.Tier<0x20000 || Library.ActualWidth<1)return;
        // Blur one small snapshot. No live effect on the virtualized book grid.
        int w=(int)Math.Min(340,Library.ActualWidth/4),h=(int)(w*Library.ActualHeight/Library.ActualWidth);
        if(w<1 || h<1 || h>420)return;
        var visual=new DrawingVisual { Effect=new BlurEffect {Radius=2,RenderingBias=RenderingBias.Performance} };
        using(var dc=visual.RenderOpen())
            dc.DrawRectangle(new VisualBrush(Library){Stretch=Stretch.Fill},null,new Rect(-2,-2,w+4,h+4));
        var frame=new RenderTargetBitmap(w,h,96,96,PixelFormats.Pbgra32);
        frame.Render(visual);frame.Freeze();
        Frost.Source=frame;
        Frost.Visibility=Visibility.Visible;
    }

    void SetSelection(bool enabled)
    {
        selecting=enabled;
        if(!enabled){foreach(var b in picks)b.Picked=false;picks.Clear();}
        SelectBooks.Content=enabled?"Cancel":"Select";
        Filters.Visibility=Show(!enabled);
        SelectionBar.Visibility=Show(enabled);
        SelectionCount.Text=picks.Count==0?"Choose books to move":$"{picks.Count} selected";
        MoveButton.IsEnabled=picks.Count>0;
    }
    void ToggleSelection(object sender,RoutedEventArgs e)=>SetSelection(!selecting);
    void Pick(Book b)
    {
        if(!picks.Add(b))picks.Remove(b);
        b.Picked=picks.Contains(b);
        SetSelection(true);
    }
    Book SeriesOf(Book b)=>b.ParentId is long id?books.FirstOrDefault(x=>x.Id==id)??b:b;
    bool SetStatus(IEnumerable<Book> targets,string value)
    {
        var parents=targets.Select(SeriesOf).ToHashSet();
        var changed=books.Where(b=>parents.Contains(b) || b.ParentId!=null && parents.Contains(SeriesOf(b)))
            .ToDictionary(b=>b,b=>b.Status);
        foreach(var b in changed.Keys)b.Status=value;
        dirty=true;
        if(!Flush())
        {
            foreach(var (b,previous) in changed)b.Status=previous;
            return false;
        }
        SetSelection(false);BuildNav();Refresh(false);
        return true;
    }
    void QuickStatus(object sender,MouseButtonEventArgs e)
    {
        if(sender is not Button { DataContext:Book b } button)return;
        e.Handled=true;
        if(selecting && !picks.Contains(b))Pick(b);
        Menu(button,Store.Statuses,b.Status,value=>SetStatus(selecting?picks:[b],value));
    }
    void MoveSelected(object sender,RoutedEventArgs e)=>
        Menu(MoveButton,Store.Statuses,"",value=>SetStatus(picks,value));
}
