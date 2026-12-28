package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.ai.configureAppCheck
import com.example.ui.ElectronStudioApp
import com.example.ui.theme.ElectronTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    private val screenShareLaunchRequest = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI or Firebase calls.
        configureAppCheck(this, intent)

        // STEP 2: Enable full edge-to-edge dark studio rendering.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        handleLiveCallIntentExtras(intent)

        setContent {
            val shouldStartScreenShare by screenShareLaunchRequest.collectAsState()
            ElectronTheme {
                ElectronStudioApp(
                    pendingScreenShareLaunch = shouldStartScreenShare,
                    onConsumeScreenShareLaunch = { screenShareLaunchRequest.value = false }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLiveCallIntentExtras(intent)
    }

    private fun handleLiveCallIntentExtras(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_START_SCREEN_SHARE, false) == true) {
            intent.removeExtra(EXTRA_START_SCREEN_SHARE)
            screenShareLaunchRequest.value = true
        }
    }

    companion object {
        const val EXTRA_START_SCREEN_SHARE = "com.example.EXTRA_START_SCREEN_SHARE"
    }
}
