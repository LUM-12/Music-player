# AGENTS.md

## Project structure

Minimal Kotlin Android music player (no AndroidX, no external dependencies).

- `app/src/main/java/com/example/helloworld/MainActivity.kt` – single activity: runtime permissions, service binding, playback actions/progress forwarding, back handling (including `OnBackInvokedCallback` on API 33+), and hosting the page manager. Page UI lives in page classes.
- `app/src/main/java/com/example/helloworld/Page.kt` – `Page` base class (view + lifecycle hooks), `PageAnimationConfig` (transition durations/alpha in one place), and `PageManager` (registers pages, toggles views via visibility, back stack, saves/restores current page and back stack across rotation). Navigation transitions use framework `ValueAnimator` only: opening slides the new page up from the bottom with a decelerating fade (350 ms) while the list dims to 75%, closing reverses it with an accelerating curve (300 ms). Transitions are skipped on state restore/rotation, respect disabled system animations (`ValueAnimator.areAnimatorsEnabled()` / animator duration scale), block touches while animating, and retarget smoothly from current values when interrupted mid-flight.
- `app/src/main/java/com/example/helloworld/SongListPage.kt` – page 1: message/permission state, song list (`ListView` with `TrackAdapter`), compact mini player (title, artist, play/pause; tapping opens Now Playing).
- `app/src/main/java/com/example/helloworld/NowPlayingPage.kt` – page 2: album art, title, artist, back button, previous/play-pause/next, seek bar and elapsed/total time. Layout uses a scrollable middle section and fixed transport controls to fit small screens.
- `app/src/main/java/com/example/helloworld/AlbumArtLoader.kt` – background album art loader shared by the page and service. Uses `ContentResolver.loadThumbnail` on Android 10+ and falls back to `MediaMetadataRetriever` embedded pictures down to minSdk 24; downscales to the requested size, shows a placeholder when art is missing, and generation-guards/cancels requests so stale art never appears after quick skips.
- `app/src/main/java/com/example/helloworld/PlaybackService.kt` – foreground `mediaPlayback` service owning `MediaPlayer`, audio focus/noisy handling, queue, `MediaSession` (metadata including album art, playback state/progress, seek callback), and notification controls (large icon from album art).
- `app/src/main/java/com/example/helloworld/Track.kt` – track data class (id, title, artist, content URI).
- `app/src/main/res/layout/` – `activity_main.xml` (root + `pageContainer`), `page_song_list.xml`, `page_now_playing.xml`, and `audio_list_item.xml`. `res/drawable/ic_album_art_placeholder.xml` is the no-art placeholder; `res/values/dimens.xml` defines `album_art_size` (200dp).
- Adding a page: subclass `Page`, inflate its layout, register it in `MainActivity`'s page list, and navigate via `PageManager.navigateTo(pageId)`. Navigation uses a back stack; page views stay inflated so list scroll position is kept when returning from Now Playing and across rotation. `AndroidManifest.xml` sets `enableOnBackInvokedCallback="true"` for predictive back gesture support.
- `app/src/main/res/values/strings.xml` – UI strings.
- `app/src/main/AndroidManifest.xml` – permissions and activity/service declarations.
- `app/build.gradle.kts`, `build.gradle.kts`, `settings.gradle.kts` – AGP 8.13.2, Kotlin 2.2.21, compile/target SDK 36, min SDK 24, Java 17.

## Termux build setup

- Android SDK is at `/data/data/com.termux/files/home/android-sdk` (configured in `local.properties`); build-tools `36.0.0` and platform `android-36` are installed.
- `gradle.properties` overrides AAPT2 with the Termux binary: `android.aapt2FromMavenOverride=/data/data/com.termux/files/usr/bin/aapt2`.
- There is no Gradle wrapper script in the repo. Use the extracted Gradle 8.14.3 binary:
  `~/.gradle/wrapper/dists/gradle-8.14.3/bin/gradle assembleDebug`
- Java is OpenJDK 21 (`JAVA_HOME=/data/data/com.termux/files/usr/lib/jvm/java-21-openjdk/`); the project compiles with Java 17 source/target.
- Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`.
- Shared Downloads is available at `~/storage/downloads` (`/storage/emulated/0/Download`).
