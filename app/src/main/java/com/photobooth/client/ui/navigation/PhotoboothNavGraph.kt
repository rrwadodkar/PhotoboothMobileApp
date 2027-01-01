package com.photobooth.client.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.photobooth.client.data.local.AuthEvent
import com.photobooth.client.data.local.TokenStore
import com.photobooth.client.ui.albums.AlbumDetailScreen
import com.photobooth.client.ui.albums.AlbumsScreen
import com.photobooth.client.ui.albums.AlbumsViewModel
import com.photobooth.client.ui.auth.AuthViewModel
import com.photobooth.client.ui.auth.LoginScreen
import com.photobooth.client.ui.auth.RegisterScreen
import com.photobooth.client.ui.device.DeviceGalleryScreen
import com.photobooth.client.ui.device.DeviceGalleryViewModel
import com.photobooth.client.ui.favorites.FavoritesScreen
import com.photobooth.client.ui.favorites.SpamScreen
import com.photobooth.client.ui.favorites.TrashFavoritesViewModel
import com.photobooth.client.ui.favorites.TrashScreen
import com.photobooth.client.ui.memories.MemoriesScreen
import com.photobooth.client.ui.memories.MemoriesViewModel
import com.photobooth.client.ui.people.*
import com.photobooth.client.ui.settings.SettingsScreen
import com.photobooth.client.ui.settings.SettingsViewModel
import com.photobooth.client.ui.tags.TagsPlacesScreen
import com.photobooth.client.ui.tags.TagsPlacesViewModel
import com.photobooth.client.ui.timeline.TimelineScreen
import com.photobooth.client.ui.timeline.TimelineViewModel
import com.photobooth.client.ui.tools.AutoOrganizeScreen
import com.photobooth.client.ui.tools.DuplicatesScreen
import com.photobooth.client.ui.tools.LibraryToolsViewModel
import com.photobooth.client.ui.tools.TripsScreen
import com.photobooth.client.ui.usb.UsbTransferScreen
import com.photobooth.client.ui.usb.UsbTransferViewModel
import com.photobooth.client.ui.viewer.PhotoViewerScreen
import com.photobooth.client.ui.viewer.PhotoViewerViewModel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

object Routes {
    const val LOGIN = "login"
    const val REGISTER = "register"
    const val TIMELINE = "timeline"
    const val DEVICE_GALLERY = "device_gallery"
    const val ALBUMS = "albums"
    const val ALBUM_DETAIL = "album/{albumId}"
    const val PEOPLE = "people"
    const val PERSON_DETAIL = "person/{personId}"
    const val FAMILY_DETAIL = "family/{familyId}"
    const val FAMILY_GROUP_DETAIL = "family_group/{groupId}"
    const val MEMORIES = "memories"
    const val TAGS_PLACES = "tags_places"
    const val FAVORITES = "favorites"
    const val SPAM = "spam"
    const val TRIPS = "trips"
    const val DUPLICATES = "duplicates"
    const val ORGANIZE = "organize"
    const val TRASH = "trash"
    const val SETTINGS = "settings"
    const val USB_TRANSFER = "usb_transfer"
    const val PHOTO_VIEWER = "viewer/{index}"

    fun albumDetail(albumId: String) = "album/$albumId"
    fun personDetail(personId: String) = "person/$personId"
    fun familyDetail(familyId: String) = "family/$familyId"
    fun familyGroupDetail(groupId: String) = "family_group/$groupId"
    fun photoViewer(index: Int) = "viewer/$index"
}

private data class NavDestItem(
    val route: String,
    val label: String,
    val icon: ImageVector
)

private val bottomNavItems = listOf(
    NavDestItem(Routes.ALBUMS, "Albums", Icons.Filled.PhotoAlbum),
    NavDestItem(Routes.TIMELINE, "Timeline", Icons.Filled.PhotoLibrary),
    NavDestItem(Routes.PEOPLE, "People", Icons.Filled.People),
    NavDestItem(Routes.MEMORIES, "Memories", Icons.Filled.MovieCreation)
)

