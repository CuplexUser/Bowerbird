# How sync and storage work

"Sync" in Bowerbird means fetching. The app copies things *from* YouTube and Rumble into a database
on the phone, and never the other way: subscribing, liking or blocking in the app changes nothing on
those sites. The only thing it ever sends is a chat message that you write. There is no Bowerbird
server, so two phones don't know about each other. A backup file moves everything to a new phone.

- [What is stored](#what-is-stored)
- [New videos](#new-videos)
- [In the background](#in-the-background)
- [Connecting YouTube](#connecting-youtube)
- [Connecting Rumble](#connecting-rumble)
- [Importing a file](#importing-a-file)
- [Backup](#backup)
- [What is deleted, and when](#what-is-deleted-and-when)

## What is stored

[`core/data`](../core/data/src/main/java/se/cuplex/bowerbird/data) holds a Room (SQLite) database.
`Library.kt` is the only class that the rest of the app talks to.

| Table | Contents |
|---|---|
| `videos` | Everything known about a video: title, channel, date, length, tags, category, views |
| `channels` | Channels you subscribed to or blocked, and when each was last checked |
| `events` | The history: each viewing with its watch time, and each like or rejection |
| `impressions` | What the feeds showed you, for [learning](recommendations.md#7-learning) |
| `seeds` | Videos already used to [find new channels](recommendations.md#finding-new-channels) |
| `positions` | Where to resume a video |
| `playlists`, `playlist_items` | Your playlists |
| `nest` | The channels in the Nest, in your order. Syncing an account never touches them |
| `opened_channels` | The 20 channels whose pages you opened last, suggested when you add to the Nest |
| `searches` | The 30 latest searches for videos, and the 30 latest on the Channels page |
| `downloads` | Which videos are [downloaded](playback.md#downloads) or waiting for it |

IDs start with the source, such as `yt:dQw4w9WgXcQ` or `rb:v6abcd`, so videos from all sites share the
same tables.

**The same video arrives from several places,** and some know more than others. A search result says
"3 days ago", while the channel's news feed has the exact time. `merge()` in `BowerbirdDatabase.kt`
therefore never replaces a detail with nothing, and an approximate date never replaces a known one.

When you change a table, raise the database version and add an auto-migration. The schema of every
version is stored in the repo, and Room checks the migration against it when the app is built.

## New videos

`Library.refreshSubscriptions(maxAge)` asks each subscribed channel for its newest uploads.

- Up to 8 channels are asked at the same time.
- A channel with an upload in the last 21 days is asked again after `maxAge`. The others wait at
  least 3 hours, because most subscriptions are to channels that rarely post.
- A channel that can't be reached doesn't stop the rest. The app shows how many failed.
- Sources that are turned off are skipped, but keep their data.

| When | `maxAge` |
|---|---|
| The app opens | 30 minutes |
| You pull down to refresh, or open Live | 5 minutes |
| In the background | 1 hour |

On YouTube, this is the channel's public RSS feed: one small file with the 15 newest videos and exact
dates. It needs no account and counts toward no quota. On Rumble, it is the channel's page.

**Details.** RSS doesn't tell the length, tags or category, which say much more about a video than its
title. When YouTube is connected, `addDetails()` looks them up through the official interface, 50 videos
per request, for uploads of the last 14 days from your subscriptions. Videos that you watch or that
were suggested are deliberately left out, because these requests belong to your account.

## In the background

`SyncWorker` (in [`Workers.kt`](../app/src/main/java/se/cuplex/bowerbird/account/Workers.kt)) runs
about every 6 hours when there is a network. Android decides the exact moment. It does four things:

1. sync the YouTube account, if that was more than 20 hours ago
2. sync the followed Rumble channels, if that was more than 20 hours ago
3. fetch new uploads
4. look for new channels

There are no notifications about new videos.

## Connecting YouTube

This uses the official YouTube Data API. [`AccountSync.kt`](../app/src/main/java/se/cuplex/bowerbird/account/AccountSync.kt)
decides what happens, and
[`YouTubeAccount.kt`](../source/youtube/src/main/java/se/cuplex/bowerbird/youtube/account/YouTubeAccount.kt)
makes the requests.

**Signing in.** There are two ways:

- **In the browser,** when the build has a client of its own (`google-client.properties`). Google's
  page lets you choose between the channels of one account. The answer comes back to an address that
  only exists on the phone, `http://127.0.0.1` with a random port. The app checks that the answer
  belongs to its own request (`state`), and proves to Google that it made that request (PKCE). The
  lasting permission is encrypted with a key that never leaves the phone's secure storage.
- **Through Google Play services** otherwise. This can't choose between channels.

The app never sees your password.

**What is copied:**

| What | How |
|---|---|
| Channel name | To show which channel is connected |
| Subscriptions | All of them |
| Likes | The 200 newest, which the recommendations use |
| Playlists | Only when you ask for it, on the Library page. YouTube doesn't let apps read Watch later |

The watch history isn't available to apps. Bowerbird uses its own instead.

**When both sides changed.** Subscriptions can change on YouTube and in the app, so
`syncSubscriptions()` compares with the previous sync:

| Situation | Result |
|---|---|
| New on YouTube | Added |
| Left on YouTube since the last sync | Removed |
| Unsubscribed or blocked in the app | Stays that way, even if YouTube still has it |
| Subscribed only in the app | Stays |
| YouTube answers with an empty list | Nothing is removed, as that is more likely a fault |

Likes from before you cleared the history aren't brought back.

**Disconnecting** takes back the permission at Google. What was copied stays.

**Playback never uses the account.** Videos, search, comments and chat are requested without signing
in, by a separate HTTP client that keeps no cookies. If Google ever blocks the account side, the rest
keeps working.

The daily quota belongs to the Google Cloud project of the build, so everyone with the same APK shares
it. That is why the API is only used for what can't be read in another way.

## Connecting Rumble

Rumble has no official interface for this. You sign in on Rumble's own page, inside the app, and only
the cookie of that page remains.
[`RumbleAccount.kt`](../source/rumble/src/main/java/se/cuplex/bowerbird/rumble/RumbleAccount.kt)
then reads the page with the channels you follow (at most 40 pages), and
[`RumbleSync.kt`](../app/src/main/java/se/cuplex/bowerbird/account/RumbleSync.kt) passes them to the same
`syncSubscriptions()`. When the cookie has expired, the app asks you to sign in again.

## Importing a file

NewPipe and PipePipe can export their subscriptions as a JSON file. `NewPipeFile.kt` reads the YouTube
channels from it. They are added to what is there, and nothing is removed.

## Backup

A backup has the Nest, channels, history, impressions, resume positions, playlists, the videos those
refer to, recent searches, and the settings. Downloads aren't in it. Sign-ins are left out on purpose,
so the file can't open anyone's account. It does contain your whole history, though, and it isn't
encrypted.

Restoring replaces what is in the app. A file that can't be read changes nothing.

**The file** is Bowerbird's own format, with the ending `.bowerbird`
([`BackupFormat.kt`](../app/src/main/java/se/cuplex/bowerbird/sharing/BackupFormat.kt)):

| Bytes | Contents |
|---|---|
| 9 | The word `BOWERBIRD` |
| 1 | The version of the format, now 2 |
| the rest | JSON, packed with gzip, which also has a checksum |

That way the app can tell a file of another app, a damaged file, and a backup from a newer Bowerbird
apart. `Backup.kt` decides what is in the JSON. When you add something there, a backup without it must
still work. A backup without a Nest, for example, leaves the one in the app alone. That needs no new
version, which is only for changes that older apps can't make sense of.

Backups from before version 2 end in `.json.gz` and can still be restored.

## What is deleted, and when

At each start, `Library.prune()` removes:

- impressions and seeds after 30 days
- videos that weren't updated for 60 days, unless they are in the history, in a playlist, or downloaded

The history is kept until you delete it. The recommendations use the newest 3,000 events.
