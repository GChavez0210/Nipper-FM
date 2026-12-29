<p align="center">
  <img src="branding/nipper-fm-dog-logo.png" alt="Nipper FM logo" width="280">
</p>

# Nipper FM

Nipper FM is a native Android internet radio and podcast app. It finds stations through [Radio Browser](https://www.radio-browser.info/), plays streams directly from broadcasters, and shares one Media3 playback session across the phone, lock screen, home-screen widget, Android Auto, and Google Cast. It also plays podcasts from publisher RSS feeds and bundled offline sleep sounds. Listening requires no account. The app inserts no ads.

## What you can do

The app has four tabs: **Explore**, **Favorites**, **Podcasts**, and **Sleep**.

### Find stations

- **Search and browse.** Search by station, city, callsign, or frequency where directory data supports it. Use voice search, browse genres and moods, filter by country, or try **Surprise Me**, which favors stations you haven't played.
- **Your country first.** On launch, Explore preselects the country you're in, using approximate location or the mobile network country. The country shortlist ranks countries by recent clicks across a sample of the most-played stations. **More countries** opens the full list.
- **Custom streams.** Preview an HLS, Icecast, or Shoutcast URL before saving it as a favorite.

### Organize favorites

- **Sort and filter.** Filter favorites by name, location, country, or tag. Sort by recently added, name, country, recently played, or your own **Custom order**. The chosen sort is saved and also orders your favorites in Android Auto.
- **Reorder by drag and drop.** Tap the reorder button next to the sort menu, then drag a station by its handle or long-press it. Reordering inside a Collection only moves that Collection's stations. TalkBack users get Move up, Move down, Move to top, and Move to bottom actions.
- **Collections.** Put a station in as many Collections as you like, such as Commute or Late Night. Filter the list by Collection from the chip row.
- **List or grid.** Switch between a list and a grid of station logos from the top bar. In the grid, tap to play and long-press for options.
- **Station options.** From each station's menu, manage its Collections, pin it to the car presets, set a custom logo from an image on your device or a URL, or remove it from favorites.
- **Quick access.** Return to the last station from the **Resume listening** card, and play recent or pinned stations from **Quick Play**.
- **Start screen and recents.** In Settings → **Favorites & Start Screen**, choose whether the app opens on Explore, Favorites, or Podcasts. Pick the sort and layout, and hide **Recently Played** from the Favorites screen if it gets cluttered.

### See what's on air

- **Artist and song.** Nipper FM reads ICY `StreamTitle`, ID3 `TIT2`/`TPE1`/`TXXX`/`PRIV` frames, and HLS `#EXTINF` attributes. It also polls a station's own now-playing endpoint where supported: Icecast `status-json.xsl`, StreamTheWorld/Triton, and Radio Deejay. Now Playing, the mini player, the notification, the lock screen, Android Auto, and Cast show the song title first, then the artist, then the station. During talk and ad breaks the song clears back to the programme or station name.
- **Cover art.** In order of preference, Nipper FM uses:
  1. cover art embedded in the stream (ID3 `APIC`);
  2. an image URL the station sends;
  3. an iTunes catalog match on both artist and title, searched in your country's store first.

  Otherwise it shows the station logo. To stop the iTunes lookups, turn off **Look up album artwork** in **Playback & Audio**.
- **Recently On Air.** Track titles are logged when a broadcaster supplies them. Save individual tracks and copy track information.
- **Identify song.** When Shazam, SoundHound, or Google Song Search is installed, Now Playing offers **Identify song** for live radio. Playback keeps running while the app listens. The button is hidden while audio plays through headphones.

### Control playback

- **Data and quality.** Use Wi-Fi-only mode with a one-time mobile-data override, choose a buffer profile, switch to another source for the same station, or adjust each station's volume trim.
- **Reliable streams.** When a stream fails, Nipper FM retries automatically, prefers a URL that worked before, and fails over to an alternate feed when one is available. A station that failed last time is marked in your lists until it plays again.
- **Live rewind.** On HLS, Icecast, and Shoutcast streams, go back 30 seconds from an on-device buffer, then use **Go live** to catch up.
- **Usage and diagnostics.** Settings shows monthly mobile and Wi-Fi streaming totals, with an hourly estimate below **This month**. You can export a playback-error log that also records failovers and missed artwork lookups.
- **Resume on reconnect.** Turn on headphone or Bluetooth resumption in **Playback & Audio** to pick up again after reconnecting an audio device.

### Sleep and wake up

- **Sleep timer.** Choose a duration on the horizontal slider, add 15 minutes, or stop after the current track when track titles are available. Audio fades out over the last 10 seconds. The lock-screen moon shows the timer's state and opens setup without changing it. If Android blocks the direct launch, tap the **Open sleep timer setup** notification when notifications are enabled.
- **Sleep sounds.** The **Sleep** tab plays 12 bundled loops that work offline: rain, rain on the roof, thunderstorm, ocean waves, campfire, night ambience, AC hum, forest ambience, soft river water, and white, pink, and brown noise. Sounds fade in, work with the sleep timer, and stop any radio or podcast that's playing. The creators and licences are listed under **Sleep sound credits** on the About page.
- **Scheduled listening.** Create, edit, or delete recurring station routines in Settings → **Scheduled Listening**. Wake-up routines start quietly, ramp up the volume, and play the device's alarm sound if the stream fails.

### Podcasts

- **Discover.** Browse podcasts by tag, see the **Top 50** chart, and search for shows. Follow a show, or add one by RSS URL.
- **Listen.** Episodes stream from the publisher's feed. Your place in each episode is saved, and Now Playing offers playback speeds from 0.75× to 2×. Lists are cached on the device, refreshed daily in the background when the device is online, and still available during directory outages.

### Sound and appearance

- Swipe through global EQ presets or set a preset for one station. Turn on spatial audio and loudness enhancement where the device supports them. The live spectrum shows only when the device can capture it.
- Choose a light or dark theme, a dark style, and an accent colour. Tablets and landscape screens show browsing and Now Playing side by side.
- **Languages.** Both GitHub and Google Play builds support English and U.S. Spanish (`es-US`). On Android 13 and newer, you can pick Nipper FM's language independently in Android's **App languages** settings. Other Spanish locales fall back to the U.S. Spanish translation, and unsupported non-Spanish locales fall back to English. Station names, track titles, and podcast publisher text stay in their original language.

### In the car

- **Four tabs.**
  - **Home:** your car presets (or top favorites) and **Jump Back In**.
  - **Library:** All Favorites, each Collection, and Recently Played.
  - **Podcasts:** in-progress episodes, followed shows, and top shows.
  - **Explore:** Surprise Me, moods, countries, genres, and popular stations.

  Presets and playlists can show as station-logo tiles or as rows.
- **Car presets.** Pin up to six favorites in your own order from Favorites.
- **Steering-wheel buttons.** In Settings → **Android Auto**, choose what Play starts: the last station, the presets, all favorites, or one Collection. Next and previous move through that list. When nothing is playing, Next and Previous also start it, for steering wheels without a Play button. When the car connects, it shows the station Play would start, without playing anything.
- **Voice.** Requests like "play some jazz", "radio from Mexico", a station name, a spoken frequency, or "play my podcasts" work, and misheard names are tolerated. Favorites whose names match the request win.
- **Now Playing actions.** Favorite the station, rewind 30 seconds, go live, Surprise Me, and change podcast speed.

### Home screen and launcher

- Resizable widget with up to three presets per widget.
- Station shortcuts pinned from Now Playing.
- A Quick Settings tile and an Assistant shortcut for the last station.

### Cast to speakers and displays

- Tap the Cast button in Now Playing to send stations and podcasts to Google Cast devices. Receivers show **Nipper FM**.
- Live radio transfers at the live edge, and podcasts keep their position.
- Phone notifications, the lock screen, and media controls stay in sync.
- Phone-only features (equalizer, volume trim, live spectrum, and on-device rewind) are unavailable while casting. When a transfer fails, Nipper FM explains why and offers to play on the phone.

### Back up and support

- **Backup.** Export favorites, Collections, car presets, custom order, custom streams, custom logos, and appearance as JSON. Preview an import before merging it with your data or replacing it.
- **About.** The About page shows the app's introduction and the sleep sound credits. GitHub builds include a **Support the project** link to Buy Me a Coffee. The Google Play version offers an optional one-time **Nipper Fan** badge instead.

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
| [Domain](app/src/main/java/app/openradio/domain) | Station data, favorites sorting and ordering, car playlists, voice matching, playback status, retries, metadata parsing, sleep timing, and audio presets |
| [Data](app/src/main/java/app/openradio/data) | Room-backed favorites, Collections, custom order, recents, track history, stream health, and podcasts; DataStore preferences; Radio Browser, podcast directory, RSS, now-playing, and iTunes artwork clients |
| [Playback](app/src/main/java/app/openradio/playback) | ExoPlayer, the Media3 library session for the phone, Android Auto, and Cast, track-info enrichment, live time-shift, audio effects, sleep sounds, and the phone's media controller |
| [UI](app/src/main/java/app/openradio/ui) | Explore, Favorites, Podcasts, Sleep, Now Playing, Settings, and shared appearance and controls |

`RadioService` owns the player. The phone uses a MediaController, while Android Auto, Cast, and system playback controls use the same session. `TrackInfoPlayer` wraps the player the session exposes: it rewrites track metadata and cover art, and lets Next and Previous start playback from idle. Sleep sounds use a separate `SleepSoundService`. Room (schema version 7) stores the last-known stream URL for saved and recently played stations. Radio Browser requests use a descriptive User-Agent, prefer resolved stream URLs, and can fail over to another mirror.

## Platform and release notes

- Some broadcasters serve plain HTTP. The app accepts those direct stream URLs and uses HTTPS for Radio Browser.
- EQ and spatial audio depend on the device's audio effects. The loudness toggle applies a fixed makeup gain. The spectrum is hidden when live FFT capture is unavailable, and this build does not request microphone access.
- Scheduled listening uses Android's Alarms & reminders access. Wake-up fallback also requires notifications so it can show a Stop action. Routines skip when another station is playing or Android Auto is connected.
- Sideloaded builds appear in Android Auto only after enabling **Unknown sources** in Android Auto's developer settings.
- Language switching caveats: active sleep-sound media controls keep the previous language until a sound is restarted; the two fixed launcher shortcuts follow the device language rather than the per-app language; previously pinned station shortcuts keep the long label they were created with; and playback items that were already loaded, including on a Cast receiver, and cached car search results keep the previous language until they are loaded again.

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
