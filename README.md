# Open Music for Android

A separate, local Android music player for publicly streamable [Audius](https://audius.co/) tracks. It needs no Spotify account, Premium subscription, or Audius sign-in. The app adds no advertising or analytics.

This project was started from the Android host of [Spotifast Android](https://github.com/iambatuw/spotifast-android), then separated from its Spotify authentication and librespot playback code. The upstream MIT notice remains in [LICENSE](LICENSE).

## Available now

- Browse 50 trending Audius tracks or search by title and artist in a dark-themed interface with track artwork.
- Play public tracks inside the Android app with queue support, background playback, media notification controls (previous, play/pause, next), seek bar, shuffle, and repeat modes.
- Save favorites, browse listening history, and manage custom local playlists.
- Import saved song names and playlist groupings from Spotify's **Account data** ZIP or `YourLibrary.json` using Android's file picker. The app reads `YourLibrary.json` and `Playlist*.json`, deduplicates songs, and keeps only titles, artists, and playlist names in private app storage. It does not upload the export or ask for a Spotify password.
- Tap an imported song or scan batches on Audius to find exact matches or choose from close results. Unmatched Spotify songs remain visible as names but cannot be played from Audius.

To obtain the export, use Spotify's [Account Privacy page](https://www.spotify.com/account/privacy/) and choose **Download your data → Account data**. Spotify prepares the file; after downloading it, choose it in the app. This is a one-file import, not a live Spotify account connection. Spotify's current Personal API tier requires the app owner to have Premium, so a direct Free-account sync cannot be promised.

## Build

Install JDK 17 and Android SDK 35, set `ANDROID_HOME`, then run:

```sh
cd android
./gradlew assembleDebug
```

The debug APK is at `android/app/build/outputs/apk/debug/app-debug.apk`. The project has no native Rust dependency.

## Verification and limits

The APK was built and launched in an x86_64 Android emulator. Audius returned its trending list, a public stream entered the Android `PLAYING` state, and pausing reported 16 seconds of progress. A synthetic Spotify data ZIP imported three unique songs and remained available after restarting the app. Physical-device audio output and a real Spotify export still need testing.

Audius has a different catalog from Spotify. A song saved on Spotify might be unavailable on Audius; the app does not substitute a different recording automatically. Some Audius tracks are access-gated and are excluded from the public list. Music availability depends on Audius and the artists who publish there. See the [Audius API](https://docs.audius.co/api/) and [Open Music License](https://openaudiofoundation.org/open-music-license.pdf).
