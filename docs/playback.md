# How playback works

- [The parts](#the-parts)
- [From a tap to a picture](#from-a-tap-to-a-picture)
- [When something fails](#when-something-fails)
- [Picture size](#picture-size)
- [Only the sound](#only-the-sound)
- [In the background](#in-the-background)
- [Queues](#queues)
- [Downloads](#downloads)
- [Watch time and resuming](#watch-time-and-resuming)
- [YouTube](#youtube)
- [Rumble](#rumble)
- [Finding out what went wrong](#finding-out-what-went-wrong)

## The parts

| Part | Job |
|---|---|
| [`PlayerController`](../core/player/src/main/java/se/cuplex/bowerbird/player/PlayerController.kt) | Owns the only ExoPlayer in the app. Loads videos, recovers from errors, counts watch time |
| [`PlaybackService`](../core/player/src/main/java/se/cuplex/bowerbird/player/PlaybackService.kt) | Keeps playing when the app isn't on the screen, and shows the media notification |
| [`SessionPlayer`](../core/player/src/main/java/se/cuplex/bowerbird/player/SessionPlayer.kt) | Gives headsets and the notification their next and previous buttons |
| A [`VideoSource`](sources.md) | Turns a video ID into something that ExoPlayer can play |

The controller belongs to the application, not to a screen. Full screen, the mini-player, the small
window and the background all show the same player, so moving between them never interrupts anything.

The player doesn't know what YouTube or Rumble are. A source gives it a Media3 `MediaSource`, and how
that gets its data is up to the source.

## From a tap to a picture

1. `play(video)` shows the player page at once, with the title that is already known.
2. If the video was [downloaded](#downloads), its file is played. Otherwise, the controller calls
   `source.open(videoId, attempt = 0, maxHeight)`. The source fetches the details and the stream
   addresses.
3. The player starts at the saved position, or at the beginning. Live streams start live.
4. The viewing is written to the history, and related videos are stored for
   [New to you](recommendations.md#finding-new-channels).

## When something fails

Unofficial playback breaks now and then, so a source can have several methods. `attempt` is the number
of the method, starting at 0.

**While opening:** an error moves on to the next attempt. When `open` returns null, no methods are
left, and the message of the last error is shown.

**While playing:** the controller looks at the error.

| Error | What happens |
|---|---|
| A live stream fell too far behind | Jumps to live |
| The network is gone | Shows the error. Trying other methods would be pointless |
| It had played for more than 30 seconds | Starts over with the first method |
| The server refused an address | Once, the same method with new addresses |
| Anything else | The next method |

It always goes on at the same position. "Try again" starts over with the first method.

## Picture size

The settings have a limit for Wi-Fi and one for mobile data, both 1080p at first. The limit is passed
to `open`, for sources that pick one size, and set in the player, for streams that contain several. If
every size is over the limit, the smallest is used.

The player has a button for another size. It counts for that video and the rest of its queue, and then
the settings apply again. A stream that contains several sizes just switches. For the others, the video
is opened again at the same position. Sizes are named like on the sites, so 1920x800 and an upright
1080x1920 both count as 1080p.

## Only the sound

When nobody can see the picture, because the app is in the background, the screen is off or **Listen**
is on, the player turns the video track off.

- **YouTube videos** have picture and sound in separate streams, so the picture isn't downloaded at
  all. An hour takes about 55 MB.
- **HLS streams,** meaning Rumble and YouTube live, can have the sound inside the picture's files. The
  player then first switches to the smallest size, and turns the picture off when that is playing.
  This saves less data, but still the work of decoding.

## In the background

Android stops apps that do something in the background, unless a service with a notification is
running. `PlaybackService` is that service. It starts with the first video.

Three details keep it going with the screen off:

- The player holds a wake lock for the processor and the Wi-Fi while it plays.
- Between two videos in a queue nothing plays, so the controller holds a wake lock of its own for up
  to 60 seconds.
- The old video stays in the player until the new one has loaded. Without any video, the notification
  would disappear, and Android doesn't let it come back from the background.

The player pauses when headphones are unplugged, and when another app takes over the sound.

## Queues

Playing from a playlist creates a queue. At the end of a video, the next one starts. A video that can't
be played is skipped, in the direction you were going, but after two in a row the player stops and
shows the error. Something else is wrong then, and going on would only lose your place.

Opening a video can take several seconds, mostly because YouTube asks the app to wait. So the next one
is opened in the last minute of the one before it (`openAhead` in `PlayerController`). It is thrown away
when something else is played, when the picture size changes, or after five minutes, because its
addresses don't work forever. If opening it ahead fails, it gets all its attempts when it is its turn.

Going on earlier than that still takes the time to open the video. The previous one stays in the player
until then, so the page covers its play button and shows that it is loading.

## Brightness

In fullscreen, a finger that first rests on the left side of the picture and then moves up or down
changes the brightness (`Brightness.kt`). The rest is there so that a swipe never changes it by accident.
Someone who swipes without it gets a hint. After the first success, only a swipe up still gives one,
because a swipe down also leaves fullscreen.
It only applies to the app's own window and ends with fullscreen, so the phone's setting stays as it is.

## Downloads

The parts are in [`download`](../app/src/main/java/se/cuplex/bowerbird/download).

1. The table `downloads` is the queue. `DownloadWorker` takes one video after another, with a
   notification, also while the app is closed. By default it waits for Wi-Fi.
2. `Downloads` opens the video like the player does, with the same attempts, but with `forFile = true`.
   The source then prefers H.264 and AAC, which every MP4 player knows.
3. `writeVideo` gives the `MediaSource` to Media3's `Transformer`, which copies picture and sound into one
   MP4. Normally nothing is encoded again, so this is as fast as the network. It also means that every
   source that can be played can be downloaded, without code of its own.

The files are in the app's private storage, with the picture of the video next to each. Android deletes
them with the app, and they aren't in the backup. "Save a copy as a file" puts one where you want it.

- **An interrupted download starts over,** because half an MP4 can't be continued. Until it is complete,
  the file ends in `.part`. What is left of those is deleted when the next download starts.
- **Without a network,** the queue waits. Any other error leads to the next attempt, and after the last
  one the page shows the reason.
- **A file that can't be played** is skipped, and the video is streamed.
- **Live streams** can't be downloaded.

## Watch time and resuming

The controller counts the seconds that really played, so seeking and pausing don't add any. Every 10
seconds, it reports them to the history, where they become the
[satisfaction](recommendations.md#1-how-much-did-you-enjoy-it) of the video.

The position is saved at the same time, except in the first 5 seconds and near the end (the last 5%, or
the last 15 seconds). A video that you finished starts from the beginning next time. While the history
is paused, neither is saved.

## YouTube

The page of a video is read by the [PipePipe](https://github.com/InfinityLoop1308/PipePipe) extractor, a
fork of the one in NewPipe. It is a git submodule in `third_party`.

| Attempt | Method | Streams |
|---|---|---|
| 0 | `SABR` | YouTube's own protocol, up to the chosen size |
| 1 | `DIRECT` | Plain addresses for picture and sound, or one file with both |

[Downloads](#downloads) try them the other way around. SABR sends a video in steps, at the pace of a player,
and took several times as long for a whole one. Plain addresses are also what
[yt-dlp](https://github.com/yt-dlp/yt-dlp) uses.

Live streams use HLS in both cases. The names of the YouTube clients that each method pretends to be are
in the enum `YouTubeClient`. When YouTube blocks one, that is the first thing to look at.

### SABR

With ordinary streaming, the player asks for a file. With SABR, it tells the server what it has and what
it wants, and the server decides what to send. Media3 doesn't know this protocol, so the app translates:

1. `SabrDashMediaSource` describes the video to Media3 as an ordinary DASH video with segments.
2. When Media3 wants a segment, it asks `SabrSegmentDataSource`.
3. `SabrMediaBridge` turns that into a SABR request, and sorts the segments in the answer.
4. `SabrRequestCoordinator` waits when the server asks for it, and gives up after 30 seconds without
   progress.
5. `SabrPlayerReloader` fetches new parameters when the server wants the player to start over.

The files in `source/youtube/.../playback` come from PipePipe and were ported from ExoPlayer 2 to
Media3. Each names the original file and version at the top, which helps when PipePipe fixes something.

### Proving to be a player

YouTube asks for two things that need JavaScript. Both run in an invisible WebView on the phone, and not
on anyone's server:

- **Challenges in the stream addresses.** `WebViewJavaScriptDecoder` runs the matching piece of
  YouTube's own player. The scripts are in `assets/ejs`.
- **PO tokens,** which show that a real browser is asking. `LocalDomPoTokenProvider` creates them.

After too many requests, YouTube asks an address to prove that it isn't a robot. The app reports that
right away instead of trying again, which would make it last longer.

### Direct streams

YouTube slows down requests for a whole file to about playback speed. `RangedDataSource` asks for pieces
of 2 MB, which arrive at full speed.

## Rumble

| Attempt | Method | Streams |
|---|---|---|
| 0 | HLS | All sizes in one, and the player chooses |
| 1 | Direct | The largest file or playlist within the limit |

The addresses come from the page that Rumble offers for embedding a video on other sites.

## Finding out what went wrong

The details of a video say how it is being streamed, such as "SABR 1080p". For more, connect the phone:

```sh
adb logcat -s BowerbirdPlayer BowerbirdDownloads SabrDashMediaSource SabrMediaBridge WebViewJsDecoder
```

`BowerbirdPlayer` writes one line for every attempt that fails, with the reason, and one for what is
finally played. To see whether a site changed something, run its live tests on a computer:

```sh
./gradlew :source:youtube:testDebugUnitTest :source:rumble:testDebugUnitTest -Plive
```

Don't run them again and again. YouTube blocks an address for a while after too many requests.
