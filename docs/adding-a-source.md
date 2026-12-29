# Adding a source, with Odysee as the example

This shows what it takes to add another site. It assumes that you know [the interface](sources.md).

**Odysee is not part of Bowerbird.** It is a good example, because its interface answers without an
account. The code below comes from a trial that was built into a copy of the app on December 27, 2026:

| | |
|---|---|
| Worked, in tests against the real Odysee | Search, channels, uploads, related videos, the list of live streams |
| Answered as described, but no code was written | Comments |
| Compiles, but no video was played | `open`. Odysee refused the stream after a handful of requests ("Too many requests") |
| Not looked at | Live chat, accounts, paid and age-restricted videos |

None of this is documented as a promise by Odysee, so check the answers yourself before you rely on them.

- [1. Look before you write](#1-look-before-you-write)
- [2. Create the module](#2-create-the-module)
- [3. Choose the IDs](#3-choose-the-ids)
- [4. Read the answers](#4-read-the-answers)
- [5. Lists](#5-lists)
- [6. Playback](#6-playback)
- [7. Links](#7-links)
- [8. Chat, comments and the rest](#8-chat-comments-and-the-rest)
- [9. Connect it to the app](#9-connect-it-to-the-app)
- [10. Test it](#10-test-it)
- [Checklist](#checklist)

## 1. Look before you write

Find out how the site answers these questions, with `curl` or the developer tools of a browser:

| Question | Odysee |
|---|---|
| How do I search? | `GET https://lighthouse.odysee.tv/search?s=…&size=20&from=0&claimType=file,channel` |
| How do I get details? | `claim_search` with `claim_ids` |
| What did a channel upload? | `claim_search` with `channel_ids` and `order_by: ["release_time"]` |
| What goes with a video? | The same search, with `related_to=<claim ID>` and the title as text |
| Where is the stream? | `get` with the `lbry://` address, which returns `streaming_url` |
| What is live? | `GET https://api.odysee.live/livestream/all` |
| Is this channel live? | `GET https://api.odysee.live/livestream/is_live?channel_claim_id=…` |
| Comments? | `comment.List` at `https://comments.odysee.tv/api/v2` |

`claim_search`, `resolve` and `get` are JSON-RPC methods of one address:

```sh
curl -H 'Content-Type: application/json' https://api.na-backend.odysee.com/api/v1/proxy \
  -d '{"jsonrpc":"2.0","id":1,"method":"resolve","params":{"urls":["lbry://veracrypt#5"]}}'
```

Also look for what will cause trouble:

- **Not everything is a video.** Odysee has articles, pictures and files too, even with a `.mp4` address.
- **The stream needs a `Referer`.** Without it, the answer is 401.
- **It limits requests.** After a few streams in a short time, the answer is 429.

## 2. Create the module

Copy `source/rumble/build.gradle.kts` to `source/odysee/build.gradle.kts`, change the namespace to
`se.cuplex.bowerbird.odysee`, and remove what you don't need, such as jsoup and WebKit. Then:

```kotlin
// settings.gradle.kts
include(":source:odysee")

// app/build.gradle.kts
implementation(project(":source:odysee"))
```

Keep the block at the end that leaves out tests with `LiveTest` in their name.

## 3. Choose the IDs

Everything on Odysee is a *claim*, with a name and an ID of 40 characters. Requests need the ID, and web
addresses need both. So the trial used:

| | |
|---|---|
| Video | `od:veracrypt:5a97cde4e90731f2c072003318936684573c29fe` |
| Channel | `od:@fossery-tech:4889053042ba9ed52122afaf3e88a4cb382007fb` |

`rawId()` only cuts at the first colon, so more colons are fine. Links often have a shortened ID, such as
`veracrypt:5`. `resolve` understands those, but `open` must return the video with its full ID.
Otherwise, the same video would be in the history twice.

## 4. Read the answers

Keep this apart from the requests, and without Android code. This is the core of `OdyseeClaims.kt`:

```kotlin
fun video(claim: JSONObject): Video? {
    val value = claim.optJSONObject("value") ?: return null
    // Odysee also has articles, pictures and files. A live stream has no type.
    if (value.optString("stream_type", "video") != "video") return null
    // Without a channel there is nobody to subscribe to, and the feeds need one.
    val owner = claim.optJSONObject("signing_channel")?.let(::channel) ?: return null
    val published = value.optLong("release_time").takeIf { it > 0 }
        ?: claim.optJSONObject("meta")?.optLong("creation_timestamp")?.takeIf { it > 0 }
    return Video(
        id = id(claim) ?: return null,
        channelId = owner.id,
        channelName = owner.name,
        title = value.optString("title").ifEmpty { claim.optString("name") },
        publishedAt = published?.let(Instant::ofEpochSecond),
        durationSeconds = value.optJSONObject("video")?.optLong("duration")?.takeIf { it > 0 },
        // Tags such as "c:disable-download" are settings.
        tags = value.optJSONArray("tags").texts().filter { ':' !in it },
        thumbnailUrl = picture(value),
    )
}
```

Three things to copy for any site: anything that isn't a playable video becomes null, a missing value
stays null instead of becoming 0, and tags that aren't topics are dropped.

## 5. Lists

A small helper does all JSON-RPC requests. Its errors are sentences, because the user sees them:

```kotlin
private suspend fun call(method: String, params: JSONObject): JSONObject {
    val body = JSONObject().put("jsonrpc", "2.0").put("id", 1)
        .put("method", method).put("params", params)
    val request = request("$API?m=$method".toHttpUrl())
        .post(body.toString().toRequestBody("application/json".toMediaType()))
    val answer = JSONObject(send(request.build()))
    answer.optJSONObject("error")?.let { throw IOException(it.optString("message")) }
    return answer.getJSONObject("result")
}

private suspend fun send(request: Request): String = runInterruptible(Dispatchers.IO) {
    client.newCall(request).execute().use {
        if (!it.isSuccessful) throw IOException("Odysee answered with error ${it.code}.")
        it.body.string()
    }
}
```

With that, the uploads of a channel are one request per page. `recentUploads` is only the first page:

```kotlin
override suspend fun recentUploads(channelId: String): List<Video> =
    uploads(channelId, page = 1).items

private suspend fun uploads(channelId: String, page: Int): Paged<Video> {
    val answer = call(
        "claim_search",
        JSONObject().put("channel_ids", JSONArray(listOf(claimId(channelId))))
            .put("claim_type", JSONArray(listOf("stream")))
            .put("stream_types", JSONArray(listOf("video")))
            .put("order_by", JSONArray(listOf("release_time")))
            .put("page", page).put("page_size", PAGE).put("no_totals", true),
    )
    val items = answer.optJSONArray("items")
    val isLast = (items?.length() ?: 0) < PAGE
    return Paged(
        OdyseeClaims.videos(items), if (isLast) null else ({ uploads(channelId, page + 1) }),
    )
}
```

Odysee's search returns IDs and little more. A second request, `claim_search` with all IDs at once,
brings the details. Put them back into the order of the search, as `claim_search` has its own.

## 6. Playback

The easiest case is a site with one stream address. `open` then only has one method:

```kotlin
override suspend fun open(
    videoId: String,
    attempt: Int,
    maxHeight: Int,
    forFile: Boolean,
): OpenedVideo? {
    if (attempt > 0) return null // There is only one way to play these.
    val claim = resolve(videoId)
    val video = OdyseeClaims.video(claim)
        ?: throw IOException("This isn't a video, or it has no channel.")
    val live = if (claim.getJSONObject("value").has("source")) null else liveAddress(video)
    val opened = video.copy(isLive = live != null)
    val address = live ?: call("get", JSONObject().put("uri", address(videoId)))
        .optString("streaming_url").ifEmpty { throw IOException("Odysee has no file for this.") }
    val related = try {
        related(opened)
    } catch (_: IOException) {
        emptyList() // An extra, which shouldn't stop the video.
    }
    val (media, label) = media(opened, address)
    return OpenedVideo(
        opened, OdyseeClaims.channel(claim.getJSONObject("signing_channel"))!!,
        claim.getJSONObject("value").optString("description"), related, media, label,
    )
}
```

A few things in there apply to every site:

- `attempt > 0` returns null. With a second method, it would be `attempt > 1`.
- `forFile` is true for downloads. With only one stream there is nothing to choose, so it isn't used.
- Related videos may fail without stopping the video.
- `open` finds out by itself whether something is live. Links and playlists don't tell.

The `MediaSource` depends on the kind of stream. The headers have to be on every request of the player:

```kotlin
val http = DefaultHttpDataSource.Factory().setUserAgent(USER_AGENT)
    .setDefaultRequestProperties(mapOf("Referer" to "https://odysee.com/"))
return if (isPlaylist) {
    HlsMediaSource.Factory(http).createMediaSource(item) to "HLS"
} else {
    ProgressiveMediaSource.Factory(http).createMediaSource(item) to "File"
}
```

The live streams that were looked at are HLS playlists (`master.m3u8`). Whether an ordinary video is a
file or leads to a playlist wasn't confirmed, so check where `streaming_url` ends up.

If a site has playlists with several sizes, use HLS. The player then chooses the size, keeps to the
limits in the settings, and knows how to [play only the sound](playback.md#only-the-sound). With files,
choose one that fits `maxHeight` yourself.

## 7. Links

```kotlin
override fun webUrl(videoId: String) = "$SITE/${rawId(videoId)}"

override fun videoIdFrom(url: String): String? =
    LINK.find(url)?.destructured?.let { (name, claimId) -> "$id:$name:$claimId" }

val LINK = Regex("odysee\\.com/(?:@[^/?#]+/)?([^@$/?#:]+):([0-9a-f]+)")
```

`videoIdFrom` gets any text that someone shares with the app, so it must return null for everything that
isn't a video of this site.

## 8. Chat, comments and the rest

What a site doesn't have can stay out: return an empty list from `suggestions`, and leave
`hasComments` and `hasChatReplay` alone.

`chat` has no default. Until it works, let the flow fail with an explanation. The panel shows it:

```kotlin
override fun chat(videoId: String): Flow<ChatEvent> =
    flow { throw IOException("Bowerbird can't read Odysee's chat yet.") }
```

A real one sends `ChatEvent.Added` for each message, and `Removed` or `AuthorRemoved` when moderators take
something away. The flow ends when the stream does. `RumbleChat.kt` is the simpler one to learn from.

For comments, set `hasComments` to true and return pages of `Comment`. Odysee's answers have the text,
author, time and whether a comment is pinned. The number of likes wasn't in there.

## 9. Connect it to the app

**This is enough to see it in the app:**

1. Add it to `sources` in [`BowerbirdApp.kt`](../app/src/main/java/se/cuplex/bowerbird/BowerbirdApp.kt):

   ```kotlin
   listOf(YouTubeSource(this), rumbleSource, OdyseeSource()).associateBy { it.id }
   ```

2. Add `odysee.com` to the link hosts in
   [`AndroidManifest.xml`](../app/src/main/AndroidManifest.xml).

Search, Live and Channels make their buttons from that list. Feeds, history, playlists, sync, backup and
recommendations go by the prefix of the ID, and the database needs no change.

**This has to change too,** because some places know that there are exactly two sites:

| Where | Now | Needed |
|---|---|---|
| `BowerbirdScreen.kt`, `ChatWriter` | Everything that isn't Rumble is YouTube | A case for the new site. **Without it, messages would go to YouTube's interface** |
| `BowerbirdApp.kt`, `isOn` and `shownSources` | Only Rumble can be turned off | A setting per source, if the new one should have a switch |
| `Settings.kt` and `AccountSection.kt` | "Show Rumble" | The same for the new source, also in the backup |
| `Lists.kt` and `SearchScreen.kt` | A robot check is always Rumble's | Only if the new site has one |

**Only when the site has accounts:** something like `RumbleSync.kt`, a call in `SyncWorker`, and a section
in the settings. `Library.syncSubscriptions()` does the comparing. Give it only the channels that the
previous sync of the *same* site returned, or it removes those of another.

`AccountSync.lookUp()`, which adds lengths and tags later, only knows YouTube. Other sources should
deliver them in their lists, as Odysee does.

With a third site, it is worth replacing the `if (isRumble)` places by something that each source brings
along, instead of adding another `if`.

## 10. Test it

**Parsers,** with saved answers in the test folder. They run with all other tests, and don't need a
network. Take names and accounts out of what you save.

**The real site,** in a class with `LiveTest` in its name:

```kotlin
@Test
fun `search leads to a channel and its videos`() = runBlocking {
    val results = odysee.search("linux").items
    val video = results.filterIsInstance<SearchResult.OfVideo>().first().video
    val page = odysee.channel(video.channelId)
    assertEquals(video.channelId, page.channel.id)
    assertTrue(page.uploads.items.all { it.channelId == video.channelId })
}
```

```sh
./gradlew :source:odysee:testDebugUnitTest -Plive
```

When the site changes something, this shows it first. Run it rarely, because sites block addresses that
ask too much.

**On a phone,** as tests can't play anything:

```sh
adb shell am start -a android.intent.action.VIEW -d "https://odysee.com/@channel:1/video:2"
adb logcat -s BowerbirdPlayer
```

## Checklist

- [ ] The same video has the same ID from search, channel page, link and player
- [ ] Dates, lengths, tags and views are filled in where the site has them
- [ ] `recentUploads` is a single request
- [ ] `open` returns null after its last method
- [ ] Errors are sentences that a person understands
- [ ] A recorded video, a live stream, and a video that was deleted
- [ ] Jumping back and forth, and going on after a lost connection
- [ ] Screen off, Listen, and the buttons in the notification
- [ ] Sharing a link out of the app, and opening one with it
- [ ] The chat box can't send to another site
- [ ] Turning the source off hides its videos everywhere
- [ ] The README, and the website's privacy page, name the servers that the app now talks to
