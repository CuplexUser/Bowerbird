package se.cuplex.bowerbird.rumble

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Plain HTTP for Rumble pages. Cookies are shared with the WebView because Rumble answers the
 * first request with a cookie and a redirect to the same page, which loops without a cookie jar.
 */
internal class RumbleHttp(context: Context) {
    val userAgent: String = WebSettings.getDefaultUserAgent(context.applicationContext)

    val client: OkHttpClient = OkHttpClient.Builder()
        .cookieJar(WebViewCookieJar)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent).build())
        }
        .build()

    private object WebViewCookieJar : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val manager = CookieManager.getInstance()
            cookies.forEach { manager.setCookie(url.toString(), it.toString()) }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            CookieManager.getInstance().getCookie(url.toString())?.split(';')
                ?.mapNotNull { Cookie.parse(url, it.trim()) }.orEmpty()
    }
}
