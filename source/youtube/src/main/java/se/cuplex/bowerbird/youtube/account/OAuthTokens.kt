package se.cuplex.bowerbird.youtube.account

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParser
import com.grack.nanojson.JsonParserException
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import se.cuplex.bowerbird.youtube.io
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64

class Tokens(
    val access: String,
    val expiresAt: Instant,
    /** Gets new access later. Only given at sign-in. */
    val refresh: String?,
)

/** Google's sign-in for apps that use the browser, protected with PKCE. */
class OAuthTokens(private val clientId: String, private val clientSecret: String) {
    private val api = GoogleApi()

    /** The page that asks for the account, the channel and the permission. */
    fun signInPage(scope: String, redirect: String, state: String, verifier: String): String =
        "https://accounts.google.com/o/oauth2/v2/auth".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("redirect_uri", redirect)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("scope", scope)
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge", challenge(verifier))
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("access_type", "offline")
            .addQueryParameter("prompt", "select_account consent")
            .build().toString()

    suspend fun exchange(code: String, redirect: String, verifier: String): Tokens = request(
        "grant_type" to "authorization_code", "code" to code,
        "redirect_uri" to redirect, "code_verifier" to verifier,
    )

    suspend fun refresh(token: String): Tokens =
        request("grant_type" to "refresh_token", "refresh_token" to token)

    private suspend fun request(vararg fields: Pair<String, String>): Tokens = io {
        val body = FormBody.Builder().add("client_id", clientId).add("client_secret", clientSecret)
        fields.forEach { (name, value) -> body.add(name, value) }
        val request = Request.Builder().url("https://oauth2.googleapis.com/token").post(body.build())
        api.client.newCall(request.build()).execute().use { response ->
            val answer = try {
                JsonParser.`object`().from(response.body.string())
            } catch (_: JsonParserException) {
                JsonObject()
            }
            val access = answer.getString("access_token")
            if (!response.isSuccessful || access == null) {
                throw GoogleApiException(
                    response.code, answer.getString("error"),
                    answer.getString("error_description") ?: "Sign-in failed (${response.code})",
                )
            }
            // A minute of margin, so that it doesn't expire on its way.
            val expires = Instant.now().plusSeconds(answer.getLong("expires_in", 3600) - 60)
            Tokens(access, expires, answer.getString("refresh_token"))
        }
    }

    internal companion object {
        fun challenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    }
}
