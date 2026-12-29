# Video sources: the interface, YouTube and Rumble

A *source* is a site that videos come from. The feeds, the player, the database and the recommendations
only know the interface [`VideoSource`](../source/api/src/main/java/se/cuplex/bowerbird/source/VideoSource.kt).
What a site's pages look like, and how to get past its obstacles, stays inside its own module.

To add one, see [Adding a source](adding-a-source.md).

- [IDs](#ids)
- [The interface](#the-interface)
- [Rules for every source](#rules-for-every-source)
- [Side by side](#side-by-side)
- [YouTube](#youtube)
- [Rumble](#rumble)

## IDs

Every video and channel ID starts with the source's `id` and a colon:

| | Video | Channel |
|---|---|---|
| YouTube | `yt:dQw4w9WgXcQ` | `yt:UC…` |
| Rumble | `rb:v6abcd` | `rb:c/Name` or `rb:user/name` |

`sourceOf(id)` returns the part before the first colon, and `rawId(id)` everything after it. What comes
after is up to the source, as long as the same video always gets the same ID. The history, playlists
and subscriptions depend on that, so an ID format can't be changed later without losing them.

## The interface

| Member | What it has to do | Used for |
|---|---|---|
| `id`, `name` | The prefix, and the name that people see | Everywhere |
| `search` | Videos and channels for a text | Search |
| `suggestions` | Completions while typing. May be empty | Search |
| `channel` | A channel with its uploads | Channel page |
| `recentUploads` | The newest uploads, as cheaply as possible | [Sync](sync.md#new-videos), for every subscription |
| `related` | Videos that go with this one | [New channels](recommendations.md#finding-new-channels) |
| `open` | Details and a playable stream, or null when no method is left | [Playback](playback.md) |
| `liveNow` | What is live now, the most popular first | Live |
| `chat` | The messages of a live stream, until it ends | Chat |
| `hasChatReplay`, `chatReplay` | The recorded chat, in step with the player. Optional | Chat |
| `hasComments`, `comments` | Comments, the most popular first. Optional | Player page |
| `webUrl` | The public address | Sharing |
| `videoIdFrom` | The ID in a link, or null when the link isn't from this site | Opening links |

`Paged` holds the items of one page and a function that loads the next. The function is null at the end.

`OpenedVideo` holds what the player page needs: the video, its channel, description, related videos, and
the Media3 `MediaSource`. `streamLabel` says how it is streamed, for the details panel.

## Rules for every source

**Never block the calling thread.** The functions are called from the main thread. Use
`runInterruptible(Dispatchers.IO)` for blocking code, so that it also stops when the user moves on.

**Report problems as exceptions with a plain sentence.** The message is shown to the user as it is:
"Rumble no longer has this page.", not "HTTP 410". The app has its own words for a missing connection
and for timeouts.

**`open` must return null at some point.** After an exception, the player tries the next `attempt`. A
source that throws for every number would be asked forever.

**Prefer H.264 and AAC when `forFile` is true.** The stream is then [downloaded](playback.md#downloads) into
an MP4, and those can be copied into it as they are. Ignore it if there is nothing to choose from.

**Set `mediaId`, title, artist and artwork** on the `MediaItem`. The notification shows them.

**Fill in what the site tells you.** The recommendations use these fields of `Video`:

| Field | If it is missing |
|---|---|
| `publishedAt` | Treated as old. From a channel you subscribe to, it doesn't reach the feeds at all |
| `channelId` | Can't be left out, because all limits are per channel |
| `tags`, `category` | Only the title says what it is about |
| `durationSeconds` | The watch time says less, and the length can't be matched |
| `viewCount` | Counts as average |
| `isLive`, `isShort` | Shown as an ordinary video |

A planned stream should have its start as `publishedAt`. It then stays out of the feeds until it begins.

**Stay modest.** `recentUploads` is called for up to 8 channels at a time, for every subscription. If it
costs two requests, someone with 200 subscriptions makes 400.

**Keep reading apart from fetching.** Parsers without Android code can be tested on a computer, with
saved pages.

## Side by side

| | YouTube | Rumble |
|---|---|---|
| Pages are read by | The PipePipe extractor, and own code for the rest | Own code, with jsoup |
| New uploads | RSS, with exact dates | The channel's page |
| Related videos | YouTube's list next to the video | Other videos of the same category |
| Playback | SABR, then direct. HLS for live | HLS, then direct |
| Live chat | Asks again and again, at the pace YouTube wants | One connection that stays open |
| Recorded chat | Yes | No |
| Comments, likes | Yes | No |
| Search suggestions | Yes | No |
| Account | Official API | Sign-in on Rumble's page |
| Biggest obstacle | Changes to the player, and robot checks | Pages that only answer to browsers |

## YouTube

Module [`source/youtube`](../source/youtube/src/main/java/se/cuplex/bowerbird/youtube).

| File | Job |
|---|---|
| `YouTubeSource.kt` | Implements the interface and passes the work on |
| `YouTubeCatalog.kt` | Search, channels, RSS, related videos, live streams, comments, links |
| `YouTubePlayback.kt` | From a video ID to a `MediaSource` |
| `playback/` | SABR, PO tokens and JavaScript, from PipePipe |
| `YouTubeChat.kt` | Live and recorded chat |
| `HttpDownloader.kt` | The HTTP layer of the extractor. Keeps no cookies, and recognizes robot checks |
| `account/` | The official API, for the account |

**Lists.** The extractor reads search results, channels, comments and live streams. When YouTube changes
a page, the fix is usually an update of the submodule. Two things don't use it: `feed()` reads the RSS
feed, and `related()` asks for the list next to a video without loading the video.

**Playback** is described in [How playback works](playback.md#youtube).

**Chat.** `YouTubeChat.live()` fetches a batch of messages, together with the address of the next batch
and how long to wait. The messages of a batch are spread over that time, so that they don't all appear
at once. A few failures in a row are tolerated, because a phone changes networks now and then.
`replay()` does the same for recorded chats, but follows the position of the player. After a jump, it
sends `ChatEvent.Restarted`, and the panel starts over.

**Writing** goes through the official API with the user's account (`YouTubeAccount.sendChat`).

**The account and the rest never mix.** `YouTubeSource` doesn't know the account, and requests with the
account go to Google's official API only.

## Rumble

Module [`source/rumble`](../source/rumble/src/main/java/se/cuplex/bowerbird/rumble).

| File | Job |
|---|---|
| `RumbleSource.kt` | Implements the interface, and decides how to fetch a page |
| `RumblePages.kt` | Reads the pages. No Android and no network, so it is tested with saved pages |
| `RumbleHttp.kt` | Ordinary requests, and the exceptions |
| `RumbleWebSession.kt` | Requests from inside a real rumble.com page |
| `RumbleChat.kt` | Live chat |
| `RumbleAccount.kt` | Sign-in, followed channels, and writing in the chat |

**Fetching.** There is no public interface, so the app reads the web pages. Rumble answers some of them,
such as search, only to browsers. The app gets there in steps:

1. An ordinary request.
2. When that is refused (403), the same page is requested by JavaScript from an invisible WebView that
   has rumble.com open. To Rumble, this is an ordinary browser. The WebView stays for 2 minutes in case
   more is needed.
3. When that is refused too, `RumbleCheckException` makes the app show Rumble's own page, where the user
   can solve the robot check.

**Reading.** Lists come as JSON inside the page where Rumble offers that, and as HTML otherwise.

**Chat** uses server-sent events: one connection stays open, and Rumble sends new messages, deleted
messages and muted users as they come. The page of the video has the number of the chat and the
channel's emotes, so the source remembers the last 20 pages.

**Not possible so far:** Rumble's own suggestions while searching and next to a video, and comments.
