package se.cuplex.bowerbird

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.OrientationEventListener
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.sharing.ErrorReport
import se.cuplex.bowerbird.ui.BowerbirdScreen
import se.cuplex.bowerbird.ui.BowerbirdTheme
import se.cuplex.bowerbird.ui.isDark

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val app get() = application as BowerbirdApp
    private val player get() = app.playerController
    private var inPictureInPicture by mutableStateOf(false)
    private var playerExpanded by mutableStateOf(false)
    private var fullscreen by mutableStateOf(false)

    /** Allows rotation again once the phone is upright, after fullscreen was closed. */
    private val uprightListener by lazy {
        object : OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees in 0..30 || degrees in 330..359) {
                    disable()
                    if (!fullscreen) {
                        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }
            }
        }
    }

    private val playingListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = updatePictureInPicture()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android doesn't let an app open a screen when it stopped in the background.
        if (ErrorReport.isWaiting(this)) {
            startActivity(ErrorReport.screen(this))
            finish()
            return
        }
        playerExpanded = savedInstanceState?.getBoolean(EXPANDED) ?: false
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        addOnPictureInPictureModeChangedListener {
            inPictureInPicture = it.isInPictureInPictureMode
            // Closing the small window, unlike expanding it, leaves the activity stopped.
            if (!inPictureInPicture && lifecycle.currentState == Lifecycle.State.CREATED) {
                player.player.pause()
            }
        }
        player.player.addListener(playingListener)
        lifecycleScope.launch {
            merge(player.listening, app.settings.floatingWindow).collect { updatePictureInPicture() }
        }
        setContent {
            val look by app.settings.look.collectAsStateWithLifecycle()
            val dark = look.isDark()
            // The icons in the system bars have to stand out from the app's colors.
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
            }
            BowerbirdTheme(look) {
                val background = MaterialTheme.colorScheme.background.toArgb()
                LaunchedEffect(background) { window.setBackgroundDrawable(background.toDrawable()) }
                BowerbirdScreen(
                    app = app,
                    playerExpanded = playerExpanded,
                    onPlayerExpanded = {
                        playerExpanded = it
                        if (!it && fullscreen) changeFullscreen(false)
                        updatePictureInPicture()
                    },
                    fullscreen = fullscreen,
                    onFullscreen = ::changeFullscreen,
                    onHideBars = ::hideBars,
                    inPictureInPicture = inPictureInPicture,
                )
            }
        }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(EXPANDED, playerExpanded)
    }

    override fun onStart() {
        super.onStart()
        player.setVisible(true)
    }

    override fun onStop() {
        player.setVisible(false)
        super.onStop()
    }

    override fun onDestroy() {
        uprightListener.disable()
        player.player.removeListener(playingListener)
        super.onDestroy()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // From Android 12 on, the system does this by itself.
        if (Build.VERSION.SDK_INT < 31 && shouldUsePictureInPicture()) {
            enterPictureInPictureMode(pictureInPictureParams().build())
        }
    }

    /** Opens shared and tapped video links. */
    private fun handle(intent: Intent) {
        if (BuildConfig.DEBUG && intent.hasExtra("mute")) {
            player.player.volume = if (intent.getBooleanExtra("mute", false)) 0f else 1f
        }
        val text = intent.dataString ?: intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val id = app.videoIdFrom(text) ?: return
        player.play(Video(id, "", "", "", null))
        playerExpanded = true
        updatePictureInPicture()
    }

    private fun changeFullscreen(on: Boolean) {
        fullscreen = on
        if (resources.configuration.smallestScreenWidthDp >= 600) return // Tablets have room.
        if (on) {
            uprightListener.disable()
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            // The phone is probably still held sideways, so insist on upright for now.
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            uprightListener.enable()
        }
    }

    private fun hideBars(hide: Boolean) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hide) {
            bars.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            bars.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun shouldUsePictureInPicture() = playerExpanded && player.player.isPlaying &&
        !player.listening.value && app.settings.floatingWindow.value

    private fun pictureInPictureParams() =
        PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))

    private fun updatePictureInPicture() {
        if (Build.VERSION.SDK_INT >= 31) {
            setPictureInPictureParams(
                pictureInPictureParams().setAutoEnterEnabled(shouldUsePictureInPicture()).build(),
            )
        }
    }

    private companion object {
        const val EXPANDED = "playerExpanded"
    }
}
