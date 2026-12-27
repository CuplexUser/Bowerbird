# How the recommendations work

Everything here happens on the phone. There is no server and no profile that leaves the app, and
the engine has no access to the network: it gets a list of videos and what is known about the
user, and returns a sorted list with the reasons.

The code is in [`core/recommend`](../core/recommend/src/main/kotlin/se/cuplex/bowerbird/recommend),
plain Kotlin without Android, so all of it can be tested on a computer. What it needs comes from
[`Library.kt`](../core/data/src/main/java/se/cuplex/bowerbird/data/Library.kt), and
[`FeedViewModel.kt`](../app/src/main/java/se/cuplex/bowerbird/ui/FeedViewModel.kt) connects the two.

- [The steps](#the-steps)
- [1. How much did you enjoy it?](#1-how-much-did-you-enjoy-it)
- [2. Topics](#2-topics)
- [3. Your taste](#3-your-taste)
- [4. Which videos are considered](#4-which-videos-are-considered)
- [5. The score](#5-the-score)
- [6. Building the feed](#6-building-the-feed)
- [7. Learning](#7-learning)
- [Finding new channels](#finding-new-channels)
- [What you can control](#what-you-can-control)
- [Changing and testing it](#changing-and-testing-it)

## The steps

```mermaid
flowchart TD
    H[History: watch time, likes, rejections] --> S[Satisfaction, 0 to 1]
    S --> T[Taste profile: channels, topics, lengths]
    S --> L[Learned weights]
    I[What earlier feeds showed] --> L
    C[Candidates: new uploads and discoveries] --> P[Score per video]
    T --> P
    L --> P
    P --> A[Arrange: one video at a time, under fixed rules]
    I --> A
    A --> F[For you and New to you]
```

The profile and the weights are computed again from the history each time a feed is made. Nothing
is updated in place, so deleting something from the history really removes its influence.

## 1. How much did you enjoy it?

`Satisfaction.kt` turns every event in the history into a score from 0 to 1, and a confidence that
says how much the event counts.

| Event | Score | Confidence |
|---|---|---|
| Liked | 1 | 1.5 |
| Not interested | 0 | 1.5 |
| Less from this channel | 0 | 4 |
| Watched, with a known length | the larger of `watched / (80% of the length)` and `minutes / 15`, at most 1 | 1 |
| Watched live, or the length is unknown | `minutes / 20`, at most 1 | 1 |
| Opened, but the watch time is unknown | 0.7 | 0.5 |

So 80% of a video counts as all of it, and 15 minutes of a three-hour video is a good watch too. A
video that you leave after 20 seconds scores close to 0, however tempting its title was.

## 2. Topics

`Topics.kt` turns a video into a list of weighted words (TF-IDF):

- Each word in the title counts 1.
- The words in all tags together count about as much as a title of five words, because creators
  often pad their tags.
- The category counts 1, as a word of its own.
- Words that many of the videos have count for little, and words that few have count for a lot.
- Words of one or two letters, plain numbers, and common English and Swedish words are left out.

Two videos are compared by the angle between their lists (cosine similarity): 0 means nothing in
common, and 1 means the same words.

There is no language model behind this. "Bike" and "bicycle" are different words to it, unless a
tag or the category connects them.

## 3. Your taste

`TasteProfile.kt` builds four things from the history. Older events count less, by a half-life: with
a half-life of 60 days, a video from two months ago counts half as much as one from today.

**Topics.** Three lists of words:

| List | Made from | Half-life |
|---|---|---|
| Long-term | events that scored 0.3 or more | 60 days |
| Recent | the same events | 3 days |
| Disliked | events that scored below 0.3 | 60 days |

Each list also has a strength, `evidence / (evidence + 4)`. After four fully enjoyed videos, a taste
has half of its possible influence, so the first few videos don't decide everything.

**Channel affinity.** The average score of what you watched from the channel, pulled toward a neutral
0.3 as if there were already two neutral videos in the history. For a channel with only recent
events:

| What happened | Affinity |
|---|---|
| Nothing yet | 0.30 |
| One video watched to the end | 0.53 |
| One video liked | 0.60 |
| Five videos watched to the end | 0.80 |
| "Less from this channel" | 0.10 |

**Length.** The usual length of what you enjoy, separately for each quarter of the day (0–6, 6–12,
12–18 and 18–24). A video of the usual length fits 1.0, one that is twice or half as long 0.79, and
one that is four times as long 0.38. It is 0.5 as long as too little is known.

## 4. Which videos are considered

`Library.candidates()` collects:

- uploads of the last 45 days from subscribed channels
- videos from other channels that were discovered in the last 14 days

Sources that are turned off don't take part. The engine then leaves out:

- everything that is already in the history
- blocked channels, and for 30 days those with "Less from this channel"
- Shorts, unless you turn them on
- videos with a date in the future, such as planned premieres

Of each channel, only the **three best** go on. The rest is counted for the line "5 more from …"
below a video.

## 5. The score

`Recommender.kt` describes each candidate with nine numbers between 0 and 1, the *features*.
`Ranker.kt` multiplies each by a weight and adds them up:

| Feature | Value | Default weight |
|---|---|---|
| `CHANNEL_AFFINITY` | how much you like the channel | 3.0 |
| `SUBSCRIBED` | 1 for subscribed channels | 0.6 |
| `LONG_TERM_TOPIC` | how close it is to your long-term topics | 2.2 |
| `RECENT_TOPIC` | how close it is to your recent topics | 1.8 |
| `DISLIKED_TOPIC` | how close it is to topics you rejected | −2.5 |
| `FRESHNESS` | how new it is for this channel | 1.6 |
| `LENGTH_FIT` | how well the length fits the time of day | 0.5 |
| `POPULARITY` | views compared with the channel's other videos | 0.4 |
| `LIVE` | 1 when it is live now | 0.3 |

```
score = sigmoid(−3.5 + sum of weight × value)
```

The sigmoid turns any sum into a number between 0 and 1. The score can be read as the satisfaction
that the engine expects.

Some values need explaining:

- **Topics:** real similarities are mostly below 0.4, so they are spread out with
  `1 − e^(−4 × similarity)`. A similarity of 0.1 becomes 0.33, and 0.4 becomes 0.80.
- **Freshness** halves over a time that depends on the channel: twice its usual gap between uploads,
  but at least 12 hours and at most 14 days. A daily news channel is stale after a few days, while a
  monthly essay stays interesting for weeks. With fewer than two known dates, it is 5 days. A live
  stream has 1.0, and a video without a date 0.1.
- **Popularity** is `r / (1 + r)`, where `r` is the views divided by the channel's median. It compares
  a channel only with itself, so large channels get no advantage. It is 0.5 when unknown.

**Example.** Two videos, with nothing known about their lengths or views:

| | New upload of a subscribed channel you have never watched | Two-day-old video of an unknown channel, on your topics (similarity 0.3 long-term, 0.2 recent) |
|---|---|---|
| Channel affinity | 0.90 | 0.90 |
| Subscribed | 0.60 | 0 |
| Topics | 0 | 1.54 + 0.99 |
| Freshness | 1.60 | 1.21 |
| Length and popularity | 0.45 | 0.45 |
| Sum − 3.5 | 0.05 | 1.59 |
| **Score** | **0.51** | **0.83** |

"Why am I seeing this?" in the app draws its bars from these same numbers. It isn't an explanation
made up afterward.

## 6. Building the feed

Sorting by score would let one favorite channel fill the page. `Recommender.arrange()` therefore
picks one video at a time, and looks at everything it already picked.

**Rules that always hold:**

- never two videos in a row from one channel
- at most 2 videos of a channel in any 10
- a daily budget per channel of `3 + affinity × 3`, rounded, so 3 to 6 videos. Videos that you were
  shown today count, which is why refreshing doesn't get around it.

If nothing is left that follows the rules, the feed ends. It gets shorter instead of bending them.

**What lowers a score for the next place:**

| Reason | Score is multiplied by |
|---|---|
| The channel is already in this feed | 0.5 for each time |
| The last 8 videos were about the same topics | down to 0.7 |
| It was shown on earlier days and you ignored it | 0.7 for each day |
| It was already shown today | 0.5 |

**For you** has up to 60 videos. With the default setting, every fifth place goes to a channel you
aren't subscribed to, and the others to your subscriptions. When one group runs out, the other
fills in. At 0% there are only subscriptions.

**New to you** has up to 40 videos, and only from channels that you don't subscribe to and have
watched at most once. About 15% of the places are for *exploring*: they go to topics the engine knows
little about, partly at random, but never to topics you rejected. Without this, a feed only gets
narrower.

## 7. Learning

The default weights are a guess about people in general. `Ranker.trainedOn()` adjusts them to you.

1. When a video has been on the screen for a second, the app stores its features and its position.
   This is an *impression*.
2. `outcomes()` in `Learning.kt` compares the impressions of the last 30 days with the history. What
   you did within 24 hours is the answer. A reaction counts before watch time.
3. No answer means skipped, which counts as 0 but weighs much less: 0.15 for the first video, and
   less further down, where you may not have noticed it. A video that was shown several times in one
   day counts once. One that was shown less than 30 minutes ago doesn't count yet.
4. For each outcome, in order of time, every weight moves a little toward what would have predicted
   it better, and a little back toward its default:

   ```
   weight += importance × (0.08 × (satisfaction − score) × value + 0.004 × (default − weight))
   ```

The pull toward the defaults keeps a strange week from ruining the feed. With only nine weights, one
person's behavior is enough to learn from.

## Finding new channels

Subscriptions bring their own uploads. Other channels have to be found, by `Library.discover()`:

1. `pickSeeds()` draws videos that you enjoyed (a satisfaction of 0.6 or more) by lot. Recent and liked
   ones have better chances, with a half-life of 14 days. Each channel is drawn at most once, and a
   video isn't used again for 30 days.
2. For each, the app asks its source for related videos. On YouTube, this is the list next to the
   video, requested without your account.
3. Subscribed channels, Shorts and live streams are dropped, and at most 12 videos per seed are kept.
   One odd video can't take over.

This runs every 5 hours with 6 seeds. While there are fewer than 150 videos in stock, it uses 16 seeds,
at most every 20 minutes. Opening a video also stores up to 12 of its related videos, which costs no
extra request.

The suggestions are only *material*. YouTube decides what is in those lists, but not what you see:
they go through the same score and the same rules as everything else.

## What you can control

| Action | Effect |
|---|---|
| Like | Raises the channel and its topics |
| Not interested | Lowers both |
| Less from this channel | Hides the channel for 30 days, then it starts with a low affinity |
| Block | Hides the channel until you unblock it |
| Remove from history | Removes the video's influence, what was learned from it, and what was found through it |
| Clear history | Forgets your taste and what was learned. Subscriptions and playlists stay |
| Pause history | What you watch isn't saved, and nothing is learned from what is shown. Likes and rejections still count |
| Share of new channels | 0% to 50% of For you |
| Hide Shorts | On by default |

The Subscriptions page has none of this. It is a plain list by date.

## Changing and testing it

The numbers are constants at the end of each class, and the weights are in the `Feature` enum.

```sh
./gradlew :core:recommend:test
```

The tests describe the behavior rather than the numbers: a prolific channel doesn't flood the feed,
refreshing doesn't get around the budget, the feed follows a change of interests gradually. One lets
simulated people with fixed tastes use the feed, and checks that they enjoy it more than a
chronological one. If a change breaks a test, the feed probably got worse for someone.

To add a feature:

1. Add it to the `Feature` enum with a default weight.
2. Compute its value, between 0 and 1, in `Recommender.features()`.
3. Give it a `label` for "Why am I seeing this?" in `Format.kt`.

Stored impressions name their features, so learning goes on with the old ones.
