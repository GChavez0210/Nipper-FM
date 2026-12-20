# Nipper FM Sleep Sounds v3

The offline catalog contains twelve sounds: nine field recordings and three generated noise beds. The recordings each use one unique take, not a short clip repeated inside a longer file. All sounds work offline. `SleepSoundService` retains its single Media3 player and its start and sleep-timer fades.

## Rebuild and verify

Use Python 3.11+ and FFmpeg with `libopus` and `ffprobe`. Download the full-quality files listed below into a directory outside the repository. The app does not download them. The builder verifies SHA-256 against the pinned source files before it changes any resources.

| Sound | Save as | CC0 source | Published file |
|---|---|---|---|
| Rain | `rain.wav` | [Light Rain Distant Thunder July 5th 2016, kvgarlic](https://commons.wikimedia.org/wiki/File:Light_Rain_Distant_Thunder_July_5th_2016.wav) | [WAV](https://upload.wikimedia.org/wikipedia/commons/b/b6/Light_Rain_Distant_Thunder_July_5th_2016.wav) |
| Thunderstorm | `thunderstorm.flac` | [Rain and Thunder #2, Joseph Sardin](https://bigsoundbank.com/rain-and-storm-2-s0740.html) | [FLAC](https://bigsoundbank.com/UPLOAD/flac/0740.flac) |
| Campfire | `campfire.wav` | [Big branching fire #3, Joseph Sardin](https://bigsoundbank.com/big-branching-fire-3-s0989.html) | [Broadcast WAV](https://bigsoundbank.com/UPLOAD/bwf-en/0989.wav) |
| Rain on the roof | `849800__myloop__rain-in-munich-westpark.wav` | [myLoop, Freesound #849800](https://freesound.org/s/849800/) | [Pack 46669](https://freesound.org/people/myLoop/packs/46669/) |
| Ocean waves | `852108__myloop__sailboat-bow.wav` | [myLoop, Freesound #852108](https://freesound.org/s/852108/) | [Pack 46669](https://freesound.org/people/myLoop/packs/46669/) |
| Night ambience | `857809__myloop__bayerwald-wiesn-bavaria-meadow.wav` | [myLoop, Freesound #857809](https://freesound.org/s/857809/) | [Pack 46669](https://freesound.org/people/myLoop/packs/46669/) |
| AC Hum | `848302__myloop__radom-reisting.wav` | [myLoop, Freesound #848302](https://freesound.org/s/848302/) | [Pack 46669](https://freesound.org/people/myLoop/packs/46669/) |
| Forest ambience | `848234__myloop__munich-waldfriedhof.wav` | [myLoop, Freesound #848234](https://freesound.org/s/848234/) | [Pack 46669](https://freesound.org/people/myLoop/packs/46669/) |
| Soft river water | `848970__myloop__ammer-near-ammersee.wav` | [myLoop, Freesound #848970](https://freesound.org/s/848970/) | [Pack 46669](https://freesound.org/people/myLoop/packs/46669/) |

White, pink, and brown noise use deterministic generator seeds. Brown noise is high-passed at 25 Hz before blending. The source recipes preserve the recorded channel count, including native mono for campfire.

```sh
python3 tools/build_sleep_loops.py /path/to/originals
# Or update only the six Freesound selections from the downloaded pack:
python3 tools/build_sleep_loops.py /path/to/pack --only fan forest river rain-roof ocean night
PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s tools -v
```

The recordings run approximately 18–87 seconds each, and the generated noises run approximately 30 seconds each. The twelve Ogg resources total 5,081,201 bytes. The v3 test ceiling is 6 MB for audio assets, not the APK size. The manifest records sample counts, exact durations, creators, license, source and asset hashes, and edits.

## How the loop is built

The builder renders a circular overlap into PCM, then applies one gain to the period and encodes it once. Neither end of the file is faded to silence. In the Android reproduction, a 12,000-frame unaligned Ogg Opus file emitted 12,168 frames per period, matching its final packet's 168 frames of discard padding. With 20 ms Opus packets (960 frames) and 312 frames of encoder pre-skip, the builder trims up to 959 frames from the source crop **before** blending, so the period plus pre-skip fills whole packets. There is then nothing to discard at the end. CI checks the encoded pre-skip and zero tail padding on all twelve files, as well as the decoded length and file hash.

## Check Android playback

`SleepSoundSessionTest` switches through all twelve resources and observes a natural wrap for each. For an output-path test, install the GitHub debug and instrumentation APKs on a Linux emulator with audio output routed to PulseAudio/PipeWire. Have `adb`, `parec`, FFmpeg, and NumPy available. Do not run other audio on the emulator during capture.

```sh
./gradlew :app:assembleGithubDebug :app:assembleGithubDebugAndroidTest
pactl list short sources
pactl list short sink-inputs
python3 tools/probe_sleep_output.py <monitor-source> <qemu-sink-input-id> <capture-dir>
```

The probe compares a long pre-rendered WAV reference, a repeated WAV, and repeated packet-aligned Opus through the app's service. Add `--modes opus` to reproduce the unaligned tail-padding failure. On the API 37 emulator, unaligned Opus added 3.50 ms to every interval in a 93-wrap run. The aligned run had zero median added time across 117 wraps and no comparable level drop. Some intervals still exceeded the strict 2 ms timing threshold; WAV and the reference also showed intermittent outliers. This isolates the repeat-correlated gap, not every possible output or device glitch.

Before publishing, listen on the target phone over speaker and Bluetooth, with the screen off, for clicks, gaps, or conspicuous recurring events. Verify timer expiry near a wrap, audio focus, disconnect behavior, and handoff to radio or podcasts.
