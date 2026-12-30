using System.IO.Compression;
using System.Text.Json;

namespace Tomeki;

internal static class ArchiveChecks
{
    public static void VerifyArchives(string export, Action<bool,string> check)
    {
        // Smoke runs in an isolated library. Never create test covers outside that sandbox.
        if(!File.Exists(Path.Combine(Store.Root,"test-only")))throw new InvalidOperationException();
        var temp=new Book{Id=Catalog.NewId(),InLibrary=true,Title="Archive test",Status="Unsorted",Started="2026-03-04",Finished="2026-04-05"};
        var target=Path.Combine(export,"protected.tomeki");
        Catalog.Export(target,[temp],true,true);
        var original=File.ReadAllBytes(target);
        using(var huge=new FileStream(temp.CoverFile,FileMode.CreateNew,FileAccess.Write,FileShare.Read,4096,FileOptions.DeleteOnClose)){
            huge.SetLength(128L*1024*1024+1);
            try {Catalog.Export(target,[temp],true,true);throw new Exception("Oversized cover accepted");}
            catch(InvalidDataException){}
        }
        check(File.ReadAllBytes(target).SequenceEqual(original)&&Catalog.Read(target,[],true).Next.Single().Id==temp.Id,"Oversize export preserves previous backup");
        try{Catalog.Export(target,[temp,temp],true,true);throw new Exception("Duplicate IDs accepted");}
        catch(InvalidDataException){}
        check(File.ReadAllBytes(target).SequenceEqual(original),"Read-back failure preserves previous backup");
        var mobile=Path.Combine(export,"dates.bak");
        var other=new Book{Id=Catalog.NewId(),InLibrary=true,Title="Second title",Status="Reading",Rating=8};
        Catalog.Export(mobile,[temp,other],false,false);
        var batch=Catalog.Read(mobile,[],false);
        var restored=batch.Next.Single(b=>b.Id==temp.Id);
        check(restored.Started==temp.Started&&restored.Finished==temp.Finished,"Date-only mobile record");
        var duplicate=Catalog.Read(mobile,batch.Next,false);
        check(duplicate.NoChanges&&duplicate.Assets.Count==0,"Duplicate-only import retains no private sections");
        var partial=Catalog.Read(mobile,[other],false);
        using var filtered=new ZipArchive(new MemoryStream(partial.Assets.Single().Value));
        using var rows=JsonDocument.Parse(filtered.GetEntry("scrobbling")!.Open());
        check(rows.RootElement.EnumerateArray().Single().GetProperty("manga_id").GetInt64()==temp.Id,"Partial mobile import excludes skipped tracker records");
        check(!Catalog.MatchesFormat("private.bak",false,2) && !Catalog.MatchesFormat("private.json",false,1)
            && Catalog.MatchesFormat("library.BAK",false,1),"Reject ambiguous export formats");
        check(SearchSuggestions.Suggest("Naurto",["Naruto","Bleach"]).SequenceEqual(["Naruto"]),"Transposed title suggestion");
        var android=new Book{Id=Catalog.NewId(),Title="Sync example",Site="MANGA",InLibrary=true,
            Link="https://example.org/manga/12",AndroidUrl="/manga/12",Status="Re-reading",LastChapter=15,
            Page=11,Progress=.6,Read=123456,AndroidPosition=new AndroidResume(783,123400,.25,27)};
        var incoming=Path.Combine(export,"progress.bak");
        Catalog.Export(incoming,[android],false,false);
        using(var source=ZipFile.OpenRead(incoming)){
            using var tracker=JsonDocument.Parse(source.GetEntry("scrobbling")!.Open());
            check(tracker.RootElement[0].GetProperty("status").GetString()=="rereading","Canonical Android status");
        }
        var local=Catalog.Copy(android);
        local.Status="Reading";local.LastChapter=12;local.Page=1;local.Read=123410;local.Note="PC note";local.Kind="Manga";
        var preview=Catalog.Read(incoming,[local],false);
        check(preview.Conflicts.Single().IsNewer && preview.ResolveProgress([]).NoChanges && preview.Assets.Count==0,"Preview changes nothing by default");
        check(Catalog.Read(incoming,[local],false,new HashSet<string>{"Manga"}).Conflicts.Count==0,"Hidden titles excluded from preview");
        var merged=preview.ResolveProgress([local.Id]).Next.Single();
        check(merged.Status==android.Status && merged.LastChapter==15 && merged.Page==11 && merged.Note==local.Note &&
            merged.AndroidPosition==android.AndroidPosition && local.Page==1,"Apply selected Android history without replacing the PC record");
        check(Catalog.Read(incoming,[merged],false).Conflicts.Count==0,"Repeated progress imports are idempotent");
        Catalog.EditProgress(merged,null,12);
        check(merged.Progress==android.Progress,"Unchanged page retains the reading percentage");
        Catalog.EditProgress(merged,16,6);
        var reverse=Path.Combine(export,"pc-edited.bak");
        Catalog.Export(reverse,[merged],false,false);
        var edited=Catalog.Read(reverse,[],false).Next.Single();
        check(edited.LastChapter==16 && edited.Page==5 && edited.Progress==-1 && edited.AndroidPosition is {ChapterId:783,Scroll:0} &&
            edited.AndroidUrl==android.AndroidUrl && edited.Read>android.Read,"PC correction keeps the Android chapter identity");
        var older=Catalog.Read(incoming,[edited],false);
        check(!older.Conflicts.Single().IsNewer && older.ResolveProgress([]).Next.Single().Page==5,"Older progress requires explicit approval");
    }
}
