// SPDX-License-Identifier: GPL-3.0-only
// Ported from PipePipeClient (5c0c1cc): app/src/main/java/org/schabi/newpipe/player/datasource/SabrLogicException.java
// Changes for Bowerbird: Media3 instead of ExoPlayer 2, no settings or login dependencies.

package se.cuplex.bowerbird.youtube.playback;

import java.io.IOException;

public final class SabrLogicException extends IOException {
    SabrLogicException(final String message) {
        super(message);
    }

    SabrLogicException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
