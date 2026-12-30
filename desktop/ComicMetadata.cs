using System.IO.Compression;
using System.Security.Cryptography;
using System.Text.Json;
using System.Xml;
using System.Xml.Linq;

namespace Tomeki;

internal static class ComicMetadata
{
    // Store an independent copy. Never extract user-supplied entry names to disk.
    public static Book Import(string path, List<Book> books)
    {
        Store.Prepare();
        var book = new Book {
            Title = Path.GetFileNameWithoutExtension(path), Site = "PC", InLibrary = true,
            Status = "Unsorted", Added = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
        };
        do { book.Id = Catalog.NewId(); }
        while (books.Any(b => b.Id == book.Id) || File.Exists(book.Archive) || File.Exists(book.CoverFile));
        using var source = File.OpenRead(path);
        byte[]? hash = null;
        foreach (var existing in books.Where(b => b.Offline && File.Exists(b.Archive))) {
            if (new FileInfo(existing.Archive).Length != source.Length) continue;
            hash ??= SHA256.HashData(source);
            using var candidate = File.OpenRead(existing.Archive);
            if (hash.AsSpan().SequenceEqual(SHA256.HashData(candidate)))
                throw new InvalidDataException("This archive is already in your library.");
        }
        source.Position = 0;
        var temp = book.Archive + "." + Guid.NewGuid().ToString("N");
        try {
            using (var output = new FileStream(temp, FileMode.CreateNew, FileAccess.Write)) source.CopyTo(output);
            using (var zip = ZipFile.OpenRead(temp)) ReadMetadata(zip, book);
            if (string.IsNullOrWhiteSpace(book.Title)) throw new InvalidDataException("Missing comic title.");
            Archive.Index(book, temp);
            File.Move(temp, book.Archive);
            return book;
        } catch {
            File.Delete(book.CoverFile);
            throw;
        } finally { File.Delete(temp); }
    }

    public static void Rollback(Book added)
    {
        File.Delete(added.Archive);
        File.Delete(added.CoverFile);
    }

    static void ReadMetadata(ZipArchive zip, Book book)
    {
        if (zip.GetEntry("index.json") is {} index) {
            using var json = JsonDocument.Parse(Archive.Read(index));
            var root = json.RootElement;
            string? Field(string key) => root.TryGetProperty(key, out var value) && value.ValueKind == JsonValueKind.String
                ? value.GetString()?.Trim() : null;
            if (Field("title") is { Length: > 0 } title) {
                book.Title = title;
                book.Artist = root.TryGetProperty("authors", out var authors) && authors.ValueKind == JsonValueKind.Array
                    ? string.Join(", ", authors.EnumerateArray().Where(a => a.ValueKind == JsonValueKind.String).Select(a => a.GetString()))
                    : Field("author") ?? "";
                if (root.TryGetProperty("tags", out var tags) && tags.ValueKind == JsonValueKind.Array)
                    book.Tags = string.Join(", ", tags.EnumerateArray().Where(t => t.ValueKind == JsonValueKind.Object && t.TryGetProperty("title", out _))
                        .Select(t => t.GetProperty("title").ToString()));
                return;
            }
        }
        var entry = zip.Entries.FirstOrDefault(e => e.FullName.Equals("ComicInfo.xml", StringComparison.OrdinalIgnoreCase));
        if (entry == null || entry.Length > 256 * 1024) return;
        try {
            using var input = entry.Open();
            using var xml = XmlReader.Create(input, new XmlReaderSettings {
                DtdProcessing = DtdProcessing.Prohibit, XmlResolver = null, MaxCharactersInDocument = 256 * 1024
            });
            var root = XElement.Load(xml);
            if (root.Name != "ComicInfo") return;
            string? Field(string key) => root.Element(key)?.Value.Trim() is { Length: > 0 } text ? text : null;
            string Names(string key) => string.Join(", ", (Field(key) ?? "").Split([',',';'],
                StringSplitOptions.TrimEntries | StringSplitOptions.RemoveEmptyEntries).Distinct());
            book.Title = Field("Series") is {} series
                ? series + (Field("Number") is {} issue ? $" #{issue}" : "")
                : Field("Title") ?? book.Title;
            book.Artist = Names("Writer");
            book.Tags = Names("Genre");
        } catch (XmlException) { /* Optional metadata. Keep the filename and readable pages. */ }
    }
}
