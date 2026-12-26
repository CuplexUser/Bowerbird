// SPDX-License-Identifier: GPL-3.0-only
// Ported from PipePipeClient (5c0c1cc): app/src/main/java/org/schabi/newpipe/player/datasource/SabrSegmentPendingException.java
// Changes for Bowerbird: Media3 instead of ExoPlayer 2, no settings or login dependencies.

package se.cuplex.bowerbird.youtube.playback;

import java.io.IOException;

/** Signals that another serialized SABR request may shortly deliver the requested segment. */
final class SabrSegmentPendingException extends IOException {
    SabrSegmentPendingException(final String message) {
        super(message);
    }

    @Override
    public synchronized Throwable fillInStackTrace() {
        return this;
    }
}
