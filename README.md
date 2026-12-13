# Tomeki V2.3.0

[![Download APK](https://img.shields.io/badge/Download-APK-2ECC71?style=for-the-badge&logo=android&logoColor=white&labelColor=555555)](https://github.com/rynlorixweb/tomeki/releases/download/v2.3.0/Tomeki-V2.3.0.apk)

**Android 8.0+** · 72.7 MB · Debug build · [Release notes](https://github.com/rynlorixweb/tomeki/releases/tag/v2.3.0)

Tomeki is a personal manga reader for Android. Organize manga, manhwa, manhua, and doujinshi in your library, track reading progress, and pick up where you left off.

## Install on Android

1. Sign in to GitHub with an account that has access to this private repository.
2. Tap **Download APK** above and open `Tomeki-V2.3.0.apk` on your phone.
3. Choose **Install** or **Update**. If you use the older preview app, keep it installed until you’ve backed up your library. V2.3.0 uses a separate package, `com.tomeki.reader.debug`, and won’t automatically transfer your data.

## What’s new

- Browse opens directly to the filters and feed. The sources catalog remains in Settings.
- Library and Browse use lighter cover animations. Search checks online sources alongside your library and downloads.

- The Tomeki **T** now appears across themed icons and startup animations.
- Settings, backup prompts, and error messages use the Tomeki name.
- Background checks send fewer repeated CAPTCHA alerts. You can still complete verification in the app.

## Credits and source code

Tomeki V2.3.0 was vibe-coded using the [Kuroha codebase](https://github.com/xrnix/Kuroha). Thanks to the Kuroha contributors for the original reader.


## Android source

This branch contains the Kotlin and Jetpack Compose app, the Rust source engine, and the tests for Tomeki V2.3.0. Download **Source code (zip)** from the release to get the Android project.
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
