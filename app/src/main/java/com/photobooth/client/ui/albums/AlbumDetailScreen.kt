package com.photobooth.client.ui.albums

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.photobooth.client.ui.common.EmptyStateView
import com.photobooth.client.ui.common.OnResumeEffect
import com.photobooth.client.ui.common.StaggeredPhotoTile
import com.photobooth.client.ui.memories.ReelFeatureController
import com.photobooth.client.ui.memories.ReelOverlayHost
import com.photobooth.client.ui.memories.ReelsHorizontalStrip
import com.photobooth.client.ui.memories.rememberSaveReelWithPermission
import okhttp3.OkHttpClient

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumDetailScreen(
    albumId: String,
    viewModel: AlbumsViewModel,
    okHttpClient: OkHttpClient,
    onBack: () -> Unit,
    onPhotoClick: (Int) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val reelState by viewModel.reelState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    val requestSaveReel = rememberSaveReelWithPermission(viewModel.reelController)

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 25)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.uploadPhotosToAlbum(albumId, uris)
        }
    }

    val legacyWritePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val title = state.selectedAlbum?.title ?: "Album"
            viewModel.downloadAlbum(albumId, title)
        }
    }

    OnResumeEffect(key = albumId) {
        viewModel.loadAlbumDetail(albumId)
    }

    LaunchedEffect(state.sharedUrlToCopy) {
        state.sharedUrlToCopy?.let { url ->
            clipboard.setText(AnnotatedString(url))
            viewModel.consumeSharedUrl()
        }
    }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.selectedAlbum?.title ?: "Album") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.openCreateAlbumReel(albumId) }) {
                        Icon(Icons.Filled.MovieCreation, contentDescription = "Create reel")
                    }
                    IconButton(onClick = { viewModel.loadAlbumDetail(albumId) }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh album")
                    }
                    IconButton(
                        onClick = {
                            val title = state.selectedAlbum?.title ?: "Album"
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                legacyWritePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                            } else {
                                viewModel.downloadAlbum(albumId, title)
                            }
                        },
                        enabled = state.albumPhotos.isNotEmpty()
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = "Download album")
                    }
                    IconButton(onClick = { viewModel.createAndCopyShareLink(albumId) }) {
                        Icon(Icons.Filled.Share, contentDescription = "Copy share link")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                }
            ) {
                if (state.isUploading) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.AddAPhoto, contentDescription = "Upload to album")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            state.downloadStatus?.let { dl ->
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text(
                            text = dl.statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        if (dl.isDownloading) {
                            Spacer(modifier = Modifier.height(6.dp))
                            if (dl.total > 0) {
                                LinearProgressIndicator(
                                    progress = { dl.completed.toFloat() / dl.total.toFloat() },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            }

            val albumReels = remember(reelState.reels, albumId) {
                ReelFeatureController.filterReelsForSource(reelState.reels, "album", albumId)
            }
            if (albumReels.isNotEmpty() || state.albumPhotos.isNotEmpty()) {
                ReelsHorizontalStrip(
                    headerTitle = "Album Reels",
                    reels = albumReels,
                    mediaUrlBuilder = viewModel.mediaUrlBuilder,
                    savingReelId = reelState.isSavingReelId,
                    sharingReelId = reelState.isSharingReelId,
                    onCreateReel = { viewModel.openCreateAlbumReel(albumId) },
                    onPlayReel = { viewModel.reelController.openPlayer(it) },
                    onSaveReel = requestSaveReel,
                    onShareReel = { viewModel.reelController.shareReel(it) },
                    onDeleteReel = { viewModel.reelController.deleteReel(it.id) }
                )
            }

            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    state.isLoading && state.albumPhotos.isEmpty() -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }

                    state.errorMessage != null && state.albumPhotos.isEmpty() -> {
                        EmptyStateView(
                            title = "Could not load album",
                            subtitle = state.errorMessage.orEmpty(),
                            actionLabel = "Retry",
                            onAction = { viewModel.loadAlbumDetail(albumId) }
                        )
                    }

                    state.albumPhotos.isEmpty() -> {
                        EmptyStateView(
                            title = "Album is empty",
                            subtitle = "Tap + to upload original-quality photos into this album.",
                            actionLabel = "Add Photos",
                            onAction = {
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            }
                        )
                    }

                    else -> {
                        LazyVerticalStaggeredGrid(
                            columns = StaggeredGridCells.Adaptive(minSize = 140.dp),
                            contentPadding = PaddingValues(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalItemSpacing = 8.dp,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(state.albumPhotos, key = { it.id }) { photo ->
                                StaggeredPhotoTile(
                                    photo = photo,
                                    thumbUrl = viewModel.mediaUrlBuilder.photoThumbUrl(photo.id),
                                    onClick = {
                                        val idx = viewModel.openPhotoInViewer(photo.id)
                                        onPhotoClick(idx)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    ReelOverlayHost(
        reelController = viewModel.reelController,
        okHttpClient = okHttpClient
    )
}
