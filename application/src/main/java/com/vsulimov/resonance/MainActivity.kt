package com.vsulimov.resonance

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.vsulimov.resonance.core.Constants
import com.vsulimov.resonance.core.ui.getAppContainer
import com.vsulimov.resonance.data.settings.AppThemeMode
import com.vsulimov.resonance.ui.navigation.MainShell
import com.vsulimov.resonance.ui.screens.auth.AuthScreen
import com.vsulimov.resonance.ui.screens.nearbydevices.NearbyDevicesPermissionScreen
import com.vsulimov.resonance.ui.screens.notifications.NotificationPermissionScreen
import com.vsulimov.resonance.ui.screens.serverconfig.ServerConfigScreen
import com.vsulimov.resonance.ui.screens.welcome.WelcomeScreen
import com.vsulimov.resonance.ui.theme.Motion
import com.vsulimov.resonance.ui.theme.ResonanceTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared slide transition spec for root navigation destinations. */
private val SlideTransitionSpec = tween<IntOffset>(
    durationMillis = Motion.DURATION_MEDIUM,
    easing = Motion.EASING_EMPHASIZED
)

/** Shared fade-in transition spec for root navigation destinations. */
private val FadeInTransitionSpec = tween<Float>(
    durationMillis = Motion.DURATION_MEDIUM,
    easing = Motion.EASING_ENTER
)

/** Shared fade-out transition spec for root navigation destinations. */
private val FadeOutTransitionSpec = tween<Float>(
    durationMillis = Motion.DURATION_MEDIUM,
    easing = Motion.EASING_EXIT
)

/** Route names for the root navigation graph, covering onboarding and the main app shell. */
private object Routes {
    /** Route to the welcome screen. */
    const val WELCOME = "welcome"

    /** Route to the nearby devices permission rationale screen. */
    const val NEARBY_DEVICES_PERMISSION = "nearby_devices_permission"

    /** Route to the notification permission rationale screen. */
    const val NOTIFICATION_PERMISSION = "notification_permission"

    /** Route to the server configuration screen. */
    const val SERVER_CONFIG = "server_config"

    /** Navigation argument key for the Subsonic server URL. */
    const val ARG_SERVER_URL = "serverUrl"

    /** Base route to the authentication screen, requires a URL argument. */
    const val AUTH = "auth/{$ARG_SERVER_URL}"

    /** Route to the main logged-in shell of the app. */
    const val HOME = "home"

    /**
     * Encodes server URL parameter and returns navigation route for Auth screen.
     *
     * @param serverUrl The URL of the Subsonic server.
     * @return The formatted navigation route string.
     */
    fun auth(serverUrl: String) = "auth/${Uri.encode(serverUrl)}"
}

/**
 * Main entry point of the Resonance application.
 */
class MainActivity : ComponentActivity() {

    private var pendingNotificationTarget by mutableStateOf<String?>(null)

