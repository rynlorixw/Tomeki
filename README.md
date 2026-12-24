# Tomeki V2.5.0

**Tomeki is a vibe-coded project by Rynlorix.** The Android app is based on [Kuroha](https://github.com/xrnix/Kuroha), originally developed by [xrnix](https://github.com/xrnix) and contributors. Kuroha builds on [Kotatsu](https://github.com/KotatsuApp/Kotatsu). Thank you to the original maintainers, translators and contributors.

## Downloads

[![Download Android APK](https://img.shields.io/badge/Download-Android_APK-259D68?style=for-the-badge&logo=android&logoColor=white)](https://github.com/rynlorixw/Tomeki/releases/download/v2.5.0/Tomeki-V2.5.0-debug.apk)
[![Download Windows ZIP](https://img.shields.io/badge/Download-Windows_x64-3476B8?style=for-the-badge)](https://github.com/rynlorixw/Tomeki/releases/download/v2.5.0/Tomeki-Desktop-0.5.0-win-x64.zip)
[![Tomeki website](https://img.shields.io/badge/Website-Tomeki-9E4051?style=for-the-badge&logo=cloudflarepages&logoColor=white)](https://tomekiapp.pages.dev/)

[Release notes](https://github.com/rynlorixw/Tomeki/releases/tag/v2.5.0) · [SHA-256 checksums](https://github.com/rynlorixw/Tomeki/blob/v2.5.0/packages/SHA256SUMS.txt)

| Platform | Version | Installation |
| --- | --- | --- |
| Android 8.0+ | 2.5.0 debug | Open the APK. For an existing installation with the same signature, choose **Update**. If Android reports a signature conflict, keep the existing app installed and back up your data. |
| Windows x64 | Desktop 0.5.0 | Install the .NET 9 Desktop Runtime. Extract the ZIP and keep both DLLs beside `Tomeki.exe`. See the [desktop guide](desktop/README.md). |

A fresh installation starts without a personal library, backup, downloaded chapters or pinned browser sites. The two apps manage their data separately.

## Android

- Tap **Downloaded** in Library to find saved titles. A badge on each saved cover marks it for offline reading.
- Choose **Library → ⋮ → Offline library** to browse files on the device. Turn on **Offline mode** to read saved chapters without fetching online pages.
- Find **Hidden titles** in the Library menu. **Types** controls which kinds of books appear.
- Open **Settings → About** for the project link, local privacy notice, credits and licenses.

## Windows

The desktop companion organizes your local library, favorites, tags and collections. Search, edit and back up titles on the PC, then open links in your preferred browser. This branch includes the existing Windows companion alongside the Android update.

## Build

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

The debug APK is written to `app/build/outputs/apk/debug/`. The release application ID is `com.tomeki.reader`. The debug build uses `com.tomeki.reader.debug`.

## License and attribution

The Android project is distributed under [GPL-3.0](LICENSE). Tomeki is based on Kuroha commit `a0779bac73f8e4bb252ed8f66b2352ff6b7a0755` by xrnix and contributors. Kuroha builds on Kotatsu and incorporates code from other projects. Their upstream notices remain in the source. The bundled Rust workspace declares its own MIT license.

Tomeki retrieves manga through sources or extensions on the user's device.
