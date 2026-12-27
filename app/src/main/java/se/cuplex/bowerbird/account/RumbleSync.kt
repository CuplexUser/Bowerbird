package se.cuplex.bowerbird.account

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import se.cuplex.bowerbird.data.Library
import se.cuplex.bowerbird.rumble.RumbleAccount
import se.cuplex.bowerbird.rumble.RumbleSignedOutException
import se.cuplex.bowerbird.rumble.RumbleSource
import se.cuplex.bowerbird.ui.errorText
import java.time.Instant

data class RumbleState(
    val signedIn: Boolean = false,
    val syncedAt: Instant? = null,
    val syncing: Boolean = false,
    /** How many channels the user follows at Rumble. */
    val followed: Int = 0,
    val problem: String? = null,
)

/** Brings the channels that the user follows at Rumble into the [library]. */
class RumbleSync(
    context: Context,
    private val account: RumbleAccount,
    private val source: RumbleSource,
    private val library: Library,
) {
    private val stored = context.getSharedPreferences("rumble", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val _state = MutableStateFlow(
        RumbleState(
            signedIn = stored.getBoolean(SIGNED_IN, false),
            syncedAt = stored.getLong(SYNCED_AT, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli),
            followed = stored.getStringSet(FOLLOWED, null).orEmpty().size,
        ),
    )
    val state = _state.asStateFlow()

    /** For after Rumble's own page, where the user may have signed in or passed a check. */
    suspend fun returned() {
        account.close()
        sync(isFirst = !_state.value.signedIn)
    }

    suspend fun sync(isFirst: Boolean = false) = lock.withLock {
        _state.update { it.copy(syncing = true, problem = null) }
        try {
            val channels = account.followedChannels()
            library.syncSubscriptions(channels, stored.getStringSet(FOLLOWED, null).orEmpty())
            val now = Instant.now()
            stored.edit().putBoolean(SIGNED_IN, true).putLong(SYNCED_AT, now.toEpochMilli())
                .putStringSet(FOLLOWED, channels.map { it.id }.toSet()).apply()
            _state.update { it.copy(signedIn = true, syncedAt = now, followed = channels.size) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RumbleSignedOutException) {
            stored.edit().remove(SIGNED_IN).apply()
            _state.update {
                it.copy(
                    signedIn = false,
                    // Someone who just looked at the page knows that they didn't sign in.
                    problem = "Your Rumble sign-in has expired. Please sign in again."
                        .takeUnless { isFirst },
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Follows: ${e.javaClass.simpleName} ${e.message}")
            _state.update { it.copy(problem = errorText(e)) }
        } finally {
            _state.update { it.copy(syncing = false) }
        }
    }

    /** What was brought in stays. */
    suspend fun signOut() = lock.withLock {
        account.signOut()
        stored.edit().clear().apply()
        _state.value = RumbleState()
    }

    /** Returns what went wrong, or null when the message was sent. */
    suspend fun sendChat(videoId: String, text: String): String? = try {
        account.sendChat(source, videoId, text)
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Chat: ${e.javaClass.simpleName} ${e.message}")
        errorText(e)
    }

    private companion object {
        const val TAG = "BowerbirdRumble"
        const val SIGNED_IN = "signedIn"
        const val SYNCED_AT = "syncedAt"
        const val FOLLOWED = "followed"
    }
}