    /**
     * Called when the activity is starting. Configures Edge-to-Edge window insets,
     * preloads persistent repositories off the main thread, and sets up the root navigation graph.
     *
     * @param savedInstanceState Previously saved instance state, if the activity is being recreated.
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        disableNavigationBarContrastEnforcement()

        if (savedInstanceState == null) {
            consumeNotificationTarget(intent)
        } else {
            pendingNotificationTarget = savedInstanceState.getString(STATE_PENDING_NOTIFICATION_TARGET)
        }

        val appContainer = getAppContainer()
        var isInitialized by mutableStateOf(
            appContainer.credentialsRepository.isLoaded() &&
                appContainer.settingsRepository.isLoaded()
        )

        if (!isInitialized) {
            val contentView = findViewById<View>(android.R.id.content)
            val preDrawListener = object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean = if (isInitialized) {
                    if (contentView.viewTreeObserver.isAlive) {
                        contentView.viewTreeObserver.removeOnPreDrawListener(this)
                    }
                    true
                } else {
                    false
                }
            }
            contentView.viewTreeObserver.addOnPreDrawListener(preDrawListener)

            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        coroutineScope {
                            launch { appContainer.credentialsRepository.ensureLoaded() }
                            launch { appContainer.settingsRepository.ensureLoaded() }
                        }
                    }
                    isInitialized = true
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w(TAG, "Failed to preload repositories (${e::class.java.simpleName})")
                    isInitialized = true
                } finally {
                    if (contentView.viewTreeObserver.isAlive) {
                        contentView.viewTreeObserver.removeOnPreDrawListener(preDrawListener)
                    }
                }
            }
        }

        setContent {
            if (!isInitialized) {
                return@setContent
            }

            val startRoute = remember {
                if (appContainer.credentialsRepository.hasCredentials()) {
                    Routes.HOME
                } else {
                    Routes.WELCOME
                }
            }
            val themeMode by appContainer.settingsRepository.themeModeState.collectAsStateWithLifecycle()
            val isDynamicColorEnabled by appContainer.settingsRepository
                .isDynamicColorEnabledState
                .collectAsStateWithLifecycle()
            val accentColor by appContainer.settingsRepository
                .accentColorState
                .collectAsStateWithLifecycle()

            val isDarkTheme = when (themeMode) {
                AppThemeMode.SYSTEM -> isSystemInDarkTheme()
                AppThemeMode.LIGHT -> false
                AppThemeMode.DARK -> true
            }

            DisposableEffect(isDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, LIGHT_NAV_BAR_DARK_SCRIM)
                    }
                )
                disableNavigationBarContrastEnforcement()
                onDispose { }
            }

            val navController = rememberNavController()

            LaunchedEffect(navController) {
                if ((!appContainer.credentialsRepository.hasCredentials()) &&
                    (navController.currentDestination?.route == Routes.HOME)
                ) {
                    pendingNotificationTarget = null
                    navController.navigate(Routes.WELCOME) {
                        popUpTo(navController.graph.id) {
                            inclusive = true
                        }
                        launchSingleTop = true
                    }
                }
            }

            ResonanceTheme(
                darkTheme = isDarkTheme,
                dynamicColor = isDynamicColorEnabled,
                accentColor = accentColor
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    NavHost(
                        navController = navController,
                        startDestination = startRoute,
                        enterTransition = {
                            slideIntoContainer(
                                towards = AnimatedContentTransitionScope.SlideDirection.Left,
                                animationSpec = SlideTransitionSpec
                            ) + fadeIn(animationSpec = FadeInTransitionSpec)
                        },
                        exitTransition = {
                            slideOutOfContainer(
                                towards = AnimatedContentTransitionScope.SlideDirection.Left,
                                animationSpec = SlideTransitionSpec
                            ) + fadeOut(animationSpec = FadeOutTransitionSpec)
                        },
                        popEnterTransition = {
                            slideIntoContainer(
                                towards = AnimatedContentTransitionScope.SlideDirection.Right,
                                animationSpec = SlideTransitionSpec
                            ) + fadeIn(animationSpec = FadeInTransitionSpec)
                        },
                        popExitTransition = {
                            slideOutOfContainer(
                                towards = AnimatedContentTransitionScope.SlideDirection.Right,
                                animationSpec = SlideTransitionSpec
                            ) + fadeOut(animationSpec = FadeOutTransitionSpec)
                        }
                    ) {
                        composable(route = Routes.WELCOME) { backStackEntry ->
                            WelcomeScreen(
                                onGetStartedClick = {
                                    val nextRoute = when {
                                        needsNearbyDevicesPermission() -> Routes.NEARBY_DEVICES_PERMISSION
                                        needsNotificationPermission() -> Routes.NOTIFICATION_PERMISSION
                                        else -> Routes.SERVER_CONFIG
                                    }
                                    navController.navigateIfResumed(backStackEntry, nextRoute)
                                }
                            )
                        }
                        composable(route = Routes.NEARBY_DEVICES_PERMISSION) { backStackEntry ->
                            NearbyDevicesPermissionScreen(
                                onContinue = {
                                    val nextRoute = if (needsNotificationPermission()) {
                                        Routes.NOTIFICATION_PERMISSION
                                    } else {
                                        Routes.SERVER_CONFIG
                                    }
                                    navController.navigateIfCurrent(backStackEntry, nextRoute) {
                                        popUpTo(Routes.NEARBY_DEVICES_PERMISSION) {
                                            inclusive = true
                                        }
                                    }
                                },
                                onBackClick = { navController.popBackIfResumed(backStackEntry) }
                            )
                        }
                        composable(route = Routes.NOTIFICATION_PERMISSION) { backStackEntry ->
                            NotificationPermissionScreen(
                                onContinue = {
                                    navController.navigateIfCurrent(backStackEntry, Routes.SERVER_CONFIG) {
                                        popUpTo(Routes.NOTIFICATION_PERMISSION) {
                                            inclusive = true
                                        }
                                    }
                                },
                                onBackClick = { navController.popBackIfResumed(backStackEntry) }
                            )
                        }
                        composable(route = Routes.SERVER_CONFIG) { backStackEntry ->
                            ServerConfigScreen(
                                onContinue = { url ->
                                    navController.navigateIfResumed(backStackEntry, Routes.auth(url))
                                },
                                onBackClick = { navController.popBackIfResumed(backStackEntry) }
                            )
                        }
                        composable(
                            route = Routes.AUTH,
                            arguments = listOf(navArgument(Routes.ARG_SERVER_URL) { type = NavType.StringType })
                        ) { backStackEntry ->
                            AuthScreen(
                                onBackClick = { navController.popBackIfResumed(backStackEntry) },
                                onAuthSuccess = {
                                    navController.navigateIfResumed(backStackEntry, Routes.HOME) {
                                        popUpTo(navController.graph.id) {
                                            inclusive = true
                                        }
                                    }
                                }
                            )
                        }
                        composable(route = Routes.HOME) { backStackEntry ->
                            MainShell(
                                onLogout = {
                                    pendingNotificationTarget = null
                                    navController.navigateIfResumed(backStackEntry, Routes.WELCOME) {
                                        popUpTo(navController.graph.id) {
                                            inclusive = true
                                        }
                                    }
                                },
                                pendingNotificationTarget = pendingNotificationTarget,
                                onNotificationTargetHandled = { pendingNotificationTarget = null }
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Handles new launch intents delivered while [MainActivity] is already at the top of the task
     * (`launchMode="singleTop"`), updating the stored intent and routing notification targets.
     *
     * @param intent The newly delivered [Intent].
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeNotificationTarget(intent)
    }

    /**
     * Saves any unconsumed notification navigation target across configuration changes.
     *
     * @param outState Bundle in which to place saved instance state.
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_PENDING_NOTIFICATION_TARGET, pendingNotificationTarget)
    }

    /**
     * Extracts and clears any pending notification navigation target from [intent].
     *
     * @param intent Incoming launch or new intent delivered to [MainActivity].
     */
    private fun consumeNotificationTarget(intent: Intent?) {
        val target = intent?.getStringExtra(EXTRA_NOTIFICATION_TARGET) ?: return
        intent.removeExtra(EXTRA_NOTIFICATION_TARGET)
        pendingNotificationTarget = target
    }

