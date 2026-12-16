package com.example

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.model.ThemeMode
import com.example.ui.components.ConsoleLogInspectorDialog
import com.example.ui.components.CookieManagerDialog
import com.example.ui.components.DownloadConfigSheet
import com.example.ui.screens.CaptureScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.HorizonTheme
import com.example.ui.viewmodel.FluxDropViewModel
import com.example.util.MediaStorePublisher

object FluxRoutes {
    const val CAPTURE = "capture"
    const val LIBRARY = "library"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
}

private data class NavTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val AppTabs = listOf(
    NavTab(
        route = FluxRoutes.CAPTURE,
        labelRes = R.string.nav_capture,
        selectedIcon = Icons.Rounded.DownloadForOffline,
        unselectedIcon = Icons.Outlined.DownloadForOffline
    ),
    NavTab(
        route = FluxRoutes.LIBRARY,
        labelRes = R.string.nav_library,
        selectedIcon = Icons.Rounded.VideoLibrary,
        unselectedIcon = Icons.Outlined.VideoLibrary
    ),
    NavTab(
        route = FluxRoutes.HISTORY,
        labelRes = R.string.nav_history,
        selectedIcon = Icons.Rounded.History,
        unselectedIcon = Icons.Outlined.History
    ),
    NavTab(
        route = FluxRoutes.SETTINGS,
        labelRes = R.string.nav_studio,
        selectedIcon = Icons.Rounded.Settings,
        unselectedIcon = Icons.Outlined.Settings
    )
)

class MainActivity : ComponentActivity() {

    private val viewModel: FluxDropViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        if (savedInstanceState == null) {
            processShareIntent(intent)
        }

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val isDark = when (uiState.settings.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.Transparent.toArgb())
                    } else {
                        SystemBarStyle.light(
                            Color.Transparent.toArgb(),
                            Color.Transparent.toArgb()
                        )
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.Transparent.toArgb())
                    } else {
                        SystemBarStyle.light(
                            Color.Transparent.toArgb(),
                            Color.Transparent.toArgb()
                        )
                    }
                )
                onDispose {}
            }

            HorizonTheme(
                themeMode = uiState.settings.themeMode,
                dynamicColor = uiState.settings.dynamicColor
            ) {
                FluxDropAppShell(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        processShareIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            readClipboardIntoViewModel()
        }
    }

    private fun readClipboardIntoViewModel() {
        runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            val primary = cm.primaryClip ?: return
            if (primary.itemCount > 0) {
                val text = primary.getItemAt(0).coerceToText(this)?.toString()
                viewModel.onClipboardDetected(text)
            }
        }
    }

    private fun processShareIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            if (!sharedText.isNullOrBlank()) {
                viewModel.handleIncomingSharedText(sharedText)
                // Clear intent extra so rotation/relaunch won't re-trigger
                intent.removeExtra(Intent.EXTRA_TEXT)
            }
        }
    }
}

