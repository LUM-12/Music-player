# Music Player

A minimal local music player for Android, written in Kotlin with plain XML views and **no AndroidX or third-party dependencies**.

> This project was built with an AI coding agent.

## Features

- **Songs, Albums and Artists tabs** in a bottom tab bar, with the compact mini player docked above the tabs (title, artist, play/pause; tap to open Now Playing).
- **Album and artist song lists**: tap an album or artist to open its songs. Unknown/blank metadata is grouped under “Unknown album” or “Unknown artist”.
  - Albums are ordered by name.
  - Album songs are ordered by disc number and then track number.
  - Playing a song from an album or artist list makes that displayed list the playback queue.
- **Now Playing page** with album art, title, artist, previous, play/pause, next, seek bar and elapsed/total time.
  - Album art loads off the main thread, uses `ContentResolver.loadThumbnail` on Android 10+ with a `MediaMetadataRetriever` embedded-picture fallback down to Android 7.0 (API 24), is downscaled to the needed size, and falls back to a placeholder when no art is available.
  - Stale artwork is cancelled/ignored after quick track skips.
- **Background playback service**: foreground `mediaPlayback` service with `MediaPlayer`, audio focus and noisy-audio handling, a `MediaSession` (metadata, album art, playback state/progress, seek callback), and media notification controls with album art.
- **Navigation and state**:
  - Page transitions built with framework `ValueAnimator` only (slide + dim, respecting disabled system animations).
  - Back from an album/artist song list returns to its tab; back from Albums or Artists returns to Songs; back from Now Playing returns to the page it was opened from.
  - System back gesture supported on newer Android via `OnBackInvokedCallback`.
  - List scroll positions and the open page/back stack survive navigation and rotation.
- Runtime permissions handled for audio access (`READ_MEDIA_AUDIO` on Android 13+, `READ_EXTERNAL_STORAGE` on older versions) and notifications on Android 13+.

## Requirements

- Android SDK platform `android-36` and build-tools `36.0.0`
- JDK 21 (the project compiles with Java 17 source/target)
- Gradle 8.14.3 (there is no Gradle wrapper script checked into this repository)
- Android Gradle Plugin 8.13.2 and Kotlin 2.2.21 are resolved by Gradle
- Minimum Android version: 7.0 (API 24); target/compile SDK: 36

## Building in Termux

The project is set up to build in [Termux](https://termux.dev/) on Android.

1. Install the Termux packages:

   ```sh
   pkg update
   pkg install openjdk-21 aapt2
   ```

2. Install the Android SDK command-line tools and the required SDK components into `$HOME/android-sdk`:

   ```sh
   sdkmanager "platforms;android-36" "build-tools;36.0.0"
   ```

3. Create `local.properties` in the project root, pointing at your SDK:

   ```sh
   echo "sdk.dir=$HOME/android-sdk" > local.properties
   ```

4. Make sure `gradle.properties` points at your Termux `aapt2` binary. The checked-in file uses the standard Termux path; if `which aapt2` reports a different location, update `android.aapt2FromMavenOverride` to match it.

5. Build with the extracted Gradle 8.14.3 binary (or any installed Gradle 8.14.3):

   ```sh
   JAVA_HOME="$PREFIX/lib/jvm/java-21-openjdk" \
     ~/.gradle/wrapper/dists/gradle-8.14.3/bin/gradle assembleDebug
   ```

6. The debug APK is written to:

   ```text
   app/build/outputs/apk/debug/app-debug.apk
   ```

   To copy it to shared Downloads (after running `termux-setup-storage` once):

   ```sh
   cp app/build/outputs/apk/debug/app-debug.apk ~/storage/downloads/app-debug.apk
   ```

No signing keystore or API keys are needed for debug builds; Gradle uses the standard debug signing configuration.
