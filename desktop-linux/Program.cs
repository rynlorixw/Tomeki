using Avalonia;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Styling;
using Avalonia.Themes.Fluent;

namespace Tomeki;

internal sealed class App : Application
{
    [STAThread]
    public static int Main(string[] args) => AppBuilder.Configure<App>().UsePlatformDetect()
        .WithInterFont().StartWithClassicDesktopLifetime(args);

    public override void Initialize()
    {
        RequestedThemeVariant = ThemeVariant.Dark;
        Styles.Add(new FluentTheme());
        Resources["SystemAccentColor"] = Avalonia.Media.Color.Parse("#F59BB2");
    }

    public override void OnFrameworkInitializationCompleted()
    {
        if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop) {
            var window = new Shelf();
            desktop.MainWindow = window;
            if (desktop.Args is ["--smoke", var folder])
                window.Opened += async (_, _) => await ShelfChecks.Run(window, folder, desktop);
            else if (desktop.Args is [var path])
                window.Opened += async (_, _) => await window.Load(path);
        }
        base.OnFrameworkInitializationCompleted();
    }
}
