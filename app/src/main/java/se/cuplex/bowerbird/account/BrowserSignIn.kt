package se.cuplex.bowerbird.account

import android.content.Context
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import se.cuplex.bowerbird.BuildConfig
import se.cuplex.bowerbird.youtube.account.GoogleApiException
import se.cuplex.bowerbird.youtube.account.OAuthTokens
import se.cuplex.bowerbird.youtube.account.Tokens
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import java.time.Instant
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Signs in to YouTube through the browser. Unlike the sign-in of Play Services, Google's web page
 * lets people choose between the channels of one account.
 */
class BrowserSignIn(context: Context) {
    private val stored = context.getSharedPreferences("browserSignIn", Context.MODE_PRIVATE)
    private val google =
        OAuthTokens(BuildConfig.GOOGLE_CLIENT_ID, BuildConfig.GOOGLE_CLIENT_SECRET)
    private var waiting: ServerSocket? = null
    private var tokens: Tokens? = null

    /** False in builds without a client of their own. */
    val isAvailable get() = BuildConfig.GOOGLE_CLIENT_ID.isNotEmpty()

    /** Stays true when the permission has expired, so that no other channel takes its place. */
    val isConnected get() = isAvailable && stored.contains(REFRESH)

    /**
     * Shows Google's page with [open] and waits until the browser brings the answer to an address
     * that only exists on this phone. Then [close] has to bring the app back to the front, because
     * Android blocks the network for apps behind another one. Returns false if the user started
     * over in the meantime.
     */
    suspend fun signIn(open: (Uri) -> Unit, close: () -> Unit): Boolean {
        waiting?.close()
        val verifier = random()
        val state = random()
        val server = runInterruptible(Dispatchers.IO) {
            ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        }
        waiting = server
        val redirect = "http://127.0.0.1:${server.localPort}"
        val code = try {
            open(Uri.parse(google.signInPage(Permission.YOUTUBE.scope, redirect, state, verifier)))
            runInterruptible(Dispatchers.IO) { waitForCode(server, state) }
        } catch (_: SocketTimeoutException) {
            throw IOException("The sign-in took too long. Please try again.")
        } catch (_: SocketException) {
            return false
        } finally {
            server.close()
        }
        close()
        val answer = exchange(code, redirect, verifier)
        val refresh = answer.refresh ?: throw IOException("Google gave no lasting permission.")
        stored.edit().putString(REFRESH, encrypt(refresh)).apply()
        tokens = answer
        return true
    }

    /** The network only comes back a moment after the app is in front again. */
    private suspend fun exchange(code: String, redirect: String, verifier: String): Tokens {
        repeat(20) {
            try {
                return google.exchange(code, redirect, verifier)
            } catch (_: UnknownHostException) {
                delay(500)
            }
        }
        return google.exchange(code, redirect, verifier)
    }

    /** Null when the user has to sign in again. */
    suspend fun token(): String? {
        tokens?.takeIf { it.expiresAt > Instant.now() }?.let { return it.access }
        val refresh = refreshToken() ?: return null
        return try {
            google.refresh(refresh).also { tokens = it }.access
        } catch (e: GoogleApiException) {
            if (e.reason != "invalid_grant") throw e
            stored.edit().putString(REFRESH, "").apply() // Taken back by the user, or expired.
            null
        }
    }

    /** Makes the next [token] a new one. */
    fun expire() {
        tokens = null
    }

    fun clear() {
        tokens = null
        stored.edit().clear().apply()
    }

    private fun waitForCode(server: ServerSocket, state: String): String {
        val deadline = System.nanoTime() + WAIT_MS * 1_000_000L
        while (true) {
            val left = (deadline - System.nanoTime()) / 1_000_000
            if (left <= 0) throw SocketTimeoutException()
            server.soTimeout = left.toInt()
            server.accept().use { browser ->
                browser.soTimeout = 5_000
                val address = try {
                    readAddress(browser)
                } catch (_: IOException) {
                    null
                }
                // Browsers also ask for an icon, and other apps could knock here as well.
                if (address?.getQueryParameter("state") != state) {
                    answer(browser, "404 Not Found", "Nothing here")
                    return@use
                }
                answer(browser, "200 OK", "You can go back to Bowerbird now.")
                return address.getQueryParameter("code") ?: throw PermissionNotGiven()
            }
        }
    }

    /** The first line of a request is like `GET /?state=…&code=… HTTP/1.1`. */
    private fun readAddress(browser: Socket): Uri? {
        val line = StringBuilder()
        val input = browser.getInputStream()
        while (line.length < 8_192) {
            val next = input.read()
            if (next < 0 || next == '\n'.code) break
            line.append(next.toChar())
        }
        val path = line.split(' ').getOrNull(1) ?: return null
        return Uri.parse("http://127.0.0.1$path")
    }

    private fun answer(browser: Socket, status: String, text: String) = try {
        val page = "<!doctype html><meta name=viewport content='width=device-width'>" +
            "<title>Bowerbird</title><p style='font:1.25rem sans-serif;margin:2rem'>$text</p>"
        browser.getOutputStream().write(
            ("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: ${page.length}\r\nConnection: close\r\n\r\n$page").toByteArray(),
        )
    } catch (_: IOException) {
        // The browser has what we need from it already.
    }

    private fun random(): String {
        val bytes = ByteArray(32).also(SecureRandom()::nextBytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }

    private fun refreshToken(): String? = try {
        stored.getString(REFRESH, null)?.ifEmpty { null }?.let(::decrypt)
    } catch (_: GeneralSecurityException) {
        null // The key is gone, so the user has to sign in again.
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return listOf(cipher.iv, cipher.doFinal(text.toByteArray()))
            .joinToString(":") { Base64.encodeToString(it, Base64.NO_WRAP) }
    }

    private fun decrypt(text: String): String {
        val (iv, data) = text.split(':').map { Base64.decode(it, Base64.NO_WRAP) }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(data))
    }

    /** The key never leaves the phone's secure storage. */
    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keys.getKey(KEY, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val REFRESH = "refresh"
        const val KEY = "googleSignIn"
        const val CIPHER = "AES/GCM/NoPadding"
        const val WAIT_MS = 10 * 60 * 1_000
    }
}
