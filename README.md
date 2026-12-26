# Bowerbird

A personal Android app for watching YouTube and Rumble in one place, with a feed that
adapts to what you actually watch and is never flooded by a single channel.

Bowerbird is for sideloading. It is not on any app store, has no server, and keeps your
history on your phone.

> **Status: early development.** The current build is a feasibility test with a plain test
> screen, not a usable app yet. See [Status](#status).

## Planned features

- **For you:** a personal feed, mostly from your subscriptions, with limits on how often any
  one channel can appear.
- **New to you:** recommendations from channels you don't subscribe to.
- **Subscriptions:** a plain chronological list, with no algorithm.
- **Live:** live streams from YouTube and Rumble, with chat.
- Background playback with the screen off, and picture-in-picture.
- Importing subscriptions, likes and the last 30 days of watch history, so the feed is
  personal from the start.
- An explanation for every recommendation.

## Status

Tested on a Galaxy S22+ with Android 16 on December 26, 2026:

| Feature | Result |
|---|---|
| YouTube video at 1080p through SABR | Works. A 10½-minute video played to the end without stalling |
| Seeking | Works, 1 to 2 seconds |
| YouTube live stream with live chat | Works in a short test |
| Rumble live stream with live chat | Works in a short test |
| Playback with the screen off | Works |
| YouTube without SABR | Failed in the first test, cause not yet known |

The recommendation engine is written and tested on a computer, but not connected to the app yet.

Everything else under [Planned features](#planned-features) is still to be built.

## How it works

| Module | Purpose |
|---|---|
| `:app` | User interface and, for now, the feasibility test |
| `:core:model` | Shared data types |
| `:core:recommend` | Recommendation engine, plain Kotlin with no Android or network code |
| `:source:youtube` | YouTube streams and live chat |
| `:source:rumble` | Rumble streams and live chat |
| `third_party/PipePipeExtractor` | YouTube page parsing, as a git submodule |

**YouTube** is played through SABR, the streaming protocol YouTube's own players use. The
extractor and SABR code come from [PipePipe](https://github.com/InfinityLoop1308/PipePipe).
The player side was ported from ExoPlayer 2 to Media3. YouTube's player JavaScript runs in a
WebView on the phone, not on anyone's server.

**Rumble** pages and chat are read with ordinary requests. Stream addresses are requested from
inside a real rumble.com page in a WebView when Rumble refuses ordinary requests.

**Recommendations** are computed on the phone. Each video is scored on how much you enjoy its
channel and topics, how fresh it is, and a few smaller signals. The feed is then built one video
at a time under fixed rules:

- never two videos in a row from one channel, and at most 2 in any 10
- 3 to 6 videos per channel per day, depending on how much you like it, even if you refresh
- a topic ranks lower the more of the feed it already fills
- videos you keep scrolling past fade away

If there isn't enough to show, the feed gets shorter instead of breaking the channel rules.

## Building

You need Android Studio (its bundled JDK 25 works) and the Android SDK with platform 37.0.

```sh
git clone --recurse-submodules <repository>
cd Bowerbird
```

If you already cloned without submodules, run `git submodule update --init`.

Create `local.properties` with the path to your SDK:

```properties
sdk.dir=C:/Users/you/AppData/Local/Android/Sdk
```

Then build, and install on a connected phone (Android 8.0 or later):

```sh
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release builds are signed when `keystore.properties` exists in the project root with
`storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Neither that file nor the keystore
belongs in git.

Run the recommendation tests with `./gradlew :core:recommend:test`.

### Running the feasibility test from a computer

```sh
adb shell "am start -n se.cuplex.bowerbird.debug/se.cuplex.bowerbird.MainActivity \
  --es url 'https://www.youtube.com/watch?v=aqz-KE-bpKQ' --es client SABR --ez mute true"
adb logcat -s BowerbirdSpike
```

`client` is `SABR`, `VISION_OS`, `TV` or `RUMBLE`. With `RUMBLE`, leave out `url` to play the
first live stream found.

## Good to know

- Bowerbird is unofficial and not affiliated with YouTube, Google or Rumble. Playing YouTube
  outside its own apps, especially in the background, is against its terms of service.
- Both sites change without notice, so playback will break from time to time. YouTube fixes
  usually arrive by updating the extractor submodule.

## License

[GPL-3.0](LICENSE), because Bowerbird includes code from PipePipe. If you give someone the
app, you must also offer them its source code. Ported files name their origin at the top.