@Composable
private fun FluxDropAppShell(viewModel: FluxDropViewModel) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            if (!granted) {
                viewModel.setNotificationsEnabled(false)
            }
        }
    )

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    // Request POST_NOTIFICATIONS politely on Android 13+ when user starts their first active download
    LaunchedEffect(uiState.activeDownloads.isNotEmpty(), uiState.settings.notificationsEnabled) {
        if (uiState.activeDownloads.isNotEmpty() &&
            uiState.settings.notificationsEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val activeCount = uiState.activeDownloads.size
    val focusManager = LocalFocusManager.current

    // Prevent stale FloatingActionMode text-selection toolbars across modal windows
    LaunchedEffect(uiState.sheetState, uiState.showCookieManager, uiState.detailLogRecord) {
        if (uiState.sheetState !is com.example.ui.viewmodel.InspectSheetState.Hidden ||
            uiState.showCookieManager ||
            uiState.detailLogRecord != null
        ) {
            focusManager.clearFocus(force = true)
        }
    }

    fun navigateToTab(route: String) {
        focusManager.clearFocus(force = true)
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail) {
                    Column {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            tonalElevation = 0.dp
                        ) {
                            AppTabs.forEach { tab ->
                                val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                                val label = stringResource(tab.labelRes)
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateToTab(tab.route) },
                                    icon = {
                                        NavTabIcon(
                                            tab = tab,
                                            selected = selected,
                                            badgeCount = if (tab.route == FluxRoutes.LIBRARY) activeCount else 0
                                        )
                                    },
                                    label = { Text(label) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = MaterialTheme.colorScheme.primary,
                                        selectedTextColor = MaterialTheme.colorScheme.primary,
                                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    modifier = Modifier.testTag("nav_tab_${tab.route}")
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        AppTabs.forEach { tab ->
                            val selected = currentDestination?.hierarchy?.any { it.route == tab.route } == true
                            val label = stringResource(tab.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToTab(tab.route) },
                                icon = {
                                    NavTabIcon(
                                        tab = tab,
                                        selected = selected,
                                        badgeCount = if (tab.route == FluxRoutes.LIBRARY) activeCount else 0
                                    )
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("nav_rail_${tab.route}")
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    NavHost(
                        navController = navController,
                        startDestination = FluxRoutes.CAPTURE
                    ) {
                        composable(FluxRoutes.CAPTURE) {
                            CaptureScreen(
                                uiState = uiState,
                                onUrlChange = viewModel::onUrlInputChange,
                                onInspectClick = viewModel::inspectCurrentInput,
                                onQuickDownloadClick = { viewModel.startQuickDownload() },
                                onUseClipboardClick = viewModel::applyClipboardUrlAndInspect,
                                onModeChange = viewModel::setDefaultMode,
                                onVideoQualityChange = viewModel::setDefaultVideoQuality,
                                onVideoContainerChange = viewModel::setDefaultContainer,
                                onAudioFormatChange = viewModel::setDefaultAudioFormat,
                                onOpenCookieManager = { platform -> viewModel.openCookieManager(platform) },
                                onCancelDownload = viewModel::cancelDownload,
                                onRetryEngineInit = viewModel::retryEngineInit,
                                onSyncInstagramProfile = viewModel::startInstagramProfileSync,
                                onDownloadWholePlaylist = { viewModel.startWholePlaylistDownload() },
                                onDismissUpdateBanner = viewModel::dismissUpdateBanner,
                                onOpenEngineSettings = { navigateToTab(FluxRoutes.SETTINGS) },
                                onPlayRecord = { record ->
                                    val opened = MediaStorePublisher.openMedia(
                                        context = context,
                                        contentUri = record.mediaStoreUri,
                                        localPath = record.localPath,
                                        mimeType = record.mimeType
                                    )
                                    if (!opened) {
                                        viewModel.openLogInspector(record)
                                    }
                                },
                                onShareRecord = { record ->
                                    MediaStorePublisher.shareMedia(
                                        context = context,
                                        contentUri = record.mediaStoreUri,
                                        localPath = record.localPath,
                                        mimeType = record.mimeType,
                                        title = record.title
                                    )
                                },
                                onInspectLogs = viewModel::openLogInspector,
                                onRetryRecord = viewModel::retryRecord,
                                onDeleteRecord = viewModel::deleteRecord,
                                onOpenAllTransfers = { navigateToTab(FluxRoutes.LIBRARY) }
                            )
                        }

                        composable(FluxRoutes.LIBRARY) {
                            LibraryScreen(
                                uiState = uiState,
                                onSearchChange = viewModel::onSearchQueryChange,
                                onFilterChange = viewModel::onLibraryFilterChange,
                                onPlay = { record ->
                                    val opened = MediaStorePublisher.openMedia(
                                        context = context,
                                        contentUri = record.mediaStoreUri,
                                        localPath = record.localPath,
                                        mimeType = record.mimeType
                                    )
                                    if (!opened) {
                                        viewModel.openLogInspector(record)
                                    }
                                },
                                onShare = { record ->
                                    MediaStorePublisher.shareMedia(
                                        context = context,
                                        contentUri = record.mediaStoreUri,
                                        localPath = record.localPath,
                                        mimeType = record.mimeType,
                                        title = record.title
                                    )
                                },
                                onInspectLogs = viewModel::openLogInspector,
                                onRetry = viewModel::retryRecord,
                                onCancel = viewModel::cancelDownload,
                                onDelete = viewModel::deleteRecord,
                                onClearHistory = viewModel::clearFinishedHistory
                            )
                        }

                        composable(FluxRoutes.HISTORY) {
                            HistoryScreen(
                                items = uiState.syncedItems,
                                onOpenItem = { item ->
                                    MediaStorePublisher.openMedia(
                                        context = context,
                                        contentUri = item.contentUri,
                                        localPath = item.localPath,
                                        mimeType = item.mimeType
                                    )
                                },
                                onShareItem = { item ->
                                    MediaStorePublisher.shareMedia(
                                        context = context,
                                        contentUri = item.contentUri,
                                        localPath = item.localPath,
                                        mimeType = item.mimeType,
                                        title = item.itemTitle
                                    )
                                },
                                onDeleteItem = viewModel::deleteSyncedItem,
                                onResyncSource = { group, url ->
                                    viewModel.resyncSource(group, url)
                                    navigateToTab(FluxRoutes.CAPTURE)
                                },
                                onClearHistory = viewModel::clearSyncedHistory
                            )
                        }

                        composable(FluxRoutes.SETTINGS) {
                            SettingsScreen(
                                settings = uiState.settings,
                                cookieStatus = uiState.cookieStatus,
                                engineState = uiState.engineState,
                                onOpenCookieManager = { viewModel.openCookieManager() },
                                onUseCookiesChange = viewModel::setUseCookies,
                                onClearCookies = viewModel::clearAllCookies,
                                onVideoQualityChange = viewModel::setDefaultVideoQuality,
                                onContainerChange = viewModel::setDefaultContainer,
                                onAudioFormatChange = viewModel::setDefaultAudioFormat,
                                onAudioQualityChange = viewModel::setDefaultAudioQuality,
                                onEmbedThumbnailChange = viewModel::setEmbedThumbnail,
                                onEmbedMetadataChange = viewModel::setEmbedMetadata,
                                onEmbedSubtitlesChange = viewModel::setEmbedSubtitles,
                                onSponsorBlockChange = viewModel::setSponsorBlock,
                                onInstantShareChange = viewModel::setInstantShareDownload,
                                onNotificationsChange = { enabled ->
                                    viewModel.setNotificationsEnabled(enabled)
                                    if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.POST_NOTIFICATIONS
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (!granted) {
                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    }
                                },
                                onWifiOnlyChange = viewModel::setWifiOnlyDownloads,
                                onAutoCheckUpdatesChange = viewModel::setAutoCheckUpdatesOnLaunch,
                                onThemeModeChange = viewModel::setThemeMode,
                                onDynamicColorChange = viewModel::setDynamicColor,
                                upstreamYtDlpStatus = uiState.upstreamYtDlpStatus,
                                isCheckingUpstream = uiState.isCheckingUpstream,
                                onCheckUpstreamVersion = viewModel::checkUpstreamYtDlpVersion,
                                onYouTubeClientOverrideChange = viewModel::setYouTubeClientOverride,
                                onCustomExtractorArgsSave = viewModel::setCustomExtractorArgs,
                                onRetryEngineInit = viewModel::retryEngineInit
                            )
                        }
                    }
                }
            }
        }

        // Format, FFmpeg Merge, Audio & Custom Streams Bottom Sheet
        // Deferred while full-screen Cookie Sign-In is open so ModalBottomSheet never covers the WebView
        if (!uiState.showCookieManager) {
            DownloadConfigSheet(
                state = uiState.sheetState,
                onDismiss = viewModel::dismissInspectSheet,
                onRetryInspect = viewModel::inspectUrl,
                onOpenCookieManager = { platform -> viewModel.openCookieManager(platform) },
                onUpdateConfig = viewModel::updateSheetConfig,
                onStartDownload = viewModel::confirmSheetDownload
            )
        }

        // Full-Screen One-Time Cookie Sign-In & Import Manager
        if (uiState.showCookieManager) {
            CookieManagerDialog(
                cookieStatus = uiState.cookieStatus,
                initialPlatformHint = uiState.cookieManagerInitialPlatform,
                onDismiss = viewModel::closeCookieManager,
                onImportUri = viewModel::importCookiesFromUri,
                onSavePastedText = viewModel::savePastedCookies,
                onSyncWebView = viewModel::syncWebViewCookies,
                onClearCookies = viewModel::clearAllCookies
            )
        }

        // Pipeline & Console Log Inspector Dialog
        uiState.detailLogRecord?.let { record ->
            ConsoleLogInspectorDialog(
                record = record,
                onDismiss = viewModel::closeLogInspector
            )
        }
    }
}

@Composable
private fun NavTabIcon(
    tab: NavTab,
    selected: Boolean,
    badgeCount: Int
) {
    val icon = if (selected) tab.selectedIcon else tab.unselectedIcon
    val label = stringResource(tab.labelRes)
    if (badgeCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Text(badgeCount.toString())
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = label)
        }
    } else {
        Icon(imageVector = icon, contentDescription = label)
    }
}
