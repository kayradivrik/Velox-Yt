package com.velox.studio

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.velox.studio.core.YouTubeEngine
import com.velox.studio.ui.VeloxRootScreen
import com.velox.studio.ui.VeloxViewModel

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

        handleShareIntent(intent)

        setContent {
            VeloxRootScreen(viewModel = viewModel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null || intent.getBooleanExtra(EXTRA_INTENT_CONSUMED, false)) return
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.putExtra(EXTRA_INTENT_CONSUMED, true)
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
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
