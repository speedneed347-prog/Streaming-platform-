package com.example.feature.navigation

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.CastConnected
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.domain.model.DestinationType
import com.example.domain.model.LoopMode
import com.example.feature.common.LoopCastViewModel
import com.example.feature.customrtmp.CustomRtmpConfigScreen
import com.example.feature.dashboard.LiveDashboardScreen
import com.example.feature.destinations.DestinationsScreen
import com.example.feature.facebook.FacebookConfigScreen
import com.example.feature.history.HistoryScreen
import com.example.feature.home.HomeScreen
import com.example.feature.library.LibraryScreen
import com.example.feature.player.PlayerPreviewScreen
import com.example.feature.playlist.PlaylistScreen
import com.example.feature.settings.AppSettingsScreen
import com.example.feature.settings.EncoderSettingsScreen
import com.example.feature.youtube.YouTubeConfigScreen
import com.example.ui.theme.BroadcastCrimson
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.TextSecondary

private data class TopLevelTab(
    val route: LoopCastRoute,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val topLevelTabs = listOf(
    TopLevelTab(LoopCastRoute.Home, "Studio", Icons.Filled.Home, Icons.Outlined.Home, "nav_home"),
    TopLevelTab(LoopCastRoute.Library, "Media", Icons.Filled.VideoLibrary, Icons.Outlined.VideoLibrary, "nav_library"),
    TopLevelTab(LoopCastRoute.Destinations, "Outputs", Icons.Filled.CastConnected, Icons.Outlined.CastConnected, "nav_destinations"),
    TopLevelTab(LoopCastRoute.LiveDashboard, "Monitor", Icons.Filled.MonitorHeart, Icons.Outlined.MonitorHeart, "nav_monitor")
)

@Composable
fun LoopCastAppScaffold(
    viewModel: LoopCastViewModel,
    modifier: Modifier = Modifier
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination

    val videos by viewModel.videos.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val destinations by viewModel.destinations.collectAsStateWithLifecycle()
    val runtimes by viewModel.destinationRuntimes.collectAsStateWithLifecycle()
    val history by viewModel.historySessions.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val activeQueue by viewModel.activeQueueSources.collectAsStateWithLifecycle()
    val health by viewModel.engineHealth.collectAsStateWithLifecycle()
    val importStatus by viewModel.importStatus.collectAsStateWithLifecycle()
    val testState by viewModel.connectionTestState.collectAsStateWithLifecycle()

    val showTopLevelNav = currentDest?.let { dest ->
        dest.hasRoute<LoopCastRoute.Home>() ||
            dest.hasRoute<LoopCastRoute.Library>() ||
            dest.hasRoute<LoopCastRoute.Destinations>() ||
            dest.hasRoute<LoopCastRoute.LiveDashboard>()
    } ?: true

    fun navigateTopLevel(route: LoopCastRoute) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = StudioBackground,
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (showTopLevelNav && !useNavRail) {
                    NavigationBar(containerColor = StudioSurface) {
                        topLevelTabs.forEach { tab ->
                            val selected = currentDest?.hasRoute(tab.route::class) == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopLevel(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                        tint = if (selected) {
                                            if (tab.route == LoopCastRoute.LiveDashboard && health.activeDestinationCount > 0) BroadcastCrimson else ElectricCyan
                                        } else TextSecondary
                                    )
                                },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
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
                if (showTopLevelNav && useNavRail) {
                    NavigationRail(containerColor = StudioSurface) {
                        topLevelTabs.forEach { tab ->
                            val selected = currentDest?.hasRoute(tab.route::class) == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTopLevel(tab.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = LoopCastRoute.Home,
                    modifier = Modifier.weight(1f)
                ) {
                    composable<LoopCastRoute.Home> {
                        HomeScreen(
                            health = health,
                            preferences = preferences,
                            activeQueue = activeQueue,
                            runtimes = runtimes,
                            onLoopModeChange = viewModel::setLoopMode,
                            onStartAllEnabled = viewModel::startAllEnabled,
                            onStopAll = viewModel::stopAll,
                            onStartDestination = viewModel::startDestination,
                            onStopDestination = viewModel::stopDestination,
                            onOpenLibrary = { navigateTopLevel(LoopCastRoute.Library) },
                            onOpenPlaylists = { navController.navigate(LoopCastRoute.Playlists) },
                            onOpenPreview = { navController.navigate(LoopCastRoute.Preview()) },
                            onOpenDestinations = { navigateTopLevel(LoopCastRoute.Destinations) },
                            onOpenDashboard = { navigateTopLevel(LoopCastRoute.LiveDashboard) },
                            onOpenEncoderSettings = { navController.navigate(LoopCastRoute.EncoderSettings) },
                            onOpenHistory = { navController.navigate(LoopCastRoute.History) },
                            onOpenAppSettings = { navController.navigate(LoopCastRoute.AppSettings) }
                        )
                    }

                    composable<LoopCastRoute.Library> {
                        LibraryScreen(
                            videos = videos,
                            playlists = playlists,
                            activeSingleVideoId = preferences.activeSingleVideoId,
                            importStatus = importStatus,
                            onImportLocalVideos = viewModel::importLocalVideos,
                            onImportRemoteUrl = viewModel::importRemoteVideoUrl,
                            onClearImportStatus = viewModel::clearImportStatus,
                            onSelectForSingleLoop = viewModel::selectSingleVideoForLoop,
                            onPreviewVideo = { vidId ->
                                navController.navigate(LoopCastRoute.Preview(vidId))
                            },
                            onAddToPlaylist = viewModel::addVideoToPlaylist,
                            onDeleteVideo = viewModel::deleteVideo,
                            onOpenPlaylists = { navController.navigate(LoopCastRoute.Playlists) }
                        )
                    }

                    composable<LoopCastRoute.Playlists> {
                        PlaylistScreen(
                            playlists = playlists,
                            libraryVideos = videos,
                            activePlaylistId = preferences.activePlaylistId,
                            onBack = { navController.popBackStack() },
                            onCreatePlaylist = { name -> viewModel.createPlaylist(name) },
                            onDeletePlaylist = viewModel::deletePlaylist,
                            onSelectPlaylistForLoop = viewModel::selectPlaylistForLoop,
                            onAddVideoToPlaylist = viewModel::addVideoToPlaylist,
                            onRemoveVideoFromPlaylist = viewModel::removeVideoFromPlaylist,
                            onMoveVideoInPlaylist = viewModel::movePlaylistItem
                        )
                    }

                    composable<LoopCastRoute.Preview> { entry ->
                        val route = entry.toRoute<LoopCastRoute.Preview>()
                        val previewSources = if (route.videoId != null) {
                            listOfNotNull(videos.firstOrNull { it.id == route.videoId })
                        } else {
                            activeQueue
                        }
                        PlayerPreviewScreen(
                            sources = previewSources,
                            loopMode = if (route.videoId != null) LoopMode.SINGLE_VIDEO else preferences.defaultLoopMode,
                            onLoopModeChange = viewModel::setLoopMode,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<LoopCastRoute.Destinations> {
                        DestinationsScreen(
                            runtimes = runtimes,
                            hasActiveMedia = activeQueue.isNotEmpty(),
                            onAddYouTube = {
                                viewModel.clearConnectionTestState()
                                navController.navigate(LoopCastRoute.YouTubeConfig(null))
                            },
                            onAddFacebook = {
                                viewModel.clearConnectionTestState()
                                navController.navigate(LoopCastRoute.FacebookConfig(null))
                            },
                            onAddCustomRtmp = {
                                viewModel.clearConnectionTestState()
                                navController.navigate(LoopCastRoute.CustomRtmpConfig(null))
                            },
                            onEditDestination = { type, id ->
                                viewModel.clearConnectionTestState()
                                when (type) {
                                    DestinationType.YOUTUBE_LIVE -> navController.navigate(LoopCastRoute.YouTubeConfig(id))
                                    DestinationType.FACEBOOK_LIVE -> navController.navigate(LoopCastRoute.FacebookConfig(id))
                                    DestinationType.CUSTOM_RTMP,
                                    DestinationType.CUSTOM_RTMPS -> navController.navigate(LoopCastRoute.CustomRtmpConfig(id))
                                }
                            },
                            onToggleEnabled = viewModel::setDestinationEnabled,
                            onStartDestination = viewModel::startDestination,
                            onStopDestination = viewModel::stopDestination,
                            onReconnectDestination = viewModel::reconnectDestination,
                            onDeleteDestination = viewModel::deleteDestination
                        )
                    }

                    composable<LoopCastRoute.YouTubeConfig> { entry ->
                        val route = entry.toRoute<LoopCastRoute.YouTubeConfig>()
                        val existing = route.destinationId?.let { id -> destinations.firstOrNull { it.id == id } }
                        YouTubeConfigScreen(
                            existingDestination = existing,
                            defaultProfile = preferences.defaultEncodingProfile,
                            testState = testState,
                            validateConfig = viewModel::validateDestinationConfig,
                            onTestConnection = viewModel::testDestinationConnection,
                            onSave = { id, type, name, url, key, prof, en ->
                                viewModel.saveDestination(id, type, name, url, key, prof, en)
                                navController.popBackStack()
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<LoopCastRoute.FacebookConfig> { entry ->
                        val route = entry.toRoute<LoopCastRoute.FacebookConfig>()
                        val existing = route.destinationId?.let { id -> destinations.firstOrNull { it.id == id } }
                        FacebookConfigScreen(
                            existingDestination = existing,
                            defaultProfile = preferences.defaultEncodingProfile,
                            testState = testState,
                            validateConfig = viewModel::validateDestinationConfig,
                            onTestConnection = viewModel::testDestinationConnection,
                            onSave = { id, type, name, url, key, prof, en ->
                                viewModel.saveDestination(id, type, name, url, key, prof, en)
                                navController.popBackStack()
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<LoopCastRoute.CustomRtmpConfig> { entry ->
                        val route = entry.toRoute<LoopCastRoute.CustomRtmpConfig>()
                        val existing = route.destinationId?.let { id -> destinations.firstOrNull { it.id == id } }
                        CustomRtmpConfigScreen(
                            existingDestination = existing,
                            defaultProfile = preferences.defaultEncodingProfile,
                            testState = testState,
                            validateConfig = viewModel::validateDestinationConfig,
                            onTestConnection = viewModel::testDestinationConnection,
                            onSave = { id, type, name, url, key, prof, en ->
                                viewModel.saveDestination(id, type, name, url, key, prof, en)
                                navController.popBackStack()
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<LoopCastRoute.LiveDashboard> {
                        LiveDashboardScreen(
                            health = health,
                            activeQueue = activeQueue,
                            runtimes = runtimes,
                            onStartDestination = viewModel::startDestination,
                            onStopDestination = viewModel::stopDestination,
                            onReconnectDestination = viewModel::reconnectDestination,
                            onStopAll = viewModel::stopAll,
                            onOpenEncoderSettings = { navController.navigate(LoopCastRoute.EncoderSettings) },
                            onOpenHistory = { navController.navigate(LoopCastRoute.History) }
                        )
                    }

                    composable<LoopCastRoute.EncoderSettings> {
                        EncoderSettingsScreen(
                            currentProfile = preferences.defaultEncodingProfile,
                            onSaveProfile = viewModel::updateDefaultEncodingProfile,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<LoopCastRoute.History> {
                        HistoryScreen(
                            sessions = history,
                            onClearHistory = viewModel::clearStreamingHistory,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<LoopCastRoute.AppSettings> {
                        AppSettingsScreen(
                            preferences = preferences,
                            onAutoReconnectChange = viewModel::updateAutoReconnect,
                            onThermalProtectionChange = viewModel::updateThermalProtection,
                            onBatteryThresholdChange = viewModel::updateBatteryWarningThreshold,
                            onOpenEncoderSettings = { navController.navigate(LoopCastRoute.EncoderSettings) },
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
