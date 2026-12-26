package se.cuplex.bowerbird.account

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest.Prompt
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Google doesn't allow asking for these two together. */
enum class Permission(internal val scope: String) {
    YOUTUBE("https://www.googleapis.com/auth/youtube.force-ssl"),
    HISTORY("https://www.googleapis.com/auth/dataportability.myactivity.youtube"),
}

sealed interface Access {
    class Granted(val token: String) : Access
    /** Google's own screen has to be shown first. */
    class NeedsConsent(val screen: PendingIntent) : Access
}

class PermissionNotGiven : IOException("The permission was not given")

/**
 * Access to the user's Google account through Play Services, which shows the sign-in, renews the
 * access and keeps it. The app never sees a password and stores no tokens itself.
 */
class GoogleAccess(context: Context) {
    private val client = Identity.getAuthorizationClient(context)

    /** With [chooseAccount], Google always shows its screen, starting with the accounts. */
    suspend fun ask(permission: Permission, chooseAccount: Boolean = false): Access {
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(permission.scope)))
            .setOptOutIncludingGrantedScopes(true)
            .apply { if (chooseAccount) setPrompt(Prompt.SELECT_ACCOUNT) }
            .build()
        val result = client.authorize(request).await()
        result.pendingIntent?.takeIf { result.hasResolution() }?.let {
            return Access.NeedsConsent(it)
        }
        return Access.Granted(result.tokenFor(permission))
    }

    /** Reads the answer from Google's screen, and throws if the user declined. */
    fun readAnswer(permission: Permission, answer: Intent?) {
        client.getAuthorizationResultFromIntent(answer).tokenFor(permission)
    }

    /** Call this when Google no longer accepts [token]. */
    suspend fun forget(token: String) {
        client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
    }

    /** People can untick a permission and still continue. */
    private fun AuthorizationResult.tokenFor(permission: Permission): String =
        accessToken?.takeIf { permission.scope in grantedScopes } ?: throw PermissionNotGiven()
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { waiting ->
    addOnSuccessListener { waiting.resume(it) }
    addOnFailureListener { waiting.resumeWithException(it) }
    addOnCanceledListener { waiting.cancel() }
}
