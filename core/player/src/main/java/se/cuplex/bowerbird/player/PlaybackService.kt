package se.cuplex.bowerbird.player

import android.app.PendingIntent
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Implemented by the application, because Android creates the service itself. */
@UnstableApi
interface PlayerOwner {
    val playerController: PlayerController
}

/** Keeps playback alive in the background and publishes the media notification. */
@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = MainScope()

    override fun onCreate() {
        super.onCreate()
        val openApp = PendingIntent.getActivity(
            this, 0, packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val controller = (application as PlayerOwner).playerController
        val player = SessionPlayer(controller)
        scope.launch { controller.queue.collect { player.queueChanged() } }
        session = MediaSession.Builder(this, player).setSessionActivity(openApp).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        scope.cancel()
        // The player belongs to the application and outlives this service.
        session?.release()
        session = null
        super.onDestroy()
    }
}
