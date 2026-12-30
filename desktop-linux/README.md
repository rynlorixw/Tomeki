# Tomeki Shelf for Linux

This is a read-only Avalonia companion to Tomeki Desktop. Open a Windows Library.json, a .tomeki desktop backup, an Android Tomeki .bak or .zip, or a CBZ. Opening a file does not import it into another library. The shelf makes no network requests for covers. **Open source** launches the selected website in your default browser.

- Ctrl+O opens the file chooser. Ctrl+F focuses search. Combine status and shelf filters to search favorites, unread titles or downloads. Choosing a suggestion changes the search text.
- **Compare Android** compares the open library with a phone backup. Select **Differences** to review changed titles. Applying changes and exporting edited backups are available in the Windows companion.
- For a live Windows Library.json, keep Settings.json, AndroidTypes.json, Books and Covers beside it. Settings supply hidden types. Standalone backups and exported JSON may include private titles and do not carry the Windows visibility settings. Only saved titles appear on the shelf.
- Use left/right or Page Up/Page Down in the CBZ reader. Press Escape to close. It reads local files in place. Changes to the page are temporary. Desktop backups omit CBZ files.

## Build and test

Use a .NET 9 SDK, the system libraries required by Avalonia and an X11 display or Xvfb. From the project root run

```bash
./scripts/desktop-build.sh --all
"$HOME/.local/share/tomeki-linux/desktop-artifacts/linux/Tomeki.Linux"
```

The output directories are linux, windows and ui under `$HOME/.local/share/tomeki-linux/desktop-artifacts`. Set TOMEKI_DESKTOP_OUTPUT to use a different absolute directory. Use --linux or --windows for one platform, or --check for the test suite and Linux build. The Windows package needs the x64 .NET 9 Desktop Runtime. Keep both native DLLs with the executable.

The desktop checks work on synthetic data in temporary directories. They test rollback, archive import, merge selection, favorite retention, privacy and typo handling. The SQLite experiment copies serialized records into a temporary database, verifies every row and rolls back a trial update. It compares 11 warmed median single-title transactions with the existing full JSON save at 1,000 and 5,000 records. This measures a specific change on the host filesystem. Production still uses the same JSON files and recovery copies.

To run UI checks separately, use `xvfb-run -a ./Tomeki.Linux --smoke /path/to/empty-output-directory` from the published folder. The test writes synthetic screenshots and checks the realized row count, compact layout, filters, compare view and CBZ keyboard navigation.
