<p align="center">
  <a href="https://tomekiapp.pages.dev/"><img src="docs/readme/tomeki.svg" width="100%" alt="Tomeki · Read on Android. Organize on Windows."></a>
</p>

<p align="center">
  <a href="https://github.com/rynlorixw/Tomeki/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/rynlorixw/Tomeki?label=release&amp;color=ffa493&amp;labelColor=302533"></a>
  <a href="https://github.com/rynlorixw/Tomeki/releases"><img alt="Release downloads" src="https://img.shields.io/github/downloads/rynlorixw/Tomeki/total?color=9ce1cf&amp;labelColor=302533"></a>
  <a href="https://github.com/rynlorixw/Tomeki/stargazers"><img alt="GitHub stars" src="https://img.shields.io/github/stars/rynlorixw/Tomeki?color=ffca83&amp;labelColor=302533"></a>
</p>

<p align="center">
  <strong>A manga reader for Android and a Windows companion for your collection.</strong><br>
  Save a series, keep track of your chapter and take downloaded books offline.
</p>

## Downloads

<p align="center">
  <a href="https://github.com/rynlorixw/Tomeki/releases/download/v2.6.1/Tomeki-V2.6.1.apk"><img src="https://img.shields.io/badge/Download-Android_APK-28664E?style=for-the-badge&amp;logo=android&amp;logoColor=white" alt="Download Android APK"></a>
  <a href="https://github.com/rynlorixw/Tomeki/releases/download/v2.6.1/Tomeki-Desktop-0.5.3-win-x64.zip"><img src="https://img.shields.io/badge/Download-Windows_x64-385184?style=for-the-badge" alt="Download Windows ZIP"></a>
  <a href="https://tomekiapp.pages.dev/"><img src="https://img.shields.io/badge/Website-Tomeki-9E4051?style=for-the-badge&amp;logo=cloudflarepages&amp;logoColor=white" alt="Tomeki website"></a>
</p>

<p align="center">
  <a href="https://github.com/rynlorixw/Tomeki/releases/tag/v2.6.1">Release notes</a> · <a href="#screenshots">Screenshots</a> ·
  <a href="https://github.com/rynlorixw/Tomeki/blob/v2.6.1/packages/SHA256SUMS.txt">SHA-256 checksums</a> ·
  <a href="https://tomekiapp.pages.dev/">Try the sample library</a>
</p>

**Android 8.0+ · V2.6.1**

Back up your library in **Settings → Backup and restore**, then open the APK and choose **Update**. If Android reports a signature conflict, keep your existing installation.

