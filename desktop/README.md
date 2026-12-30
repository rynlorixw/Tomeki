# Tomeki Desktop 0.5.3

Tomeki Desktop manages a local manga library on Windows x64. It uses the .NET 9 Desktop Runtime. Keep Tomeki.exe, e_sqlite3.dll and libSkiaSharp.dll together.

## Using the library

- Adding a ToonTop or Revival Scans link suggests Adult manhwa. You can change the type before saving. Imported titles use format tags and the Android content rating when available. A type you picked yourself takes priority.

- Active reading and re-reading titles show a progress line when both chapter numbers are known. Rose chapter labels indicate unread content. Switching between grid and list keeps a visible title on screen.
- Under Settings → Animations, choose **Follow Windows**, **On in Tomeki**, or **Off**. High contrast disables motion in every mode.

- Click a cover or title in either view to open its website. Windows handles links by default. An existing Floorp or Helium preference is preserved. Change it under Settings.
- Press F2 on the selected title to edit. Right-click a title or use its menu for status, favorites, edit, copy link and removal. Removing a title keeps the files and reading record. Adding the same link lets you restore the old entry.
- Collections are library categories. Create one from the sidebar or enter comma-separated names and tags in the editor. Settings controls which types appear. Filters narrow visible titles by type, tag, source, unread state and downloads. If a search has no results, suggestions use only titles that pass those filters.
- Search includes names, artists, tags, notes, categories, URLs and IDs. Enter opens the first result. Drop a URL to prepare a new entry or a backup file to preview an import. Library tools can show missing links or possible duplicates. A duplicate URL is blocked. Equal names alone do not merge editions.
- Use Ctrl+F to search, Ctrl+N to add, Ctrl+B for the sidebar, Ctrl+1 or Ctrl+2 to change view, Ctrl+comma for settings, Ctrl+O to import and Ctrl+E to export. Esc cancels the panel or clears search. Ctrl+Enter saves an open panel.

## Private data and backups

Library tools is also available from the three dots next to Add title. Exports can contain hidden entries and personal information. Keep backups private.

- Back up library creates a .tomeki archive with the desktop catalog, local covers and original Android backup sections. The app checks that the backup can be read before replacing a previous backup. Restore replaces the catalog after confirmation. Existing chapter archives in Data/Books stay on disk. They are excluded from library backups. To move the whole installation, close Tomeki and copy Data, including Books and Settings.json.
- Import accepts Android Tomeki ZIP backups (.bak or .zip), desktop backups and desktop JSON. It adds new records. A matching Android ID and source can open **Review progress** when a reading position or tracker value differs. Check the titles whose Android values should replace the PC values. The preview marks older, tied and newer history. No title is selected automatically. A title or link alone never transfers a chapter ID. A recovery copy is written under Data before import or restore. A desktop JSON export contains metadata and cover links only.
- Mobile export writes the Android library format. Favorites use pinned entries. Reading dates travel with the mobile tracking records, including entries with dates alone. Imported history retains its original chapter and page information. The desktop cannot infer real Android chapter IDs from a chapter number or create a working Android source adapter for an arbitrary URL. Desktop-only fields and cached images belong in the desktop backup.
- Including original Android sections preserves items such as bookmarks, settings and community identity. These can be sensitive. If multiple imports have incompatible private sections, choose library-only export or use the full desktop backup.
- For websites, the companion uses your external browser. For local files, choose **Import CBZ** or drop a CBZ onto the window. Confirm the title and page count to store a copy in Data/Books. A native index takes priority over ComicInfo.xml. Open a downloaded comic to read it, use the left and right arrows to turn pages, and press Escape to return. Windows saves the last successfully displayed page when you close the reader.
- For a phone round trip, import a Tomeki Android backup first. Use F2 to change the tracked chapter or adjust the page within an imported chapter. Page numbers start at one. The tracked number cannot identify a different Android chapter. Export as **Tomeki Mobile** with the .bak extension. Choose **No** to omit private Android sections. On Android, restore the backup with protection enabled to keep newer or tied local positions and deletions. Tracking and category sections have separate restore controls.

## Build

On Linux, run `./scripts/desktop-build.sh --all` from the project root to test the shared catalog and Linux shelf and cross-publish Windows. See [Linux desktop](../desktop-linux/README.md). On Windows, run from the desktop source directory with the .NET 9 SDK.

```powershell
dotnet restore -m:2
dotnet publish -c Release --no-restore -m:2 -o bin/companion
```

The old reader and transfer UI are excluded from this build. The original one-time extracted Android database importer is retained for migration into a new folder. Test mode requires a disposable directory with a test-only marker, an offline marker, a sample library, and a fixture.bak including a custom-section test entry. It modifies that test directory.

