using System.Text.Json;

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
