package app.openradio

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.getSystemService
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.withResumed
import app.openradio.playback.RadioService
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.openradio.ui.AppRoot
import app.openradio.ui.AppViewModel
import app.openradio.ui.SupportPrompt
import app.openradio.ui.openSupportPage
import app.openradio.ui.settings.SupporterBadge
import app.openradio.ui.theme.LocalNeumorphicStyle
import app.openradio.ui.theme.NipperFmTheme
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {
    private var viewModel: AppViewModel? = null
    private var supportOpenRecorded = false
    private var supportStartupPending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val isFreshLauncherOpen = BuildConfig.SUPPORT_PROMPT_ENABLED &&
            savedInstanceState == null && intent.action == Intent.ACTION_MAIN
        supportStartupPending = isFreshLauncherOpen
        val container = (application as RadioApp).container
        // One quick read so the first frame already uses the saved theme (no flash).
        val initial = runBlocking { container.preferences.appearance.first() }
        val vm = ViewModelProvider(
            this,
            viewModelFactory {
                initializer {
                    // The same store is already loaded; this lets the first frame open the chosen start tab.
                    val favoritesPrefs = runBlocking { container.preferences.favoritesPrefs.first() }
                    AppViewModel(container, initial, favoritesPrefs)
                }
            },
        )[AppViewModel::class.java]
        viewModel = vm
        handleShortcutIntent(intent, vm)

        setContent {
            val prefs by vm.appearance.collectAsState()
            val scope = rememberCoroutineScope()
            var showSupport by remember { mutableStateOf(false) }
            var savingSupportChoice by remember { mutableStateOf(false) }
            // Location (coarse) pre-selects the user's country in Explore; detection runs once the
            // prompt resolves and falls back to the mobile network country if it is denied.
            val askPermissions = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestMultiplePermissions(),
            ) {
                vm.detectCountryOnce()
                if (isFreshLauncherOpen && !supportOpenRecorded) {
                    supportOpenRecorded = true
                    scope.launch {
                        val eligible = try {
                            container.preferences.recordSupportOpen(
                                System.currentTimeMillis(), allowPrompt = supportStartupPending,
                            )
                        } catch (_: IOException) {
                            false
                        }
                        if (eligible) {
                            lifecycle.withResumed { showSupport = supportStartupPending }
                        }
                        supportStartupPending = false
                    }
                }
            }
            LaunchedEffect(Unit) {
                val wanted = buildList {
                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                }
                askPermissions.launch(wanted.toTypedArray())
            }
            NipperFmTheme(prefs) {
                val dark = LocalNeumorphicStyle.current.isDark
                SideEffect {
                    val barStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
                    enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
                    if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
                }
                AppRoot(vm)
                if (showSupport) {
                    fun finish(disabled: Boolean = false, openLink: Boolean = false) {
                        if (savingSupportChoice) return
                        savingSupportChoice = true
                        scope.launch {
                            try {
                                container.preferences.finishSupportPrompt(
                                    System.currentTimeMillis(), disabled,
                                )
                                showSupport = false
                                if (openLink) openSupportPage(this@MainActivity)
                            } catch (_: IOException) {
                                Toast.makeText(
                                    this@MainActivity,
                                    R.string.support_preference_error,
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } finally {
                                savingSupportChoice = false
                            }
                        }
                    }
                    SupportPrompt(
                        saving = savingSupportChoice,
                        onSupport = { finish(openLink = true) },
                        onLater = { finish() },
                        onDisable = { finish(disabled = true) },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        SupporterBadge.refresh(applicationContext)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        supportStartupPending = false
    }

    override fun onStop() {
        supportStartupPending = false
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        supportStartupPending = false
        setIntent(intent)
        viewModel?.let { handleShortcutIntent(intent, it) }
    }

    private fun handleShortcutIntent(intent: Intent?, vm: AppViewModel) {
        when (intent?.action) {
            ACTION_LAST_STATION -> vm.requestOpenLastStationShortcut()
            ACTION_OPEN_SLEEP_TIMER -> {
                getSystemService<NotificationManager>()?.cancel(RadioService.SLEEP_SETUP_NOTIFICATION_ID)
                vm.requestOpenSleepTimer()
                setIntent(Intent(this, MainActivity::class.java))
            }
            ACTION_OPEN_SLEEP_SOUNDS -> {
                vm.requestOpenSleepSounds()
                setIntent(Intent(this, MainActivity::class.java))
            }
            ACTION_PLAY_STATION -> {
                val uri = intent.data
                if (uri?.scheme == "nipperfm" && uri.authority == "station") {
                    uri.pathSegments.singleOrNull()?.let(vm::playStationShortcut)
                }
                setIntent(Intent(this, MainActivity::class.java))
            }
            ACTION_PLAY_LAST_STATION -> {
                vm.playLastStationNow()
                // Don't replay on rotation / process recreation.
                setIntent(Intent(this, MainActivity::class.java))
            }
        }
    }

    companion object {
        const val ACTION_OPEN_SLEEP_TIMER = "app.openradio.action.OPEN_SLEEP_TIMER"
        /** Sleep-sound notification tap: opens the Sleep sounds screen. */
        const val ACTION_OPEN_SLEEP_SOUNDS = "app.openradio.action.OPEN_SLEEP_SOUNDS"
        const val ACTION_PLAY_STATION = "app.openradio.action.PLAY_STATION"
        const val ACTION_LAST_STATION = "app.openradio.action.LAST_STATION"
        /** Plays the most recent station immediately (Assistant, dynamic shortcut). */
        const val ACTION_PLAY_LAST_STATION = "app.openradio.action.PLAY_LAST_STATION"
    }
}
