# NEON MUSIC — Android source (Android 13+)

Kotlin + Jetpack Compose music player with the agreed black / violet / blue neon design.

## Included in this source
- Local music library using MediaStore (`READ_MEDIA_AUDIO`).
- Direct online audio-stream URL playback using Media3 ExoPlayer.
- Home / mini player, library sorting, favorites, recently played, most played counters, folders, and a basic queue-style playlist collection.
- Playback engine is hosted by a real Media3 `MediaSessionService`; the Activity connects through `MediaController`. Android media notification, lock-screen/system media controls, Bluetooth/headset transport controls, audio-focus handling, and playback continuation when the UI is dismissed are wired through the session.
- LRCLIB lyric search and timestamped LRC parsing. The karaoke view highlights the active line and lets the user seek by tapping a line.
- Persian translation display in karaoke mode through MyMemory. Translation is best-effort, line-by-line and requires internet. It is not guaranteed for every language/song and the service may rate-limit.
- Android `Equalizer` and `BassBoost` effects attached to the active ExoPlayer audio session where the device supports them. Available bands and effects vary by device.
- Song recognition via **AudD REST API**: records 8 seconds of mono PCM from the microphone, wraps it as WAV, sends it to AudD, and stores successful matches in local SharedPreferences history.
- GitHub Actions workflow for building a debug APK artifact.

## Required one-time setup for song recognition
AudD is used as the Shazam alternative because it provides a documented Android-compatible REST API. A new AudD account may receive 300 free recognition requests (subject to current account eligibility/terms). A token is required; there is no reliable unlimited anonymous free recognition endpoint.

1. Create an account and obtain an API token at https://dashboard.audd.io/.
2. Install the app, open **Settings**, and paste the token into the AudD token field.
3. Open **Identify**, grant microphone permission, and tap the neon circle. The app records about 8 seconds and sends the clip to `https://api.audd.io/`.
4. Matches are stored in the app's local recognition history.

Keep the token private. This starter stores it in app-private SharedPreferences for personal use. For a public production release, move the token behind your own backend/proxy; an API token embedded in a distributed app can be extracted.

AudD docs: https://docs.audd.io/ and https://dashboard.audd.io/.

## Build APK with GitHub Actions
1. Upload the contents of this folder (the folder containing `settings.gradle.kts`) to the root of your GitHub repository, branch `main`.
2. Open **Actions** → **Build NEON MUSIC APK** → **Run workflow** (or push to `main`).
3. Download the `neon-music-debug-apk` artifact from the completed workflow.

The workflow produces a debug APK, not a Play Store release-signed APK. Release signing needs your own keystore and GitHub Actions secrets.

## Important limitations — do not mistake these for finished features
- AudD recognition requires the user's own token and internet access; the free allowance is limited and can change. Recognition can fail for quiet/noisy audio or unsupported tracks.
- LRCLIB may return plain lyrics only or no result. Line-synced karaoke requires synced LRC data. Word-by-word karaoke requires word-timed lyric sources and is not guaranteed.
- Translation is best-effort and may be throttled; translated lines are paired by line order, not professionally synchronized translations.
- Playlists are currently a basic single saved collection, not a full multi-playlist CRUD manager. Recent/favorite/history data are local to this installation.
- The source has not been compiled or exercised on a physical Android device in this environment. Run the GitHub Actions workflow and install the generated debug APK to validate device-specific notification, headset, equalizer, and microphone behavior.

## Minimum requirements
- Android 13 (API 33) or newer.
- Internet for online streams, lyrics, translation and AudD recognition.
- Microphone permission for song identification.
