<img src="docs/icon.svg" alt="" width="96">

# Bowerbird

A personal Android app for watching YouTube, and later Rumble, with a feed that adapts to what
you actually watch and is never flooded by a single channel.

Bowerbird is for sideloading. It is not on any app store, has no server, and keeps your
history on your phone. It is named after the bird that collects things it likes.

> **Status: early development.** The YouTube part is usable. Rumble is still to come. See [Status](#status).

## Features

- **For you:** a personal feed, mostly from your subscriptions, with limits on how often any
  one channel can appear.
- **New to you:** recommendations from channels you don't subscribe to, found through videos
  you enjoyed.
- **Subscriptions:** a plain chronological list, with no algorithm.
- **Search, channel pages and history.** You can remove single videos or everything.
- **Live streams** with live chat.
- **Background playback** with the screen off, picture-in-picture, and a mini-player.
- **Why am I seeing this?** shows the real numbers behind every recommendation.
- Settings for how much of For you comes from new channels, for hiding Shorts, and for pausing
  the watch history.
- Up to 1080p, with separate limits for Wi-Fi and mobile data in the settings.
- Opens YouTube links that you tap or share.
- **Connect YouTube** to copy your subscriptions and likes once a day, from the channel you
  choose. Or import subscriptions from Google Takeout, NewPipe or PipePipe.

Bowerbird only reads from your YouTube account. Subscribing in the app doesn't change it, and
videos are played without it.

## Status

Tested on a Galaxy S22+ with Android 16 on December 27, 2026. Everything under
[Features](#features) works there, except that importing from a file
has only been tested on a computer. It has not had long-term use yet.

Still to come:

- Sending chat messages, and a list of live streams
- Rumble in the app. Playing its live streams and reading its chat already worked in a test
- Backup and an update check

## How it works

| Module | Purpose |
|---|---|
| `:app` | User interface |
| `:core:model` | Shared data types |
| `:core:data` | Database, subscriptions and history |
| `:core:player` | Playback, also in the background |
| `:core:recommend` | Recommendation engine, plain Kotlin with no Android or network code |
| `:source:api` | The interface that every video source implements |
| `:source:youtube` | YouTube search, channels, streams and live chat |
| `:source:rumble` | Rumble streams and live chat, not connected to the app yet |
| `third_party/PipePipeExtractor` | YouTube page parsing, as a git submodule |

**YouTube** is played through SABR, the streaming protocol YouTube's own players use. The
extractor and SABR code come from [PipePipe](https://github.com/InfinityLoop1308/PipePipe).
The player side was ported from ExoPlayer 2 to Media3. YouTube's player JavaScript runs in a
WebView on the phone, not on anyone's server. If SABR fails, the app falls back to direct
stream addresses.

**Rumble** pages and chat are read with ordinary requests. Stream addresses are requested from
inside a real rumble.com page in a WebView when Rumble refuses ordinary requests.

**Recommendations** are computed on the phone. Each video is scored on how much you enjoy its
channel and topics, how fresh it is, and a few smaller signals. The feed is then built one video
at a time under fixed rules:

- never two videos in a row from one channel, and at most 2 in any 10
- 3 to 6 videos per channel per day, depending on how much you like it, even if you refresh
- a topic ranks lower the more of the feed it already fills
- videos you keep scrolling past fade away

**New channels** come from the lists YouTube shows next to videos you liked or watched to the
end. Those are requested without your account, and each video contributes at most 12
suggestions.

**Learning:** the app remembers what it knew about each recommendation when it showed it, and
compares that with what you did next. From the last 30 days of this it adjusts how much each
signal counts, always pulled toward the defaults. Clearing the history starts it over.

If there isn't enough to show, the feed gets shorter instead of breaking the channel rules.

## Building

You need Android Studio (its bundled JDK 25 works) and the Android SDK with platform 37.1.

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

### Connecting YouTube

This needs a project of your own in the [Google Cloud console](https://console.cloud.google.com/),
with the YouTube Data API turned on. Create a client of the type "Desktop app", copy
`google-client.properties.example` to `google-client.properties`, and enter the client's ID and
secret. Git ignores that file. Everything else works without it.

### Releases

1. Once, copy `keystore.properties.example` to `keystore.properties` and enter the path and
   passwords of your signing key. Git ignores that file. If you don't have a key yet, this
   creates one and asks for a password:

   ```powershell
   & "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -keystore "$HOME\.android\bowerbird-release.jks" -alias bowerbird -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Bowerbird"
   ```

2. Set the version in [version.properties](version.properties). `versionCode` must go up every
   time.
3. Build the APK, which ends up in `app/build/outputs/apk/release/app-release.apk`:

   ```sh
   ./gradlew :app:assembleRelease
   ```

Keep a backup of the key and its password. Without them you can't update an installed app.

### Tests

```sh
./gradlew :core:recommend:test :core:data:testDebugUnitTest
```

These tests talk to the real YouTube, and quickly show whether it changed something:

```sh
./gradlew :source:youtube:testDebugUnitTest -Plive
```

To open a video from a computer, without sound in debug builds:

```sh
adb shell "am start -a android.intent.action.VIEW -d 'https://youtu.be/aqz-KE-bpKQ' \
  --ez mute true se.cuplex.bowerbird.debug"
adb logcat -s BowerbirdPlayer
```

## Good to know

- Bowerbird is unofficial and not affiliated with YouTube, Google or Rumble. Playing YouTube
  outside its own apps, especially in the background, is against its terms of service.
- Both sites change without notice, so playback will break from time to time. YouTube fixes
  usually arrive by updating the extractor submodule.

## License

[GPL-3.0](LICENSE), because Bowerbird includes code from PipePipe. If you give someone the
app, you must also offer them its source code. Ported files name their origin at the top.

Titles are set in [Bricolage Grotesque](https://github.com/ateliertriay/bricolage), under the
[SIL Open Font License](third_party/fonts/BricolageGrotesque-OFL.txt).
