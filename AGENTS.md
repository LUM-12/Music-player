# AGENTS.md

## Project structure

Minimal Kotlin Android music player (no AndroidX, no external dependencies).

- `app/src/main/java/com/example/helloworld/MainActivity.kt` – single activity: runtime permissions, service binding, playback actions/progress forwarding, back handling (including `OnBackInvokedCallback` on API 33+), tab navigation, dynamic detail-page creation, and hosting the page manager. Page UI lives in page classes.
- `app/src/main/java/com/example/helloworld/Page.kt` – `Page` base class (view + lifecycle hooks, library/playback hooks, state save/restore), `PageAnimationConfig` (transition durations/alpha in one place), and `PageManager` (registers fixed and dynamically-created pages via a factory, toggles views via visibility, manages the back stack and tab switching, saves/restores current page, back stack, and per-page state across rotation). Navigation transitions use framework `ValueAnimator` only: opening slides the new page up from the bottom with a decelerating fade (350 ms) while the previous page dims to 75%, closing reverses it with an accelerating curve (300 ms). Transitions are skipped on state restore/rotation, respect disabled system animations (`ValueAnimator.areAnimatorsEnabled()` / animator duration scale), block touches while animating, and retarget smoothly from current values when interrupted mid-flight.
- Bottom tabs: `BottomChrome.kt` binds the shared mini player + Songs/Albums/Artists tab bar included in browse pages (`res/layout/bottom_chrome.xml`). `ChromeListPage.kt` is the base for pages with that chrome, handling mini-player updates and scroll state via `ListScrollState.kt`. Tab switching resets the back stack so Songs is root and Albums/Artists go back to Songs; album/artist song lists go back to their tab (and Now Playing goes back to the page it was opened from).
- `app/src/main/java/com/example/helloworld/SongListPage.kt` – Songs tab: message/permission state and song list (`ListView` with shared `TrackListAdapter`). Playing a song uses the full library as the playback queue.
- `app/src/main/java/com/example/helloworld/AlbumsPage.kt` – Albums tab: albums grouped by normalized album name (unknown/blank names become “Unknown album”), sorted by name.
- `app/src/main/java/com/example/helloworld/ArtistsPage.kt` – Artists tab: artists grouped by normalized artist name (unknown/blank names become “Unknown artist”), sorted by name.
- `app/src/main/java/com/example/helloworld/DetailSongListPage.kt` – dynamic album/artist song-list page; page ID encodes `album_songs:<name>` or `artist_songs:<name>`. Album songs are sorted by disc then track number; artist songs by album, disc, track, title. Playing a song sends that displayed list as the playback queue.
- `app/src/main/java/com/example/helloworld/TrackListAdapter.kt` / `BrowseListSupport.kt` – shared list adapters for tracks and album/artist rows.
- `app/src/main/java/com/example/helloworld/NowPlayingPage.kt` – Now Playing page: album art, title, artist, back button, previous/play-pause/next, seek bar and elapsed/total time. Layout uses a scrollable middle section and fixed transport controls to fit small screens.
- `app/src/main/java/com/example/helloworld/AlbumArtLoader.kt` – background album art loader shared by the page and service. Uses `ContentResolver.loadThumbnail` on Android 10+ and falls back to `MediaMetadataRetriever` embedded pictures down to minSdk 24; downscales to the requested size, shows a placeholder when art is missing, and generation-guards/cancels requests so stale art never appears after quick skips.
- `app/src/main/java/com/example/helloworld/PlaybackService.kt` – foreground `mediaPlayback` service owning `MediaPlayer`, audio focus/noisy handling, library + playback queue, `MediaSession` (metadata including album art, playback state/progress, seek callback), and notification controls (large icon from album art). `ACTION_PLAY_INDEX` resets the queue to the full library; `ACTION_PLAY_QUEUE` sets the queue from a list of track IDs.
- `app/src/main/java/com/example/helloworld/Track.kt` – track data class (id, title, artist, content URI, normalized album name, disc number, track number). Disc number is queried only on API 29+ where the MediaStore column exists.
- `app/src/main/res/layout/` – `activity_main.xml` (root + `pageContainer`), `bottom_chrome.xml`, `page_song_list.xml`, `page_albums.xml`, `page_artists.xml`, `page_detail_song_list.xml`, `page_now_playing.xml`, `audio_list_item.xml`, and `browse_list_item.xml`. `res/drawable/ic_album_art_placeholder.xml` is the no-art placeholder; `res/values/dimens.xml` defines `album_art_size` (200dp); `res/values/strings.xml` includes tab labels, unknown album/artist strings, and the `song_count` plural.
- Adding a page: subclass `Page` (or `ChromeListPage` for a browse page with mini player + tabs), inflate its layout, register it in `MainActivity`'s initial page list or add handling in `createPageForId`, and navigate via `PageManager.navigateTo(pageId)` / `switchTab(...)`. Navigation uses a back stack; page views stay inflated so list scroll positions are kept when switching tabs or returning from detail/Now Playing, and `ListScrollState` restores them after rotation once data reloads. `AndroidManifest.xml` sets `enableOnBackInvokedCallback="true"` for predictive back gesture support.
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
