package com.velox.studio

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.ui.VeloxRootScreen
import com.velox.studio.ui.VeloxViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val viewModel: VeloxViewModel by viewModels()

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional notification permission on Android 13+ */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        // Seamless system auto-enter PiP on Android 12+ when swiping Home while video plays
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            lifecycleScope.launch {
                viewModel.pipEligible.collect { eligible ->
                    runCatching {
                        val params = PictureInPictureParams.Builder()
                            .setAspectRatio(Rational(16, 9))
                            .setAutoEnterEnabled(eligible)
                            .build()
                        setPictureInPictureParams(params)
                    }
                }
            }
        }

        handleShareIntent(intent)

        setContent {
            VeloxRootScreen(viewModel = viewModel)
        }
    }

    /** Manually enters floating Picture-in-Picture video window on demand. */
    fun enterVideoPipMode() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        runCatching {
            val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setAutoEnterEnabled(viewModel.pipEligible.value)
            }
            enterPictureInPictureMode(builder.build())
        }
    }

    override fun onResume() {
        super.onResume()
        VeloxApp.isAppInForeground = true
        viewModel.onAppForegrounded()
    }

    override fun onPause() {
        VeloxApp.isAppInForeground = false
        super.onPause()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 8–11 automatic PiP trigger when user presses Home during video playback
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            viewModel.pipEligible.value &&
            !isInPictureInPictureMode
        ) {
            enterVideoPipMode()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        viewModel.setInPipMode(isInPictureInPictureMode)
        if (!isInPictureInPictureMode && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(16, 9))
                    .setAutoEnterEnabled(viewModel.pipEligible.value)
                    .build()
                setPictureInPictureParams(params)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null || intent.getBooleanExtra(EXTRA_INTENT_CONSUMED, false)) return
        if (intent.action == Intent.ACTION_VIEW && intent.data != null) {
            val rawUri = intent.data.toString()
            if (com.velox.studio.player.TogetherSyncClient.parseJamInviteUri(rawUri) != null) {
                intent.putExtra(EXTRA_INTENT_CONSUMED, true)
                viewModel.handleJamDeepLink(rawUri)
                return
            }
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.putExtra(EXTRA_INTENT_CONSUMED, true)
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            if (com.velox.studio.player.TogetherSyncClient.parseJamInviteUri(sharedText) != null) {
                viewModel.handleJamDeepLink(sharedText)
                return
            }
            val url = YouTubeEngine.extractFirstUrl(sharedText) ?: sharedText.trim()
            if (url.isNotBlank()) {
                viewModel.inspectUrl(url)
            }
        }
    }

    companion object {
        private const val EXTRA_INTENT_CONSUMED = "com.velox.studio.EXTRA_INTENT_CONSUMED"
    }
}
