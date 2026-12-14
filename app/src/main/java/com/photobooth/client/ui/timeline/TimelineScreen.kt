package com.photobooth.client.ui.timeline

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.photobooth.client.ui.common.EmptyStateView
import com.photobooth.client.ui.common.StaggeredPhotoTile
import com.photobooth.client.ui.common.TimelineZoomLevel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    viewModel: TimelineViewModel,
    onOpenDrawer: () -> Unit,
    onPhotoClick: (Int) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showSearchBar by remember { mutableStateOf(false) }
    var showMoveAlbumDialog by remember { mutableStateOf(false) }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 25)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.uploadPickedPhotos(uris)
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
            if (state.selectedIds.isNotEmpty()) {
                TopAppBar(
                    title = { Text("${state.selectedIds.size} selected") },
                    navigationIcon = {
                        IconButton(onClick = viewModel::clearSelection) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear selection")
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.batchFavorite(true) }) {
                            Icon(Icons.Filled.Favorite, contentDescription = "Favorite selected")
                        }
                        IconButton(onClick = { showMoveAlbumDialog = true }) {
                            Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = "Move to album")
                        }
                        IconButton(onClick = viewModel::batchTrash) {
                            Icon(Icons.Filled.Delete, contentDescription = "Move to trash")
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = { Text("Timeline") },
                    navigationIcon = {
                        IconButton(onClick = onOpenDrawer) {
                            Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                        }
                    },
                    actions = {
                        IconButton(onClick = viewModel::toggleFavoritesFilter) {
                            Icon(
                                imageVector = if (state.favoritesOnly) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                                contentDescription = "Filter favorites",
                                tint = if (state.favoritesOnly) MaterialTheme.colorScheme.error else LocalContentColor.current
                            )
                        }
                        IconButton(onClick = { showSearchBar = !showSearchBar }) {
                            Icon(Icons.Filled.Search, contentDescription = "Search")
                        }
                    }
                )
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    photoPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    )
                }
            ) {
                if (state.isUploading) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Filled.AddAPhoto, contentDescription = "Upload photos")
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
            if (showSearchBar) {
                OutlinedTextField(
                    value = state.searchQuery,
                    onValueChange = viewModel::onSearchQueryChanged,
                    placeholder = { Text("Search tags, places, descriptions...") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (state.searchQuery.isNotEmpty()) {
                            IconButton(onClick = {
                                viewModel.onSearchQueryChanged("")
                                viewModel.applySearch()
                            }) {
                                Icon(Icons.Filled.Clear, contentDescription = "Clear")
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { viewModel.applySearch() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TimelineZoomLevel.entries.forEach { level ->
                    FilterChip(
                        selected = state.zoomLevel == level,
                        onClick = { viewModel.setZoomLevel(level) },
                        label = { Text(level.label) }
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = "Pinch to zoom",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = { viewModel.loadTimeline(isRefresh = true) },
                modifier = Modifier.fillMaxSize()
            ) {
                when {
                    state.isLoading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }

                    state.errorMessage != null && state.photos.isEmpty() -> {
                        EmptyStateView(
                            title = "Could not load photos",
                            subtitle = state.errorMessage.orEmpty(),
                            actionLabel = "Retry",
                            onAction = { viewModel.loadTimeline(isRefresh = true) }
                        )
                    }

                    state.photos.isEmpty() -> {
                        EmptyStateView(
                            title = "No photos yet",
                            subtitle = "Tap + to upload original-quality photos or enable Camera Roll Auto-Backup in Settings.",
                            actionLabel = "Pick Photos",
                            onAction = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                                )
                            }
                        )
                    }

                    else -> {
                        val selectionMode = state.selectedIds.isNotEmpty()
                        val haptics = LocalHapticFeedback.current
                        LazyVerticalStaggeredGrid(
                            columns = StaggeredGridCells.Adaptive(minSize = state.zoomLevel.tileMinSizeDp.dp),
                            contentPadding = PaddingValues(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalItemSpacing = 8.dp,
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(Unit) {
                                    awaitEachGesture {
                                        awaitFirstDown(requireUnconsumed = false)
                                        var zoomAccum = 1f
                                        var didStepInGesture = false
                                        do {
                                            val event = awaitPointerEvent()
                                            val pressedCount = event.changes.count { it.pressed }
                                            if (pressedCount >= 2) {
                                                val zoomFactor = event.calculateZoom()
                                                if (zoomFactor != 1f) {
                                                    zoomAccum *= zoomFactor
                                                    event.changes.forEach { ch ->
                                                        if (ch.positionChanged()) ch.consume()
                                                    }
                                                    if (!didStepInGesture && zoomAccum > 1.28f) {
                                                        didStepInGesture = true
                                                        viewModel.zoomIn()
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    } else if (!didStepInGesture && zoomAccum < 0.78f) {
                                                        didStepInGesture = true
                                                        viewModel.zoomOut()
                                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    }
                                                }
                                            }
                                        } while (event.changes.any { it.pressed })
                                    }
                                }
                        ) {
                            state.groups.forEach { group ->
                                item(
                                    key = "header_${state.zoomLevel.name}_${group.dateLabel}",
                                    span = StaggeredGridItemSpan.FullLine
                                ) {
                                    val headerText = if (state.zoomLevel == TimelineZoomLevel.DAY) {
                                        group.dateLabel
                                    } else {
                                        "${group.dateLabel} (${group.photos.size})"
                                    }
                                    Text(
                                        text = headerText,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                                    )
                                }
                                items(
                                    items = group.photos,
                                    key = { it.id }
                                ) { photo ->
                                    val isSelected = photo.id in state.selectedIds
                                    StaggeredPhotoTile(
                                        photo = photo,
                                        thumbUrl = viewModel.mediaUrlBuilder.photoThumbUrl(photo.id),
                                        selected = isSelected,
                                        selectionMode = selectionMode,
                                        isUploadedFromDevice = photo.id in state.uploadedRemoteIds,
                                        onClick = {
                                            if (selectionMode) {
                                                viewModel.toggleSelection(photo.id)
                                            } else {
                                                val idx = viewModel.openPhotoInViewer(photo.id)
                                                onPhotoClick(idx)
                                            }
                                        },
                                        onLongClick = { viewModel.toggleSelection(photo.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMoveAlbumDialog) {
        AlertDialog(
            onDismissRequest = { showMoveAlbumDialog = false },
            title = { Text("Move to Album") },
            text = {
                Column {
                    state.albums.forEach { album ->
                        TextButton(
                            onClick = {
                                showMoveAlbumDialog = false
                                viewModel.batchMoveToAlbum(album.id)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(album.title, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMoveAlbumDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
