# Tomeki V2.3.0

[![Download APK](https://img.shields.io/badge/Download-APK-2ECC71?style=for-the-badge&logo=android&logoColor=white&labelColor=555555)](https://github.com/rynlorixweb/tomeki/releases/download/v2.3.0/Tomeki-V2.3.0.apk)

**Android 8.0+** · 72.7 MB · Debug build · [Release notes](https://github.com/rynlorixweb/tomeki/releases/tag/v2.3.0)

Tomeki is a personal manga reader for Android. Organize manga, manhwa, manhua, and doujinshi in your library, track reading progress, and pick up where you left off.

## Install on Android

1. Sign in to GitHub with an account that has access to this private repository.
2. Tap **Download APK** above and open `Tomeki-V2.3.0.apk` on your phone.
3. Choose **Install** or **Update**. If you use the older preview app, keep it installed until you’ve backed up your library. V2.3.0 uses a separate package, `com.tomeki.reader.debug`, and won’t automatically transfer your data.

## What’s new

- The Tomeki **T** now appears across themed icons and startup animations.
- Settings, backup prompts, and error messages use the Tomeki name.
- Background checks send fewer repeated CAPTCHA alerts. You can still complete verification in the app.

## Credits and source code

Tomeki V2.3.0 was vibe-coded using the [Kuroha codebase](https://github.com/xrnix/Kuroha). Thanks to the Kuroha contributors for the original reader.

This repository contains the earlier web and Capacitor project built with [Lovable](https://lovable.dev). GitHub’s automatic source archives contain that project. For the Android reader, use the **Download APK** button above.

<details>
<summary><strong>Earlier web and Capacitor app · Usage and development</strong></summary>

## Personal library

Tomeki stores your library in IndexedDB on the current browser and device. Reading progress stays local. You can track individual titles to check supported sources for new chapters or episodes. Changing browser, browser profile, device, or website origin creates a separate local library. Export backups to move between them.

### Import and restore
1. Open **Settings → Import backup**, choose Merge or Replace, and select your backup file. Use Merge to keep your current library.
2. Review the detected title, source, cover, duplicate, and warning counts. Tomeki supports older MangaShelf and Manga Management version 1 exports, MoeLibrary JSON, and compressed Tomeki backups.
3. Choose Skip, Update, or Separate for duplicates; then confirm import. Replace requires an extra confirmation.
4. A complete local recovery snapshot is saved before import, title deletion, or reset. Restore or download snapshots in Settings.
5. **Export library** downloads all records, covers, history, sources, tags, preferences, and additional supported metadata. Keep this file outside browser storage.

Mature covers are hidden initially. Metadata and cover visibility are controlled separately in Settings. On Android, the native reader loads page images directly from the selected source.

### Local development
Use a current Node.js version (22+) and Bun. Run `bun install`, then `bun run dev`. For production, run `bun run build`. Use `npm run preview` to serve the built web Worker and its matching assets locally. The existing TanStack Start/Vite deployment targets the Lovable-supported runtime; production output is not a standalone static HTML folder. Local development does not require Cloud credentials.

Run focused protection tests with `bunx vitest run src/test/library-rules.test.ts`. Browser storage can be cleared by the browser or user; regular exports are essential. Backups are plain JSON and not encrypted. Unknown fields are preserved but not every third-party field has an editor. You can maintain chapter links and release dates manually or follow supported sources in **Updates**.

## Add from a link

On the Add page, tap the link icon to open the optional link field, then paste a chapter or series link. Tomeki picks the source from the domain, guesses the title from the address, reads the chapter number, and fills the form for you to check. For nhentai gallery links, Tomeki also tries to fetch the title, tags, artist and cover URL from a server-side gallery lookup. This depends on nhentai being reachable from the host; when it is not, the link and gallery's first reader page still fill in, and you can use the browser userscript or enter details manually. Other links are parsed locally without fetching.

To share links straight from your phone, install Tomeki as an app (Chrome on Android: menu, then **Install app**). It then appears in the Share sheet. iPhone Safari does not support sharing into web apps, so use **Paste** there.

## One-tap add with cover (userscript)

The optional userscript reads the title and cover from the manga page open in your browser and passes them to Tomeki's Add form.

1. Install a userscript manager: Violentmonkey or Tampermonkey (desktop browsers, Firefox for Android, Kiwi Browser). Brave on Android has no extensions, so use **Paste title** there.
2. Open `https://tomeki.lovable.app/tomeki.user.js` and confirm the install.
3. On a manga page, tap the **Add to library** button (or the script manager's menu, "Add this page to Tomeki"). Tomeki opens with the title, author, cover and link filled in. Press **Save**.

The script opens Tomeki as soon as you tap its button, then reads gallery details through nhentai's same-origin API in your browser (with page metadata as a fallback). This avoids the cloud server's cross-origin lookup problem when the gallery is accessible in your own browser. The script asks once to download covers from the site; allow it. Nothing is saved until you press Save, and nothing is sent anywhere except to your own Tomeki tab. To use another site, add an `// @match` line to the script. If you host Tomeki on another address, change `TOMEKI` at the top of the script.

## Install and offline

Tomeki is an installable web app. In Chrome on Android use the menu, then **Install app**; on iPhone use Share, then **Add to Home Screen**. Settings has an **Install & offline** section with an install button where the browser allows it.

On the published site a small service worker (`public/sw.js`) saves the app's pages and files after the first visit, so the whole app opens without a connection. Your library lives in the browser's own database, so it is never part of that cache. Pages try the network first, so a new publish shows up as soon as you are online. Offline use can be switched off in Settings. It does nothing in the editor preview or the dev server.

## Existing-tag-only autofill

Gallery autofill and the **Add to Tomeki** browser helper now match tags against your saved catalogue. A tag not already in your catalogue is skipped; no new tag is created from imported metadata. Add/Edit shows lowercase, deduplicated tags and provides a search box instead of a custom-tag creator. New tags can still be explicitly created in **Settings → Tags**. Existing custom tags are not silently deleted from saved titles; unmatched historical tags are listed under a reviewable section when editing.

On startup, Tomeki rechecks legacy tag spelling and case duplicates even when older import flags say migration was completed. Use **Settings → Tags → Repair duplicate tags** to run the check on demand. To remove unwanted tags that were previously auto-created, use the trash button beside a tag in Settings; confirmation removes it from all linked titles and creates a local recovery snapshot.

## Duplicates and reading goals

The Add and Edit forms warn when the title (or an alternative title, or the link) matches something already in your library, and the button changes to **Save anyway**. Statistics shows chapters per week for the last 8 weeks, your reading streak with your best streak, and an optional weekly goal.

## Branding

The Tomeki logo files live in `public/`: `tomeki-mark.png` (T mark, used in the header and footer), `tomeki-logo.png` (full logo for dark backgrounds), `tomeki-logo-dark.png` (full logo for light backgrounds), plus `favicon.png`, `apple-touch-icon.png` and `icon-512.png`.

Existing libraries keep working after the rename: the IndexedDB database is still called `manga-management` on purpose, and backups from Tomeki, Manga Management and MangaShelf can all be imported.

## Built with

- TanStack Start, React and TypeScript
- Tailwind CSS
- Dexie (IndexedDB) for on-device storage
- Built and hosted with [Lovable](https://lovable.dev); pushes to the connected branch sync back to the Lovable editor

## Fast chapter entry

Add/Edit title → **Chapters** supports **Range**, **Paste links**, and **Single** for non-nhentai sources.

- **Range**: choose a preset or enter up to 500 chapters. Paste one predictable chapter URL (such as /chapter/105) to generate and preview the links. You can also enter a pattern with `{chapter}` in the URL path. Leave the example empty to add numbers only.
- **Links**: paste plain URLs, lines such as "Chapter 4 | https://…", or Markdown links. URLs without chapter numbers take the next free numbers from the chosen start. Repeated links and existing chapter numbers are skipped; missing URLs on existing chapters can be filled without changing their read/bookmarked state.
- **Single**: edit an existing chapter or add named specials.

The optional link field also accepts a list and opens **Links**. For nhentai, use **Single** to enter each gallery link, chapter label, title, and cover URL independently. Adding chapters changes the saved chapter inventory and may advance the latest-known chapter, but never marks chapters read or adds reading history.

## Android debug APK

Install Node.js 22 or newer, JDK 21, Android SDK Platform 36, and Android SDK Build-Tools 35.0.0.
Set `ANDROID_HOME` to the SDK location or open `android/` in Android Studio so it can configure the SDK path.
Use an up-to-date Android System WebView on the test device.

```sh
npm ci
npm run android:sync   # Build the TanStack Start SPA shell and sync it to Capacitor
npm run android:debug  # Sync again and run Gradle assembleDebug
```

The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`.
Use `adb install -r android/app/build/outputs/apk/debug/app-debug.apk` on a connected device or emulator.
The Android build bundles `dist/client` and uses the same routes as the website.

Android keeps its library in the app's own IndexedDB. Move an existing browser library through **Settings → Import backup**. Tomeki has no account or login.
Use the Android file picker to import backups and choose the destination for exports.
Source links open in an isolated Android browser. Its External action opens the system browser. The Android shell runs without the web server, so paste gallery details manually there.
Use Back to dismiss a dialog or return to the previous screen.


## Compact backups and cover performance

Settings → Backup → Create backup now saves smaller cover images by default and compresses the export to standard **.json.gz** (or normal **.json** when browser gzip support is unavailable). The type checkboxes still work. Choose **Original-size covers** to keep the image pixels unchanged while still compressing the JSON file. Tomeki imports both standard JSON and gzip JSON, and still accepts Mihon/Tachiyomi .tachibk and Kotatsu/Kuroha ZIP backups.

The export only changes the downloaded copy, never the browser's stored covers. Existing covers can be reduced separately using **Shrink covers**. New covers use 360px WebP at quality 0.72; library cover queries now wait until their card is near the viewport, reducing unnecessary IndexedDB image reads and image decoding. Normal backups and local recovery snapshots omit unreferenced image blobs but preserve all currently referenced covers, history, sources, and metadata.

## Browsing and releases

| Capability | Website | Android |
| --- | --- | --- |
| Websites and Sources | Compact rows with bundled favicons. Open a sandboxed frame or choose **Open externally** if the site blocks embedding or needs full browser login. | The same rows open a separate WebView with first-party cookies, Back and an external browser action. |
| Source catalog | Website shortcuts and site searches. | **Sources → Browse Kotatsu** searches bundled parsers by name or language. Select a source, browse or search its titles, then open a chapter or save the title. |
| Reader and ads | The source controls its framed content. | The native reader requests the parser's ordered page images. The browser filters six ad domains, explicit ad containers and unsolicited new windows. Third-party sign-in flows can use the external browser. |
| Release sources | MangaDex title URLs in the saved language, MyAnimeList anime URLs via Jikan, and series-specific RSS or Atom feeds that permit browser access. | Also tracks titles saved from the Kotatsu catalog. The Android feed fetcher can access feeds without web CORS support. |
| Refresh and alerts | **Track updates** on a title. **Menu → Updates** has manual refresh and optional notifications. An open, visible tab checks on return, reconnect and every 30 minutes. Closed-site alerts require a push service. | The same inbox and manual refresh. Enabling release notifications schedules a network-constrained six-hour Android job. Android controls its actual run time. |

The first complete check establishes a baseline. Each later item is keyed by library title, source and provider item ID. Incomplete checks leave the previous baseline and reading progress intact. Both foreground and scheduled checks use the same IndexedDB transaction and a recoverable request lease. Subscription settings travel with the title in backups. Notification permission, the local inbox and check history belong to the installation. A fresh installation takes a new baseline.

The APK bundles **1,256 parser definitions** from Kotatsu commit `4d1e521aef`. The pinned upstream archive flags **374** as broken. Each catalog row carries that flag. Availability also depends on site changes, regional blocks and sign-in. AquaManga and EnThunderScans have automated parser tests for chapter fixtures with and without ads. The userscript is an optional, independent browser integration. The Android catalog requires no extension installation.

The combined Android application is distributed under GPL-3.0. Kuroha informed the catalog and reader workflow. Its extension engine is separate from this implementation.

- [Tomeki Android license](android/LICENSE.md)
- [Exact Kotatsu parser source and license](https://github.com/KotatsuApp/kotatsu-parsers/tree/4d1e521aef7e4d9f41c65adda5e274509e93807c)
- [Kuroha reference](https://github.com/xrnix/Kuroha)

## Android release

Build the Android release APK from the web assets and sign it with the key used for the recent Android builds.

```sh
npm run android:sync
cd android
./gradlew :app:assembleRelease :app:testDebugUnitTest :app:lintRelease
apksigner sign --ks "$TOMEKI_KEYSTORE" --ks-key-alias "$TOMEKI_KEY_ALIAS" \
  --out 'Tomeki-Capacitor.apk' app/build/outputs/apk/release/app-release-unsigned.apk
apksigner verify --verbose 'Tomeki-Capacitor.apk'
```

The earlier Android preview uses `com.rynlorixweb.tomeki.preview`. Its library is separate from the V2.3.0 Android app.

### Finding and saving titles

On **Sources**, choose **Search sources** on the web or **Browse Kotatsu** on Android. Each result has an **Add to library** action. MangaDex and Kotatsu fetch chapters before saving. MyAnimeList supplies title metadata and a chapter count when available. Open a result to inspect its details or read its first available chapter.

On Android, the built-in browser’s menu also has **Add to library**. It opens an editable form with the current page title and URL. On the web, external sites control their own search pages. Use the share target, optional userscript, or manual form for those sites.

</details>
