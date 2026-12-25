# AGENTS.md

## Project structure

Minimal Kotlin Android music player (no AndroidX, no external dependencies).

- `app/src/main/java/com/example/helloworld/MainActivity.kt` – single activity: runtime permissions, audio list, bottom player bar (seek bar, elapsed/total time, transport buttons), binds to `PlaybackService`.
- `app/src/main/java/com/example/helloworld/PlaybackService.kt` – foreground `mediaPlayback` service owning `MediaPlayer`, audio focus/noisy handling, queue, `MediaSession` (metadata, playback state/progress, seek callback), and notification controls.
- `app/src/main/java/com/example/helloworld/Track.kt` – track data class (id, title, artist, content URI).
- `app/src/main/res/layout/` – `activity_main.xml` (list + player bar) and `audio_list_item.xml`.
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
