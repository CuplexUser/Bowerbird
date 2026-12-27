package se.cuplex.bowerbird.player

import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * What headsets and the notification see. The player itself only knows the current video, because
 * the address of the next one has to be looked up first.
 */
@UnstableApi
internal class SessionPlayer(private val controller: PlayerController) :
    ForwardingSimpleBasePlayer(controller.player) {

    fun queueChanged() = invalidateState()

    override fun getState(): State {
        val state = super.getState()
        val queue = controller.queue.value ?: return state
        return state.buildUpon().setAvailableCommands(
            state.availableCommands.buildUpon()
                .addIf(Player.COMMAND_SEEK_TO_NEXT, queue.next != null)
                .addIf(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, queue.next != null)
                .addIf(Player.COMMAND_SEEK_TO_PREVIOUS, queue.previous != null)
                .addIf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, queue.previous != null)
                .build(),
        ).build()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        val step = when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> 1
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> -1
            // As everywhere, this first goes back to the start of what is playing.
            Player.COMMAND_SEEK_TO_PREVIOUS ->
                if (controller.player.currentPosition > maxSeekToPreviousPosition) 0 else -1
            else -> 0
        }
        if (step != 0 && controller.skip(step)) return Futures.immediateVoidFuture()
        return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
    }
}