**Windows x64 · Desktop 0.5.3**
Install the [.NET 9 Desktop Runtime](https://dotnet.microsoft.com/en-us/download/dotnet/9.0), extract the ZIP and open `Tomeki.exe`. Keep both DLLs beside it. For updates, close Tomeki and keep the existing Data folder. [Desktop guide](desktop/README.md)

<p align="center"><img src="docs/readme/divider.svg" width="184" alt=""></p>

## Android 2.6.1 and Windows 0.5.3

- **Android downloads** space out requests from concurrent workers when Download slowdown is on. Opening a page can recover from a timed-out preload.
- **Library filters** include older source variants. Clearing reading history removes the title from Completed in the reading progress filters.
- **Shelves** recognize adult manhwa from ToonTop and Revival Scans while preserving manual desktop choices.
- **Windows** respects server wait times for covers, keeps imported reading positions after a failed edit, and clears old completion percentages when you correct the resume page.
- **Backup transfers** let you review progress changes before applying them. Windows also supports local CBZ files.

## Screenshots

### Android

| Library | Reading statuses | Reader settings | Appearance |
| :---: | :---: | :---: | :---: |
| [![Dark library with chapter progress below each cover](docs/readme/screens/android-library.png)](docs/readme/screens/android-library.png) | [![All statuses showing how many titles are in each group](docs/readme/screens/android-status.png)](docs/readme/screens/android-status.png) | [![Page direction, Webtoon mode and zoom controls](docs/readme/screens/android-reader.png)](docs/readme/screens/android-reader.png) | [![Tomeki colors, themes and launcher icons](docs/readme/screens/android-palette.png)](docs/readme/screens/android-palette.png) |

### Windows

[![Grid view with ten sample titles, collections and reading progress bars](docs/readme/screens/windows-grid.png)](docs/readme/screens/windows-grid.png)

| List view | Settings |
| :---: | :---: |
| [![Chapter progress, reading status and favorites in list view](docs/readme/screens/windows-list.png)](docs/readme/screens/windows-list.png) | [![Desktop settings with animations enabled only in Tomeki](docs/readme/screens/windows-settings.png)](docs/readme/screens/windows-settings.png) |

[View all seven screenshots](https://tomekiapp.pages.dev/#screenshots)

<sub>Both apps show a sample library with fictional reading progress and favorites. Cover art comes from <a href="https://comic.naver.com/">NAVER WEBTOON</a> and belongs to the respective creators and rights holders.</sub>

## Inside Tomeki

<table>
<tr>
<td width="50%" valign="top">
<img src="docs/readme/library.svg" width="38" alt="">
<p><strong>Find your place</strong></p>
<p>Sort by <b>Recently read or added</b> to bring active titles to the top. A chapter label like <b>12/40</b> shows where you stopped and how far the series goes.</p>
</td>
<td width="50%" valign="top">
<img src="docs/readme/browser.svg" width="38" alt="">
<p><strong>Save a series</strong></p>
<p>Paste a series link into Browse. In Smart Browser, choose <b>Add to library</b> and pick a reading status.</p>
</td>
</tr>
<tr>
<td width="50%" valign="top">
<img src="docs/readme/download.svg" width="38" alt="">
<p><strong>Read offline</strong></p>
<p>Filter the Library by <b>Downloaded</b>. For a list of files on this device, open <b>Library → ⋮ → Offline library</b>.</p>
</td>
<td width="50%" valign="top">
<img src="docs/readme/progress.svg" width="38" alt="">
<p><strong>Keep a reading log</strong></p>
<p>Record start and finish dates and rate a series out of ten. Use <b>On hold</b> when you want a break without losing your place.</p>
</td>
</tr>
<tr>
<td width="50%" valign="top">
<img src="docs/readme/desktop.svg" width="38" alt="">
<p><strong>Organize on Windows</strong></p>
<p>Use <kbd>Ctrl</kbd> + <kbd>F</kbd> to find an artist, tag or title. Click a cover to open its website. Select a title and press <kbd>F2</kbd> to edit it.</p>
</td>
<td width="50%" valign="top">
<img src="docs/readme/backup.svg" width="38" alt="">
<p><strong>Move your library</strong></p>
<p>Drop an Android backup into the Windows app to preview the import. Keep a separate copy of downloaded books when moving to a new PC.</p>
</td>
</tr>
</table>

## Common questions

<details>
<summary><strong>Does the phone need my PC to be running?</strong></summary>

No. Android reads chapters directly from your chosen sources or from downloads on your phone. The Windows companion opens series in your preferred browser. The two libraries are separate.

</details>

<details>
<summary><strong>How do I read a chapter without a connection?</strong></summary>

Finish the download first. Open **Library → ⋮ → Offline library** and turn on **Offline mode** to read saved pages without fetching them online.

</details>

<details>
<summary><strong>Where did a hidden title go?</strong></summary>

Open **Library → ⋮ → Hidden titles**. If a whole group is missing, check **Types** to see which kinds of books are visible.

</details>

<details>
<summary><strong>What comes with a fresh installation?</strong></summary>

Add a title from Browse or import a compatible library. On Android, open **Settings → About** for the website, privacy notice, credits and licenses.

</details>

<p align="center"><img src="docs/readme/divider.svg" width="184" alt=""></p>

## Project guide

| Directory | What you'll find |
| --- | --- |
| [Android](app/src/main/kotlin/org/koitharu/kotatsu) | Kotlin and Jetpack Compose screens, library, browser and reader |
| [Desktop](desktop) | Windows library manager and desktop build instructions |
| [Linux](desktop-linux) | Read-only shelf, CBZ viewer and build instructions |
| [Native sources](rust) | Rust workspace and Android JNI integration |
| [Benchmarks](benchmark) | Android performance tests |

<details>
<summary><strong>Build the Android app from source</strong></summary>

Install a full JDK 21, Android SDK Platform 37.0, Android Build Tools 36.0.0, and an Android NDK. Set `JAVA_HOME`, `ANDROID_HOME`, and `ANDROID_NDK_HOME`, or set the SDK path with `sdk.dir` in `local.properties`. The app supports Android 8.0 and later.

Use Rust stable and install CMake, Ninja, Perl, pkg-config, Clang, and libclang. On Linux, macOS, or WSL, build the JNI libraries from the repository root.

```bash
rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android
cargo install cargo-ndk --locked
bash scripts/build-rust-android.sh
```

On Linux and macOS, run the Gradle wrapper from the same checkout.

```bash
JAVA_HOME=/opt/android-studio/jbr ./gradlew --max-workers=2 :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

On Windows, prepare the native libraries in WSL, then run the wrapper from the project directory.

```powershell
.\gradlew.bat --max-workers=2 :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

For the non-debuggable build used for GitHub downloads, run `./gradlew --max-workers=2 :app:assembleCompatible`. The output is `app/build/outputs/apk/compatible/app-compatible.apk`.

The published APK keeps the original `com.tomeki.reader.debug` ID and signing certificate so existing installations can update in place. Android debugging is disabled. Local builds use your own debug keystore and cannot update an official install without the matching key. The separate `release` variant uses `com.tomeki.reader`.

</details>

## Credits and license

**Tomeki is a vibe-coded project by Rynlorix.** The Android app is based on [Kuroha](https://github.com/xrnix/Kuroha), originally developed by [xrnix](https://github.com/xrnix) and contributors. Kuroha builds on [Kotatsu](https://github.com/KotatsuApp/Kotatsu). Thank you to the original maintainers, translators and contributors.

The Android project is distributed under [GPL-3.0](LICENSE). Tomeki is based on Kuroha commit `a0779bac73f8e4bb252ed8f66b2352ff6b7a0755` by xrnix and contributors. Their upstream notices remain in the source. The bundled Rust workspace declares its own MIT license.

Tomeki retrieves manga through sources or extensions on the user's device.
