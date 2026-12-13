# Temo Downloader

An open-source Android app to download video and audio from any link — no ads, no tracking, no account.

Created by TeMoGiN.

## What it does

- **Download from any link** — YouTube, Facebook, X, TikTok, Instagram, Dailymotion, Vimeo, Twitch, Reddit and the 1000+ sites yt-dlp supports. Paste a link and every available quality is listed.
- **Pick the quality** — every video quality the source offers (1080p, 720p, 480p …) plus a "Best quality" entry. Each row shows what the source actually reports: the height, the container, the size and the codec. When the source says nothing, the app reads the size out of the file's own header rather than guessing.
- **Audio only** — download just the sound as MP3 or M4A.
- **Download a clip** — pick a start and an end mark in tenths of a second and download only that part, video or audio. The real picture at each mark is fetched as you set it, and ten seconds from a mark can be watched in the built-in player before committing.
- **Real progress** — a determinate bar and a percentage in the notification and on screen, with speed and time left, and bytes received plus speed when the source reports no total size.
- **Similar videos** — paste a link and the app searches YouTube for the same video name and for the same actor, and lists what it finds; a tap sends one to the download screen.
- **Download history** — every finished file in one place, with open and share.
- **In-app player** — play finished downloads inside the app, with a seek bar, and cut a clip from the player itself.
- **Share to app** — share any video or audio link from another app to Temo Downloader and it starts at once.
- **Engine update** — an "Update download engine" button updates yt-dlp to its latest release without updating the app.

## Privacy

- **No ads, no tracking, no analytics, no account.**
- Everything runs **on your device**: the app uses a bundled yt-dlp engine, and no data is sent to any server of ours (there is no server).
- The app needs the internet to read the video's information and to download it — that is a direct connection between your device and the video site.
- Files are saved to your Downloads folder: `Downloads/Temo`.

## Personal use

The app is for personal use: download videos you own or are allowed to download (your own videos, or content licensed for download). Respecting copyright is your responsibility.

## Install (from GitHub Releases)

1. Open the [Releases](https://github.com/TeMoGiN/temo/releases) page on your phone.
2. Download the latest `app-debug.apk` (or `Temo-vX.Y.Z.apk`).
3. Open the file and install it — Android will ask you to allow installs from unknown sources, which is expected because the app is not on Play Store.
4. The first launch prepares the download engine (a few seconds); after that, paste any link and download.

> Note: the APK built by GitHub Actions is a debug build signed with the public debug key. It is safe to install, and the whole source is here to review.

## Build from source

```bash
git clone https://github.com/TeMoGiN/temo.git
cd temo
./gradlew assembleDebug
# the APK lands in: app/build/outputs/apk/debug/app-debug.apk
```

Requirements: JDK 17 and the Android SDK (API 34) — the same setup the GitHub Actions workflow uses (see `.github/workflows/build-apk.yml`). The project builds with Gradle 8.7 and Android Gradle Plugin 8.5.2, `minSdk` 24, `targetSdk` 34, package `com.temoogin.temo`.

The repository ships without `gradle/wrapper/gradle-wrapper.jar`, so a plain `./gradlew` needs Gradle 8.7 installed; otherwise run `gradle assembleDebug` with Gradle 8.7 on the path.

## How it works

- **Language:** Kotlin. **UI:** dark theme, twelve languages including Arabic (RTL). **Minimum Android:** 7.0 (API 24).
- **Download engine:** [ytdlp-android](https://github.com/yausername/youtubedl-android) `0.18.1` (the `io.github.junkfood02.youtubedl-android` library). It runs yt-dlp on the device itself, with Python and yt-dlp bundled in the app, plus FFmpeg for merging, clipping and audio extraction. Because the engine is yt-dlp, the app works with any site yt-dlp supports without per-site code.
- **Downloads:** a foreground service with a progress notification, saving to `Downloads/Temo`.
- **Clips:** yt-dlp's own `--download-sections "*start-end"` with `--force-keyframes-at-cuts`.
- **Quality detection:** the format's own height first, then the format note, the format id, the file name in the stream URL, the video's top-level data, and finally the MP4 header read with a ranged request (`moov → trak → tkhd`, 16.16 fixed point). WebM is left as unknown rather than guessed.

## Layout

```
app/src/main/java/com/temoogin/temo/   Kotlin sources
app/src/main/res/                      layouts, drawables, one strings.xml per language
.github/workflows/build-apk.yml        CI that builds the debug APK
CHANGELOG.md                           release notes
version.json                           current version, read by "Check for updates"
```

## Licence

This project is licensed under **GPL-3.0** (see `LICENSE`) — the same licence as the ytdlp-android library it depends on.

## Credits

- [yt-dlp](https://github.com/yt-dlp/yt-dlp) and its contributors
- [ytdlp-android](https://github.com/yausername/youtubedl-android) — yausername and JunkFood02
