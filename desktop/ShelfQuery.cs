namespace Tomeki;

internal static class ShelfQuery
{
    public static string Text(Book b) => string.Join(' ', b.Title,b.Artist,b.Tags,b.Category,b.Source,b.Link,b.Id,b.Note);

    public static IEnumerable<Book> Filter(IEnumerable<Book> items, string status = "All", string kind = "",
        string source = "", string tag = "", bool unread = false, bool downloaded = false)
    {
        if (status != "All") items = items.Where(x => x.Status == status);
        if (kind != "") items = items.Where(x => x.TypeName == kind);
        if (source != "") items = items.Where(x => x.Source == source);
        if (tag != "") items = items.Where(x => x.Tags.Split(',', StringSplitOptions.TrimEntries |
            StringSplitOptions.RemoveEmptyEntries).Contains(tag, StringComparer.OrdinalIgnoreCase));
        if (unread) items = items.Where(x => x.Unread);
        if (downloaded) items = items.Where(x => x.Offline);
        return items;
    }

    public static List<Book> Search(IEnumerable<Book> items, IReadOnlyDictionary<Book,string> index,
        string[] terms, string sort)
    {
        if (terms.Length > 0)
            items = items.Where(x => terms.All(s => index[x].Contains(s,StringComparison.OrdinalIgnoreCase)));
        return (sort switch {
            "Title A–Z" => items.OrderBy(x => x.Title, StringComparer.CurrentCultureIgnoreCase),
            "Recently added" => items.OrderByDescending(x => x.Added),
            "Last read" => items.OrderByDescending(x => x.Read),
            "Rating" => items.OrderByDescending(x => x.Rating),
            _ => items.OrderByDescending(x => x.Recent)
        }).ToList();
    }
}