private val drawerItems = listOf(
    NavDestItem(Routes.ALBUMS, "Albums", Icons.Filled.PhotoAlbum),
    NavDestItem(Routes.TIMELINE, "Timeline", Icons.Filled.PhotoLibrary),
    NavDestItem(Routes.DEVICE_GALLERY, "Device Gallery", Icons.Filled.PhoneAndroid),
    NavDestItem(Routes.USB_TRANSFER, "USB Transfer", Icons.Filled.Usb),
    NavDestItem(Routes.PEOPLE, "People & Families", Icons.Filled.People),
    NavDestItem(Routes.MEMORIES, "Memories", Icons.Filled.MovieCreation),
    NavDestItem(Routes.TAGS_PLACES, "Tags & Places", Icons.AutoMirrored.Filled.Label),
    NavDestItem(Routes.FAVORITES, "Favorites", Icons.Filled.Favorite),
    NavDestItem(Routes.TRIPS, "Trips", Icons.Filled.Luggage),
    NavDestItem(Routes.SPAM, "Spam", Icons.Filled.Report),
    NavDestItem(Routes.TRASH, "Trash", Icons.Filled.Delete),
    NavDestItem(Routes.SETTINGS, "Settings", Icons.Filled.Settings)
)

@Composable
fun PhotoboothNavGraph(
    tokenStore: TokenStore,
    okHttpClient: OkHttpClient
) {
    val navController = rememberNavController()
    val isLoggedIn by tokenStore.isLoggedIn.collectAsStateWithLifecycle()
    val username by tokenStore.username.collectAsStateWithLifecycle()
    val serverUrl by tokenStore.serverBaseUrl.collectAsStateWithLifecycle()

    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val showChrome = currentRoute in setOf(
        Routes.TIMELINE,
        Routes.DEVICE_GALLERY,
        Routes.ALBUMS,
        Routes.PEOPLE,
        Routes.MEMORIES,
        Routes.TAGS_PLACES,
        Routes.FAVORITES,
        Routes.SPAM,
        Routes.TRASH,
        Routes.SETTINGS
    )

    // Listen for 401 Unauthorized events from AuthInterceptor and bounce cleanly to Login
    LaunchedEffect(Unit) {
        tokenStore.authEvents.collect { event ->
            if (event is AuthEvent.Unauthorized) {
                navController.navigate(Routes.LOGIN) {
                    popUpTo(0) { inclusive = true }
                    launchSingleTop = true
                }
            }
        }
    }

    val startDestination = remember {
        if (isLoggedIn) Routes.ALBUMS else Routes.LOGIN
    }

    fun navigateTopLevel(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val openDrawer: () -> Unit = {
        scope.launch { drawerState.open() }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = showChrome,
        drawerContent = {
            ModalDrawerSheet {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "Photobooth",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
                Text(
                    text = username?.let { "$it • $serverUrl" } ?: serverUrl,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))
                drawerItems.forEach { item ->
                    val selected = navBackStackEntry?.destination?.hierarchy?.any {
                        it.route == item.route
                    } == true
                    NavigationDrawerItem(
                        label = { Text(item.label) },
                        selected = selected,
                        onClick = {
                            scope.launch { drawerState.close() }
                            navigateTopLevel(item.route)
                        },
                        icon = { Icon(item.icon, contentDescription = null) },
                        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding)
                    )
                }
            }
        }
    ) {
        Scaffold(
            bottomBar = {
                if (showChrome) {
                    NavigationBar {
                        bottomNavItems.forEach { item ->
                            val selected = navBackStackEntry?.destination?.hierarchy?.any {
                                it.route == item.route
                            } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopLevel(item.route) },
                                icon = { Icon(item.icon, contentDescription = item.label) },
                                label = { Text(item.label) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = innerPadding.calculateBottomPadding())
            ) {
                NavHost(
                    navController = navController,
                    startDestination = startDestination
                ) {
                    composable(Routes.LOGIN) {
                        val vm: AuthViewModel = hiltViewModel()
                        LoginScreen(
                            viewModel = vm,
                            onLoginSuccess = {
                                navController.navigate(Routes.ALBUMS) {
                                    popUpTo(0) { inclusive = true }
                                    launchSingleTop = true
                                }
                            },
                            onNavigateToRegister = {
                                navController.navigate(Routes.REGISTER)
                            }
                        )
                    }

                    composable(Routes.REGISTER) {
                        val vm: AuthViewModel = hiltViewModel()
                        RegisterScreen(
                            viewModel = vm,
                            onRegistered = { navController.popBackStack() },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(Routes.TIMELINE) {
                        val vm: TimelineViewModel = hiltViewModel()
                        TimelineScreen(
                            viewModel = vm,
                            onOpenDrawer = openDrawer,
                            onPhotoClick = { idx ->
                                navController.navigate(Routes.photoViewer(idx))
                            }
                        )
                    }

                    composable(Routes.DEVICE_GALLERY) {
                        val vm: DeviceGalleryViewModel = hiltViewModel()
                        DeviceGalleryScreen(
                            viewModel = vm,
                            onOpenDrawer = openDrawer
                        )
                    }

                    composable(Routes.ALBUMS) {
                        val vm: AlbumsViewModel = hiltViewModel()
                        AlbumsScreen(
                            viewModel = vm,
                            onOpenDrawer = openDrawer,
                            onOpenSpam = { navigateTopLevel(Routes.SPAM) },
                            onOpenTrips = { navController.navigate(Routes.TRIPS) },
                            onOpenDuplicates = { navController.navigate(Routes.DUPLICATES) },
                            onOpenOrganize = { navController.navigate(Routes.ORGANIZE) },
                            onOpenUsbTransfer = { navController.navigate(Routes.USB_TRANSFER) },
                            onAlbumClick = { albumId ->
                                navController.navigate(Routes.albumDetail(albumId))
                            }
                        )
                    }

                    composable(
                        route = Routes.ALBUM_DETAIL,
                        arguments = listOf(navArgument("albumId") { type = NavType.StringType })
                    ) { entry ->
                        val albumId = entry.arguments?.getString("albumId").orEmpty()
                        val vm: AlbumsViewModel = hiltViewModel()
                        AlbumDetailScreen(
                            albumId = albumId,
                            viewModel = vm,
                            okHttpClient = okHttpClient,
                            onBack = { navController.popBackStack() },
                            onPhotoClick = { idx ->
                                navController.navigate(Routes.photoViewer(idx))
                            }
                        )
                    }

                    composable(Routes.PEOPLE) {
                        val vm: PeopleViewModel = hiltViewModel()
                        PeopleScreen(
                            viewModel = vm,
                            onOpenDrawer = openDrawer,
                            onPersonClick = { personId ->
                                navController.navigate(Routes.personDetail(personId))
                            },
                            onFamilyClick = { familyId ->
                                navController.navigate(Routes.familyDetail(familyId))
                            },
                            onFamilyGroupClick = { groupId ->
                                navController.navigate(Routes.familyGroupDetail(groupId))
                            }
                        )
                    }

                    composable(
                        route = Routes.PERSON_DETAIL,
                        arguments = listOf(navArgument("personId") { type = NavType.StringType })
                    ) { entry ->
                        val personId = entry.arguments?.getString("personId").orEmpty()
                        val vm: PeopleViewModel = hiltViewModel()
                        PersonDetailScreen(
                            personId = personId,
                            viewModel = vm,
                            onBack = { navController.popBackStack() },
                            onPhotoClick = { idx ->
                                navController.navigate(Routes.photoViewer(idx))
                            }
                        )
                    }

                    composable(
                        route = Routes.FAMILY_DETAIL,
                        arguments = listOf(navArgument("familyId") { type = NavType.StringType })
                    ) { entry ->
                        val familyId = entry.arguments?.getString("familyId").orEmpty()
                        val vm: PeopleViewModel = hiltViewModel()
                        FamilyDetailScreen(
                            familyId = familyId,
                            viewModel = vm,
                            onBack = { navController.popBackStack() },
                            onPhotoClick = { idx ->
                                navController.navigate(Routes.photoViewer(idx))
                            }
                        )
                    }

                    composable(
                        route = Routes.FAMILY_GROUP_DETAIL,
                        arguments = listOf(navArgument("groupId") { type = NavType.StringType })
                    ) { entry ->
                        val groupId = entry.arguments?.getString("groupId").orEmpty()
                        val vm: PeopleViewModel = hiltViewModel()
                        FamilyGroupDetailScreen(
                            groupId = groupId,
                            viewModel = vm,
                            onBack = { navController.popBackStack() },
                            onPhotoClick = { idx ->
                                navController.navigate(Routes.photoViewer(idx))
                            }
                        )
                    }

                    composable(Routes.MEMORIES) {
                        val vm: MemoriesViewModel = hiltViewModel()
                        MemoriesScreen(
                            viewModel = vm,
                            okHttpClient = okHttpClient,
                            onOpenDrawer = openDrawer
                        )
                    }

                    composable(Routes.TAGS_PLACES) {
                        val vm: TagsPlacesViewModel = hiltViewModel()
                        TagsPlacesScreen(
                            viewModel = vm,
                            onOpenDrawer = openDrawer,
                            onPhotoClick = { idx ->
                                navController.navigate(Routes.photoViewer(idx))
                            }
                        )
                    }

                    composable(Routes.FAVORITES) {
                        val vm: TrashFavoritesViewModel = hiltViewModel()
                        FavoritesScreen(
                            viewModel = vm,
                            onOpenDrawer = openDrawer,
                            onPhotoClick = { idx ->
                                navController.navigate(Routes.photoViewer(idx))
                            }
                        )
                    }

                    composable(Routes.SPAM) {
                        val vm: TrashFavoritesViewModel = hiltViewModel()
                        SpamScreen(
                            viewModel = vm,
                            onOpenDrawer = openDrawer,
                            onPhotoClick = { idx ->
                                navController.navigate(Routes.photoViewer(idx))
                            }
                        )
                    }

                    composable(Routes.TRASH) {
                        val vm: TrashFavoritesViewModel = hiltViewModel()
                        TrashScreen(
                            viewModel = vm,
                            onOpenDrawer = openDrawer
                        )
                    }

                    composable(Routes.SETTINGS) {
                        val vm: SettingsViewModel = hiltViewModel()
                        SettingsScreen(
                            viewModel = vm,
                            onOpenDrawer = openDrawer,
                            onOpenDuplicates = { navController.navigate(Routes.DUPLICATES) },
                            onOpenOrganize = { navController.navigate(Routes.ORGANIZE) },
                            onOpenTrips = { navController.navigate(Routes.TRIPS) },
                            onOpenUsbTransfer = { navController.navigate(Routes.USB_TRANSFER) },
                            onSignedOut = {
                                navController.navigate(Routes.LOGIN) {
                                    popUpTo(0) { inclusive = true }
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable(Routes.DUPLICATES) {
                        val vm: LibraryToolsViewModel = hiltViewModel()
                        DuplicatesScreen(
                            viewModel = vm,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(Routes.ORGANIZE) {
                        val vm: LibraryToolsViewModel = hiltViewModel()
                        AutoOrganizeScreen(
                            viewModel = vm,
                            onBack = { navController.popBackStack() },
                            onOrganized = { navController.popBackStack() }
                        )
                    }

                    composable(Routes.TRIPS) {
                        val vm: LibraryToolsViewModel = hiltViewModel()
                        TripsScreen(
                            viewModel = vm,
                            okHttpClient = okHttpClient,
                            onBack = { navController.popBackStack() },
                            onOpenAlbum = { albumId ->
                                navController.navigate(Routes.albumDetail(albumId))
                            }
                        )
                    }

                    composable(Routes.USB_TRANSFER) {
                        val vm: UsbTransferViewModel = hiltViewModel()
                        UsbTransferScreen(
                            viewModel = vm,
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable(
                        route = Routes.PHOTO_VIEWER,
                        arguments = listOf(navArgument("index") { type = NavType.IntType })
                    ) { entry ->
                        val initialIndex = entry.arguments?.getInt("index") ?: 0
                        val vm: PhotoViewerViewModel = hiltViewModel()
                        PhotoViewerScreen(
                            initialIndex = initialIndex,
                            viewModel = vm,
                            okHttpClient = okHttpClient,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
