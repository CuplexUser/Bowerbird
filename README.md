<img src="docs/icon.svg" alt="" width="96">

# Bowerbird

A personal Android app for watching YouTube and Rumble, with a feed that adapts to what
you actually watch and is never flooded by a single channel.

Bowerbird is for sideloading. It is not on any app store, has no server, and keeps your
history on your phone. It is named after the bird that collects things it likes.

> **Status: early development.** Everything planned is built, but not all of it has been used
> much yet. See [Status](#status).

## Features

- **For you:** a personal feed, mostly from your subscriptions, with limits on how often any
  one channel can appear.
- **New to you:** recommendations from channels you don't subscribe to, found through videos
  you enjoyed.
- **Nest:** a few channels of your own choice, in your own order. Tap one and pick from its videos,
  newest first. Nothing gets in there by itself, and it doesn't matter whether you are subscribed.
- **Subscriptions:** a plain chronological list, with no algorithm.
- **Channels:** all your subscriptions on one page, by newest video, last watched, most watched, or
  name.
- **Live:** what your channels are streaming now, and popular streams from both sites.
- **Live chat** with channel emotes. Messages that moderators remove disappear here too. You can
  write yourself, hide people or words, and read the recorded chat of past YouTube streams.
- **Comments and likes** of YouTube videos. Tap a time in a comment to jump there.
- **YouTube and Rumble** in the same feeds. Rumble can be turned off.
- **Search, channel pages and history.** You can remove single videos or everything. The same goes for
  your recent searches, which are kept separately for videos and for your channels.
- **Downloads** to watch without internet, by default only on Wi-Fi and up to 720p. You can save a copy
  as an ordinary MP4 file.
- **Just listen:** the Listen button leaves the picture out, and with the screen off that happens by
  itself. An hour of YouTube then takes about 55 MB. The picture isn't even downloaded, except on
  Rumble, where the sound comes with the smallest picture there is.
- **Background playback**, in a small window over other apps or with only the sound, and a
  mini-player.
- **Library:** your history, downloads and playlists in one place.
- **Playlists** with videos from both sites, which play on by themselves. Drag the videos into the
  order you want. You can import your playlists from YouTube, except Watch later, which YouTube
  doesn't let apps read.
- **Why am I seeing this?** shows the real numbers behind every recommendation.
- Settings for how much of For you comes from new channels, for hiding Shorts, and for pausing
  the history.
- **Fill the screen:** spread two fingers in fullscreen to remove the black bars, and pinch to see
  the whole picture again.
- **Brightness in fullscreen:** hold a finger on the left side of the video, then slide up or down.
- Up to 1080p, with separate limits for Wi-Fi and mobile data in the settings.
- **Your own look:** light, dark and nearly black themes in six colors or those of your wallpaper,
  large or compact lists, and larger or smaller channels.
- **Your own tabs:** choose which one the app opens on, and hide the ones you don't use.
- Opens YouTube and Rumble links that you tap or share.
- **Connect YouTube** to copy your subscriptions and likes once a day, from the channel you
  choose. Or import subscriptions from a file that NewPipe or PipePipe exported.
- **Sign in to Rumble** on Rumble's own page to copy the channels you follow.
- **Backup** of the Nest, subscriptions, playlists, history and settings to a `.bowerbird` file,
  without any sign-ins.
- **Update check** that only installs files signed with the same key as the app you have.

The only thing Bowerbird ever changes at YouTube or Rumble is adding the chat messages you write.
Subscribing in the app doesn't change your account, and videos are played without it.

## Status

The YouTube feeds, playback, listening, playlists with their import, the themes and account sync
were tested on a Galaxy S22+ with Android 16 on December 27, 2026, and so was reading YouTube's
live chat. Rumble, backup, reordering playlists, the NewPipe import, the error screen and the
update check were tested on an emulator with Android 14 on the same day. Downloads from Rumble, recent
searches, choosing playlists, and restoring old and new backups were tested there on December 29, and
downloads from YouTube, the Nest and the new tabs on the phone.

Not tried in the app yet:

- Sending chat messages, on either site
- Signing in to Rumble and copying the channels you follow. Reading that list is based on how
  Rumble's other lists look
- YouTube's recorded chats. Reading them works in tests on a computer
- Jumping to a time from a comment
- Long-term use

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
| `:source:rumble` | Rumble pages, streams, live chat and sign-in |
| `third_party/PipePipeExtractor` | YouTube page parsing, as a git submodule |

**YouTube** is played through SABR, the streaming protocol YouTube's own players use. The
extractor and SABR code come from [PipePipe](https://github.com/InfinityLoop1308/PipePipe).
The player side was ported from ExoPlayer 2 to Media3. YouTube's player JavaScript runs in a
WebView on the phone, not on anyone's server. If SABR fails, the app falls back to direct
stream addresses.

**Rumble** pages, stream addresses and chat are read with ordinary requests, without your
account. Rumble answers some pages, such as search, only to browsers. Those are requested from
inside a real rumble.com page in a WebView. If Rumble wants to check that you're not a robot, the
app shows you its page. Rumble's own suggestions can't be read, so related videos come from the
same category.

**Chat:** YouTube's chat is read without your account. Messages you write go through YouTube's
official interface, which allows each app a limited number of requests per day, shared by everyone
who uses the same build.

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

### More about the details

- [How the recommendations work](docs/recommendations.md): scores, rules, learning, and what you can
  change
- [How sync and storage work](docs/sync.md): new videos, accounts, imports and backup
- [How playback works](docs/playback.md): the player, the background, SABR, and what happens when
  something fails
- [Video sources](docs/sources.md): the interface, and how YouTube and Rumble implement it
- [Adding a source](docs/adding-a-source.md): what another site needs, with Odysee as the example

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

The debug app is called "Bowerbird debug" and has a green icon. It has its own data, so it can be on the
same phone as the release.

On Windows, `.\run` lists shorter commands for this and everything below, such as `.\run install`.
`.\run doctor` checks that the tools and keys are there.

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

2. Once, copy `update-key.properties.example` to `update-key.properties` and enter a long random
   text. The website asks people for a password before a download, and the app shows this key
   instead. Git ignores that file too.
3. Set the version. `versionCode` in [version.properties](version.properties) goes up by itself.

   ```powershell
   .\run version 0.3.0
   ```

4. Say what is new in [CHANGELOG.md](CHANGELOG.md), and review it the way the app will show it. Then
   commit and push.

   ```powershell
   .\run notes --edit
   .\run notes
   ```

5. Test, build, publish on the website, and check the download:

   ```powershell
   .\run publish
   ```

   It shows the release note once more, and asks before it starts.

   This expects the website's folder next to this one, or in `BOWERBIRD_WEBSITE`. It refuses to
   publish what isn't on GitHub yet, because the license asks for the matching source. Only
   building works with `.\run build` or `./gradlew :app:assembleRelease`, which makes
   `app/build/outputs/apk/release/app-release.apk`.

Releases are shrunk by R8. If something only fails there, try `.\run install --r8`. Code that is
looked up by its name has to be listed in [proguard-rules.pro](app/proguard-rules.pro).

The update check reads `release.json` from the website: `versionCode`, `versionName`, `sha256` and
`notes`. It then downloads `/download/bowerbird.apk` with the update key in the `Authorization`
header. The address of the website is in `Updates.kt`. If you build your own version, change it.

Keep a backup of the key and its password. Without them you can't update an installed app.

### Tests

```sh
./gradlew :core:recommend:test testDebugUnitTest
```

These tests talk to the real YouTube and Rumble, and quickly show whether they changed something:

```sh
./gradlew :source:youtube:testDebugUnitTest :source:rumble:testDebugUnitTest -Plive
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
