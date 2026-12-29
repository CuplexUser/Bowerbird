// SPDX-License-Identifier: GPL-3.0-only
// Ported from PipePipeClient (5c0c1cc): app/src/main/java/org/schabi/newpipe/player/datasource/SabrSessionHelper.java
// Changes for Bowerbird: Media3 instead of ExoPlayer 2, no settings or login dependencies,
// and a preference for AAC sound when the video is saved to a file.

package se.cuplex.bowerbird.youtube.playback;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.services.youtube.sabr.YoutubeSabrInfo;
import org.schabi.newpipe.extractor.services.youtube.sabr.YoutubeSabrSession;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Objects;

/** Selects SABR formats and creates protocol sessions. */
public final class SabrSessionHelper {
    @Nullable
    private static volatile SessionObserver benchmarkSessionObserver;

    private SabrSessionHelper() {
    }

    /** Receives newly created playback sessions for instrumentation benchmarks only. */
    public interface SessionObserver {
        void onSessionCreated(@NonNull YoutubeSabrSession session);
    }

    /**
     * Installs a process-wide observer used by the SABR instrumentation benchmark.
     * Production playback must leave this unset.
     */
    public static void setBenchmarkSessionObserver(@Nullable final SessionObserver observer) {
        benchmarkSessionObserver = observer;
    }

    @NonNull
    public static SabrSourceSpec createSourceSpec(@NonNull final String videoId,
                                                  final int preferredVideoItag,
                                                  @Nullable final YoutubeSabrInfo extractorInfo,
                                                  final boolean preferAac)
            throws IOException, ExtractionException {
        if (!isUsableExtractorInfo(extractorInfo, videoId)) {
            throw new IOException("SABR extractor info is missing for " + videoId);
        }
        final YoutubeSabrInfo info = Objects.requireNonNull(extractorInfo);
        final AudioSelection audio = selectAudioGroup(info, preferAac);
        final YoutubeSabrInfo.Format preferredVideo = pickVideoFormat(info, preferredVideoItag);
        if (audio == null || preferredVideo == null) {
            throw new IOException("Could not select SABR formats for " + videoId);
        }
        final List<YoutubeSabrInfo.Format> videoFormats =
                Collections.singletonList(preferredVideo);
        return new SabrSourceSpec(videoId, info,
                audio.bootstrapFormat, audio.formats, videoFormats, preferredVideo,
                null, null, null, null, Collections.emptyList());
    }

    @NonNull
    static YoutubeSabrSession getOrCreateSession(@NonNull final Context context,
                                                 @NonNull final SabrSourceSpec spec)
            throws IOException, ExtractionException {
        final File spool = new File(context.getCacheDir(),
                "sabr-segments/" + spec.getVideoId() + '-' + System.nanoTime());
        final YoutubeSabrSession created = new YoutubeSabrSession(spec.getInfo(), spool);
        final byte[] resolvedToken = spec.getInfo().getPoToken();
        if (resolvedToken == null || resolvedToken.length == 0) {
            throw new SabrLogicException("SABR PO token provider returned no token for video="
                    + spec.getVideoId());
        }
        created.setPoToken(resolvedToken);
        created.setInfoReloader(SabrPlayerReloader.INSTANCE);
        final SessionObserver observer = benchmarkSessionObserver;
        if (observer != null) {
            observer.onSessionCreated(created);
        }
        return created;
    }

    private static boolean isUsableExtractorInfo(@Nullable final YoutubeSabrInfo info,
                                                 @NonNull final String videoId) {
        return info != null && videoId.equals(info.getVideoId())
                && info.getServerAbrStreamingUrl() != null
                && !info.getServerAbrStreamingUrl().isEmpty() && !info.getFormats().isEmpty();
    }

    /** Prefers the original language, no dynamic range compression, then the highest bitrate. */
    @Nullable
    private static AudioSelection selectAudioGroup(@NonNull final YoutubeSabrInfo info,
                                                   final boolean preferAac) {
        YoutubeSabrInfo.Format best = null;
        final Comparator<YoutubeSabrInfo.Format> preference = Comparator
                .comparing(YoutubeSabrInfo.Format::isOriginalAudio)
                .thenComparing(format -> !format.isDrc())
                .thenComparing(format -> preferAac && format.getMimeType() != null
                        && format.getMimeType().contains("mp4a"))
                .thenComparingInt(YoutubeSabrInfo.Format::getBitrate);
        for (final YoutubeSabrInfo.Format format : info.getFormats()) {
            if (format.isAudio() && (best == null || preference.compare(format, best) > 0)) {
                best = format;
            }
        }
        if (best == null) return null;
        final List<YoutubeSabrInfo.Format> formats = new ArrayList<>();
        for (final YoutubeSabrInfo.Format format : info.getFormats()) {
            if (format.isAudio() && format.isDrc() == best.isDrc()
                    && Objects.equals(format.getMimeType(), best.getMimeType())
                    && Objects.equals(format.getAudioTrackId(), best.getAudioTrackId())) {
                formats.add(format);
            }
        }
        formats.sort(Comparator.comparingInt(YoutubeSabrInfo.Format::getBitrate));
        return new AudioSelection(best, formats);
    }

    private static final class AudioSelection {
        @NonNull private final YoutubeSabrInfo.Format bootstrapFormat;
        @NonNull private final List<YoutubeSabrInfo.Format> formats;

        AudioSelection(@NonNull final YoutubeSabrInfo.Format bootstrapFormat,
                       @NonNull final List<YoutubeSabrInfo.Format> formats) {
            this.bootstrapFormat = bootstrapFormat;
            this.formats = formats;
        }
    }

    private static YoutubeSabrInfo.Format pickVideoFormat(@NonNull final YoutubeSabrInfo info,
                                                           final int preferredItag) {
        for (final YoutubeSabrInfo.Format format : info.getFormats()) {
            if (format.isVideo() && format.getItag() == preferredItag) return format;
        }
        YoutubeSabrInfo.Format lowest = null;
        for (final YoutubeSabrInfo.Format format : info.getFormats()) {
            if (!format.isVideo()) continue;
            if (lowest == null || format.getHeight() < lowest.getHeight()
                    || format.getHeight() == lowest.getHeight()
                    && format.getBitrate() < lowest.getBitrate()) {
                lowest = format;
            }
        }
        return lowest;
    }

}
