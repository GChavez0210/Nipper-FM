<p align="center">
  <img src="branding/nipper-fm-dog-logo.png" alt="Nipper FM logo" width="280">
</p>

# Nipper FM

Nipper FM is a native Android internet radio app. It finds stations through [Radio Browser](https://www.radio-browser.info/), plays streams directly from broadcasters, and shares one Media3 playback session across the phone, lock screen, home-screen widget, and Android Auto. Listening requires no account. The app inserts no ads.

## What you can do

- **Explore.** Search by station, city, callsign, or frequency where directory data supports it. Use voice search, browse genres, filter by country, or try **Surprise Me**. On launch, Explore preselects the country you're in, using approximate location or the mobile network country. The country shortlist ranks countries by recent clicks across a sample of the most-played stations, with **More countries** opening the full list.
- **Save stations.** Search and sort favorites by name, country, or recently played. Add favorites to Collections, return to the last station, and preview a custom HLS, Icecast, or Shoutcast URL before saving it.
- **See what's on air.** When a broadcaster sends ICY or ID3 metadata, Now Playing, the mini player, the notification, and Android Auto show the artist and song. Cover art comes from the station's `StreamUrl` when it sends one. Otherwise Nipper FM searches the iTunes catalog by artist and title. Turn off **Look up album artwork** in **Playback & Audio** to stop those lookups.
- **Find tracks again.** Recently On Air logs track titles when a broadcaster supplies them. Save individual tracks and copy track information.
- **Control playback.** Use Wi-Fi-only mode with a one-time mobile-data override, choose a buffer profile, switch stream sources, or adjust each station's volume trim. On seekable live streams, rewind 30 seconds or to the start of a shorter window, then use **Go live** to catch up. Settings shows monthly mobile and Wi-Fi streaming totals, with the hourly estimate below **This month**, and can export a playback-error log. Enable headphone or Bluetooth resumption in **Playback & Audio** to resume after reconnecting an audio device.
- **Set a sleep timer.** Choose a duration on the horizontal slider or stop after the current track when track titles are available. Use **Turn off sleep timer** to cancel an active timer. The lock-screen moon indicates the timer's state and opens setup without changing it. If Android blocks the direct launch, tap the **Open sleep timer setup** notification when notifications are enabled.
- **Schedule listening.** Create, edit, or delete recurring station routines in the **Scheduled Listening** section of Settings. Wake-up routines start quietly, ramp up the volume, and use the device's alarm sound if the stream fails.
- **Adjust sound and appearance.** Swipe through global EQ presets or assign a preset to one station. Choose spatial audio and loudness enhancement where supported, and customize the theme and accent. Tablet and landscape displays can show browsing and Now Playing side by side.
- **Listen in the car or from the launcher.** Manage up to six ordered Android Auto presets in Favorites. In the car, presets and playlists show as station-logo tiles, and each Collection appears under **Playlists**. In Settings → **Android Auto**, choose what the steering-wheel Play button starts: the last station, the presets, all favorites, or one Collection. Next and previous then move through that list. Pin station shortcuts from Now Playing or set up to three presets independently for each resizable home-screen widget. Use the Quick Settings tile to return to the last station.
- **Cast to speakers and displays.** Tap the Cast route button in Now Playing to stream stations and podcasts directly to Google Cast devices and speakers. Live radio streams transfer at the live edge, while podcasts preserve playback position. The receiver handles the stream directly while phone notifications, lock screen, and media controls stay synchronized. Phone-only audio features (equalizer, volume trim, live spectrum, and on-device live rewind) are automatically gated while casting.
- **About Nipper FM.** Open the About page from Settings to see the app logo and an introduction. GitHub builds include a **Support the project** link to Buy Me a Coffee. The Google Play version offers an optional one-time **Nipper Fan** badge instead.
- **Back up your setup.** Export favorites, collections, car presets, custom streams, and appearance as JSON. Preview an import before merging or replacing local data.

## Install

<p align="center">
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/GChavez0210/Nipper-FM">
    <img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="80">
  </a>
</p>

[Obtainium](https://github.com/ImranR98/Obtainium) installs the latest release from GitHub and checks for updates. Open the link above on your Android device with Obtainium installed, then tap **Add**.

> [!NOTE]
> To install without Obtainium, open the [latest release](https://github.com/GChavez0210/Nipper-FM/releases/latest), download the `.apk` file under **Assets**, and open it on your device. Android may ask you to allow installs from your browser or file manager. Earlier versions are on the [releases page](https://github.com/GChavez0210/Nipper-FM/releases).

## Build and install

The project uses Kotlin, Compose Material 3, Media3, Room, DataStore, Retrofit, OkHttp, kotlinx.serialization, and Coil. It has one Android module, `:app`, with application ID `app.nipperfm`. The minimum Android version is API 26. The project targets API 36 and compiles with API 37.

Nipper FM has two build flavors under the `distribution` dimension. Both include every feature, including Google Cast. They differ only in how listeners can support the project:

| Flavor | Distributed through | Support option |
|---|---|---|
| **`github`** (default) | GitHub releases and Obtainium | An occasional Buy Me a Coffee prompt and a **Support the project** link on the About page |
| **`play`** | Google Play Store | An optional one-time **Nipper Fan** badge bought through Google Play Billing |

Use the Gradle wrapper with JDK 17 or newer and install Android SDK platform 37. Android Studio can generate `local.properties` with the SDK location.

```bash
./gradlew :app:testGithubDebugUnitTest :app:lintGithubDebug :app:assembleGithubDebug
adb install -r app/build/outputs/apk/github/debug/app-github-debug.apk
```

With multiple devices attached, use `adb devices -l` and specify the serial with `adb -s SERIAL install -r app/build/outputs/apk/github/debug/app-github-debug.apk`. You can also run the `app` configuration from Android Studio.

The Play Store bundle needs the Base64 licensing public key from Play Console (**Monetize with Play → Monetization setup**) to verify badge purchases. A Play release build fails without it.

```bash
./gradlew :app:bundlePlayRelease -PNIPPERFM_PLAY_BILLING_PUBLIC_KEY=<key>
```

## Architecture

| Area | Responsibility |
|---|---|
| [Domain](app/src/main/java/app/openradio/domain) | Station data, ordering, playback status, retries, sleep timing, and audio presets |
| [Data](app/src/main/java/app/openradio/data) | Room-backed favorites, collections, recents and track history, DataStore preferences, and Radio Browser requests |
| [Playback](app/src/main/java/app/openradio/playback) | ExoPlayer, the Media3 library session, audio effects, and the phone's media controller |
| [UI](app/src/main/java/app/openradio/ui) | Explore, Favorites, Now Playing, Settings, and shared appearance and controls |

`RadioService` owns the player. The phone uses a MediaController, while Android Auto and system playback controls use the same session. Room stores the last-known stream URL for saved and recently played stations. Radio Browser requests use a descriptive User-Agent, prefer resolved stream URLs, and can fail over to another mirror.

## Platform and release notes

- Some broadcasters serve plain HTTP. The app accepts those direct stream URLs and uses HTTPS for Radio Browser.
- EQ and spatial audio depend on the device's audio effects. The loudness toggle applies a fixed makeup gain. The spectrum is hidden when live FFT capture is unavailable, and this build does not request microphone access.
- Scheduled listening uses Android's Alarms & reminders access. Wake-up fallback also requires notifications so it can show a Stop action. Routines skip when another station is playing or Android Auto is connected.
- Sideloaded builds appear in Android Auto only after enabling **Unknown sources** in Android Auto's developer settings.

## License

Copyright © 2026 Gabriel Chavez.

Nipper FM’s original source code is licensed under the [Apache License, Version 2.0](LICENSE). You may use, modify, and redistribute the code, including commercially, under its terms.

The source license does not grant trademark rights in the Nipper FM name, logos, or other project branding. Section 6 permits customary use when describing the origin of the code and reproducing applicable notices.

Third-party libraries, services, and media remain subject to their respective terms. Keep applicable license texts and notices when distributing builds. All builds include Google Play services components for Google Cast, and the Play Store build also includes Google Play Billing. These components are covered by Google's own terms.

## Support Nipper FM

<p align="center">
  <a href="https://buymeacoffee.com/gchavez0210">
    <img src="https://cdn.buymeacoffee.com/buttons/v2/default-yellow.png" alt="Buy Me a Coffee" width="220">
  </a>
</p>

Your support helps fund ongoing development and testing.