    /**
     * Disables Android 10+ automatic three-button navigation bar contrast scrim enforcement
     * after edge-to-edge configuration.
     */
    private fun disableNavigationBarContrastEnforcement() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    /**
     * Checks whether the app needs to request local network access permission.
     *
     * @return True if running on SDK 37+ and `ACCESS_LOCAL_NETWORK` is not yet granted.
     */
    private fun needsNearbyDevicesPermission(): Boolean =
        (Build.VERSION.SDK_INT >= Constants.API_LEVEL_LOCAL_NETWORK_PERMISSION) &&
            (
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.ACCESS_LOCAL_NETWORK
                ) != PackageManager.PERMISSION_GRANTED
                )

    /**
     * Checks whether the app needs to request the POST_NOTIFICATIONS permission.
     *
     * @return True if running on Android 13+ and permission is not yet granted.
     */
    private fun needsNotificationPermission(): Boolean = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) &&
        (
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
            )

    /** Notification deep-link constants and window configuration defaults for [MainActivity]. */
    companion object {
        private const val TAG = "MainActivity"
        private const val STATE_PENDING_NOTIFICATION_TARGET = "state_pending_notification_target"

        /** Dark scrim applied on API 24-25 where light navigation bar icons are unsupported. */
        private val LIGHT_NAV_BAR_DARK_SCRIM = Color.argb(0x80, 0x1B, 0x1B, 0x1B)

        /** Intent extra key specifying the destination to open when launched from a notification. */
        const val EXTRA_NOTIFICATION_TARGET = "com.vsulimov.resonance.extra.NOTIFICATION_TARGET"

        /** Notification target value opening the Offline & Downloads screen. */
        const val NOTIFICATION_TARGET_DOWNLOADS = "downloads"

        /** Notification target value returning to Home and expanding the full-screen player. */
        const val NOTIFICATION_TARGET_NOW_PLAYING = "now_playing"
    }
}

/**
 * Navigates to [route] only when [entry] is currently [Lifecycle.State.RESUMED] to prevent
 * duplicate back-stack pushes from rapid double-taps.
 */
private fun NavHostController.navigateIfResumed(
    entry: NavBackStackEntry,
    route: String,
    builder: NavOptionsBuilder.() -> Unit = {}
) {
    if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
        navigate(route) {
            launchSingleTop = true
            builder()
        }
    }
}

/**
 * Navigates to [route] only when [entry] is still the active current back-stack entry and has not
 * been destroyed. Unlike [navigateIfResumed], this permits navigation triggered from system
 * activity-result callbacks (such as runtime permission dialogs) delivered while the host activity
 * is in [Lifecycle.State.STARTED] prior to [Lifecycle.State.RESUMED].
 */
private fun NavHostController.navigateIfCurrent(
    entry: NavBackStackEntry,
    route: String,
    builder: NavOptionsBuilder.() -> Unit = {}
) {
    if ((currentBackStackEntry?.id == entry.id) &&
        entry.lifecycle.currentState.isAtLeast(Lifecycle.State.CREATED)
    ) {
        navigate(route) {
            launchSingleTop = true
            builder()
        }
    }
}

/**
 * Pops the back stack only when [entry] is currently [Lifecycle.State.RESUMED] and a previous
 * destination exists, preventing rapid double-taps from emptying the root navigation graph.
 */
private fun NavHostController.popBackIfResumed(entry: NavBackStackEntry) {
    if (entry.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && previousBackStackEntry != null) {
        popBackStack()
    }
}
