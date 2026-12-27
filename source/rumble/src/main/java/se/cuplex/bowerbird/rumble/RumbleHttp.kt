package se.cuplex.bowerbird.rumble

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Something that Rumble doesn't offer or allow, in words for the user. */
class RumbleException(message: String) : IOException(message)

/** Rumble wants to see a person in a browser before it answers. */
class RumbleCheckException : IOException("Rumble wants to check that you're not a robot.")

/** The user has to sign in, maybe once more. */
class RumbleSignedOutException : IOException("You're not signed in to Rumble.")

/**
 * Plain requests for Rumble's public pages. They have their own cookies, which are forgotten when
 * the app closes and are never those of a signed-in user.
 */
internal class RumbleHttp(userAgent: () -> String) {
    private val agent by lazy(userAgent)

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(MemoryCookieJar()) // Rumble's first answer redirects in circles without one.
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder().header("User-Agent", agent)
                    .header("Accept-Language", "en-US").build(),
            )
        }
        .build()

    /** The status and the page. Blocks. */
    fun get(path: String): Pair<Int, String> {
        val request = Request.Builder().url(RumblePages.BASE + path)
            .header("Referer", RumblePages.BASE + "/").build()
        return client.newCall(request).execute().use { it.code to it.body.string() }
    }

    private class MemoryCookieJar : CookieJar {
        private val cookies = ConcurrentHashMap<String, Cookie>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) =
            cookies.forEach { this.cookies["${it.domain} ${it.path} ${it.name}"] = it }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val now = System.currentTimeMillis()
            return cookies.values.filter { it.expiresAt > now && it.matches(url) }
        }
    }
}
