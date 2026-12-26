package se.cuplex.bowerbird

import android.app.Application
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

@OptIn(UnstableApi::class)
class BowerbirdApp : Application() {
    val playback by lazy { PlaybackController(this) }
}
