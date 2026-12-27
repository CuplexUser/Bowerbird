package se.cuplex.bowerbird.sharing

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.util.Log
import se.cuplex.bowerbird.BuildConfig
import java.io.File
import java.time.Instant
import kotlin.system.exitProcess

/** Keeps what is needed to find out why the app stopped. It never leaves the phone by itself. */
internal object ErrorReport {
    private const val LOG_LINES = 200

    fun isErrorProcess(app: Application): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) {
            Application.getProcessName()
        } else {
            File("/proc/self/cmdline").readText().trimEnd('\u0000')
        }
        return name == app.packageName + ":error"
    }

    /** Shows a report instead of just closing when something unexpected happens. */
    fun watch(context: Context) = Thread.setDefaultUncaughtExceptionHandler { _, error ->
        try {
            Log.e("Bowerbird", "Stopped", error)
            file(context).writeText("${Instant.now()}\n${Log.getStackTraceString(error)}")
            context.startActivity(screen(context))
        } finally {
            Process.killProcess(Process.myPid())
            exitProcess(10)
        }
    }

    fun isWaiting(context: Context) = file(context).exists()

    fun screen(context: Context): Intent = Intent(context, ErrorActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

    /** The error that stopped the app, once. */
    fun take(context: Context): String? = file(context).takeIf { it.exists() }?.let {
        val text = it.readText()
        it.delete()
        text
    }

    /** Versions, the [error] if there was one, and the app's last messages. Blocks. */
    fun create(error: String?): String = buildString {
        appendLine("Bowerbird ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Android ${Build.VERSION.RELEASE}, ${Build.MANUFACTURER} ${Build.MODEL}")
        if (error != null) appendLine().appendLine(error.trim())
        appendLine().appendLine("Last messages:")
        append(recentLog())
    }

    /** Android only lets an app read its own messages. */
    private fun recentLog(): String = try {
        val process = ProcessBuilder("logcat", "-d", "-t", "$LOG_LINES", "*:W")
            .redirectErrorStream(true).start()
        process.inputStream.bufferedReader().readText()
    } catch (e: java.io.IOException) {
        "Not available: ${e.message}"
    }

    private fun file(context: Context) = File(context.filesDir, "error.txt")
}
