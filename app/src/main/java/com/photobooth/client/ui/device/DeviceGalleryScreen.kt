package com.photobooth.client.ui.device

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.photobooth.client.ui.common.EmptyStateView
import com.photobooth.client.ui.common.formatVideoDuration
import com.photobooth.client.worker.LocalPhotoCleanupManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DeviceGalleryScreen(
    viewModel: DeviceGalleryViewModel,
    onOpenDrawer: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showCleanupConfirmDialog by remember { mutableStateOf(false) }
    var cleanupSelectedOnly by remember { mutableStateOf(false) }

    BackHandler(enabled = state.selectedFolderId != null) {
        viewModel.selectFolder(null)
    }

    fun checkMediaGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VIDEO
                ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
                ) == PackageManager.PERMISSION_GRANTED
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_IMAGES
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_VIDEO
                ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    val permissionsToRequest = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_VIDEO)
                add(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(Manifest.permission.ACCESS_MEDIA_LOCATION)
            }
        }.toTypedArray()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.loadLocalPhotos(checkMediaGranted())
    }

    val deleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onDeleteConfirmationResult(result.resultCode == Activity.RESULT_OK)
    }

    LaunchedEffect(Unit) {
        viewModel.loadLocalPhotos(checkMediaGranted())
    }

    LaunchedEffect(state.pendingDeletePrompt) {
        state.pendingDeletePrompt?.let { prompt ->
            deleteLauncher.launch(IntentSenderRequest.Builder(prompt.intentSender).build())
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
                val selectedUploadedCount = state.allPhotos.count {
                    it.mediaStoreId in state.selectedIds && it.syncState == LocalSyncState.UPLOADED
                }
                TopAppBar(
                    title = { Text("${state.selectedIds.size} selected") },
                    navigationIcon = {
                        IconButton(onClick = viewModel::clearSelection) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear selection")
                        }
                    },
                    actions = {
                        if (selectedUploadedCount > 0) {
                            IconButton(onClick = {
                                cleanupSelectedOnly = true
                                showCleanupConfirmDialog = true
                            }) {
                                Icon(Icons.Filled.CleaningServices, contentDescription = "Clean up selected uploaded")
                            }
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = {
                        Text(state.selectedFolderName ?: "Device Gallery")
                    },
                    navigationIcon = {
                        if (state.selectedFolderId != null) {
                            IconButton(onClick = { viewModel.selectFolder(null) }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to folders")
                            }
                        } else {
                            IconButton(onClick = onOpenDrawer) {
                                Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                            }
                        }
                    },
                    actions = {
                        state.selectedFolderName?.let { folderName ->
                            val folderSyncEnabled = state.folders.firstOrNull {
                                it.bucketId == state.selectedFolderId
                            }?.syncEnabled ?: true
                            IconButton(
                                onClick = { viewModel.toggleFolderSync(folderName, !folderSyncEnabled) }
                            ) {
                                Icon(
                                    imageVector = if (folderSyncEnabled) {
                                        Icons.Filled.Sync
                                    } else {
                                        Icons.Filled.SyncDisabled
                                    },
                                    contentDescription = if (folderSyncEnabled) {
                                        "Exclude folder from sync"
                                    } else {
                                        "Include folder in sync"
                                    }
                                )
                            }
                        }
                        if (state.syncPaused || !state.isSyncRunning) {
                            IconButton(onClick = viewModel::resumeAndSyncNow) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = "Sync now")
                            }
                        } else {
                            IconButton(onClick = viewModel::pauseSync) {
                                Icon(Icons.Filled.Pause, contentDescription = "Pause sync")
                            }
                        }
                        IconButton(onClick = { viewModel.loadLocalPhotos(checkMediaGranted()) }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "Refresh local photos")
                        }
                    }
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (!state.hasMediaPermission) {
                EmptyStateView(
                    title = "Media permission required",
                    subtitle = "Grant photo library access to scan mobile folders, see upload status badges, and clean up uploaded copies.",
                    icon = Icons.Outlined.PhotoLibrary,
                    actionLabel = "Grant Access",
                    onAction = { permissionLauncher.launch(permissionsToRequest) }
                )
                return@Column
            }

            // Sync status + Cleanup summary card
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "${state.uploadedCount} uploaded • ${state.pendingCount} pending • ${state.failedCount} failed",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Sync: ${state.syncStatusLabel}" +
                            if (state.selectedFolderId == null && state.folders.isNotEmpty()) {
                                " • ${state.folders.size} folder(s)"
                            } else {
                                ""
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (state.isSyncRunning && !state.syncPaused) {
                            OutlinedButton(onClick = viewModel::pauseSync) {
                                Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Pause Sync")
                            }
                        } else {
                            Button(onClick = viewModel::resumeAndSyncNow) {
                                Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.syncPaused) "Resume Sync" else "Sync Now")
                            }
                        }
                        if (state.uploadedCount > 0) {
                            OutlinedButton(
                                onClick = {
                                    cleanupSelectedOnly = false
                                    showCleanupConfirmDialog = true
                                }
                            ) {
                                Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "Clean Up (${LocalPhotoCleanupManager.formatStorageSize(state.reclaimableBytes)})"
                                )
                            }
                        }
                    }
                }
            }

            // View Mode toggle (Folders vs All Photos arranged by folders) when at top level
            if (state.selectedFolderId == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DeviceGalleryViewMode.entries.forEach { mode ->
                        FilterChip(
                            selected = state.viewMode == mode,
                            onClick = { viewModel.setViewMode(mode) },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (mode == DeviceGalleryViewMode.FOLDERS) {
                                        Icons.Filled.Folder
                                    } else {
                                        Icons.Filled.PhotoLibrary
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                val suffix = if (mode == DeviceGalleryViewMode.FOLDERS) {
                                    " (${state.folders.size})"
                                } else {
                                    ""
                                }
                                Text("${mode.label}$suffix")
                            }
                        )
                    }
                }
            }

            // Status filter chips (shown inside a folder or in All Photos view)
            if (state.selectedFolderId != null || state.viewMode == DeviceGalleryViewMode.ALL_PHOTOS) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DeviceGalleryFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = state.filter == filter,
                            onClick = { viewModel.setFilter(filter) },
                            label = { Text(filter.label) }
                        )
                    }
                }
            }

            when {
                state.isLoading && state.allPhotos.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }

                state.viewMode == DeviceGalleryViewMode.FOLDERS && state.selectedFolderId == null -> {
                    if (state.folders.isEmpty()) {
                        EmptyStateView(
                            title = "No image folders found",
                            subtitle = "No photos were discovered in device MediaStore.",
                            icon = Icons.Outlined.Folder
                        )
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 160.dp),
                            contentPadding = PaddingValues(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(state.folders, key = { it.bucketId }) { folder ->
                                DeviceFolderCard(
                                    folder = folder,
                                    onToggleSync = { enabled ->
                                        viewModel.toggleFolderSync(folder.folderName, enabled)
                                    },
                                    onClick = { viewModel.selectFolder(folder.bucketId) }
                                )
                            }
                        }
                    }
                }

                state.visiblePhotos.isEmpty() -> {
                    EmptyStateView(
                        title = "No photos in this view",
                        subtitle = "No device photos match the selected filter.",
                        icon = Icons.Outlined.PhotoLibrary
                    )
                }

                else -> {
                    val selectionMode = state.selectedIds.isNotEmpty()
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 112.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (state.selectedFolderId == null) {
                            // In All Photos view, arrange items into sections grouped by folder
                            state.folderGroupedVisible.forEach { folderGroup ->
                                item(
                                    key = "folder_hdr_${folderGroup.bucketId}",
                                    span = { GridItemSpan(maxLineSpan) }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 8.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Folder,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "${folderGroup.folderName} (${folderGroup.totalCount})",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "${folderGroup.uploadedCount} uploaded",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                items(
                                    items = folderGroup.photos,
                                    key = { it.mediaStoreId }
                                ) { item ->
                                    val selected = item.mediaStoreId in state.selectedIds
                                    DevicePhotoTile(
                                        item = item,
                                        selected = selected,
                                        selectionMode = selectionMode,
                                        onClick = {
                                            if (selectionMode || item.syncState == LocalSyncState.UPLOADED) {
                                                viewModel.toggleSelection(item.mediaStoreId)
                                            }
                                        },
                                        onLongClick = { viewModel.toggleSelection(item.mediaStoreId) }
                                    )
                                }
                            }
                        } else {
                            items(
                                items = state.visiblePhotos,
                                key = { it.mediaStoreId }
                            ) { item ->
                                val selected = item.mediaStoreId in state.selectedIds
                                DevicePhotoTile(
                                    item = item,
                                    selected = selected,
                                    selectionMode = selectionMode,
                                    onClick = {
                                        if (selectionMode || item.syncState == LocalSyncState.UPLOADED) {
                                            viewModel.toggleSelection(item.mediaStoreId)
                                        }
                                    },
                                    onLongClick = { viewModel.toggleSelection(item.mediaStoreId) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCleanupConfirmDialog) {
        val activeFolderId = state.selectedFolderId
        val targetItems = when {
            cleanupSelectedOnly -> state.allPhotos.filter {
                it.mediaStoreId in state.selectedIds && it.syncState == LocalSyncState.UPLOADED
            }
            activeFolderId != null -> state.allPhotos.filter {
                it.bucketId == activeFolderId && it.syncState == LocalSyncState.UPLOADED
            }
            else -> state.allPhotos.filter { it.syncState == LocalSyncState.UPLOADED }
        }
        val bytesToFree = targetItems.sumOf { it.sizeBytes }

        AlertDialog(
            onDismissRequest = { showCleanupConfirmDialog = false },
            title = { Text("Clean up uploaded photos?") },
            text = {
                Text(
                    "Remove ${targetItems.size} already-uploaded photo(s) from your phone to free " +
                        "${LocalPhotoCleanupManager.formatStorageSize(bytesToFree)}? " +
                        "The copies on your Photobooth server will remain intact."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showCleanupConfirmDialog = false
                    viewModel.requestCleanUpUploaded(onlySelected = cleanupSelectedOnly)
                }) {
                    Text("Clean Up")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCleanupConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun DeviceFolderCard(
    folder: DeviceFolderGroup,
    onToggleSync: (Boolean) -> Unit,
    onClick: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(124.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            if (folder.coverUri != null) {
                AsyncImage(
                    model = folder.coverUri,
                    contentDescription = folder.folderName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Folder,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(40.dp)
                )
            }

            val allUploaded = folder.totalCount > 0 && folder.uploadedCount == folder.totalCount
            Surface(
                color = if (allUploaded) {
                    Color(0xFF16A34A).copy(alpha = 0.9f)
                } else {
                    Color.Black.copy(alpha = 0.65f)
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (allUploaded) Icons.Filled.CloudDone else Icons.Outlined.CloudUpload,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "${folder.uploadedCount}/${folder.totalCount}",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.folderName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${folder.totalCount} • ${LocalPhotoCleanupManager.formatStorageSize(folder.totalBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = { onToggleSync(!folder.syncEnabled) },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = if (folder.syncEnabled) Icons.Filled.Sync else Icons.Filled.SyncDisabled,
                    contentDescription = if (folder.syncEnabled) "Auto-sync enabled" else "Excluded from auto-sync",
                    tint = if (folder.syncEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DevicePhotoTile(
    item: DevicePhotoItem,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    val context = LocalContext.current
    val videoThumb by produceState<Bitmap?>(initialValue = null, item.contentUri, item.isVideo) {
        value = if (item.isVideo) {
            withContext(Dispatchers.IO) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        context.contentResolver.loadThumbnail(item.contentUri, Size(360, 360), null)
                    } else {
                        @Suppress("DEPRECATION")
                        MediaStore.Video.Thumbnails.getThumbnail(
                            context.contentResolver,
                            item.mediaStoreId,
                            MediaStore.Video.Thumbnails.MINI_KIND,
                            null
                        )
                    }
                }.getOrNull()
            }
        } else {
            null
        }
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(
                if (selected) {
                    Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape)
                } else {
                    Modifier
                }
            )
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
    ) {
        if (item.isVideo) {
            val bmp = videoThumb
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Videocam,
                        contentDescription = item.displayName,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }

            Surface(
                color = Color.Black.copy(alpha = 0.68f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(5.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = "Video",
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = formatVideoDuration(item.durationMs / 1000L),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
            }
        } else {
            AsyncImage(
                model = item.contentUri,
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        val (badgeColor, badgeIcon, badgeDesc) = when (item.syncState) {
            LocalSyncState.UPLOADED -> Triple(Color(0xFF16A34A), Icons.Filled.CloudDone, "Uploaded")
            LocalSyncState.PENDING -> Triple(Color(0xFFD97706), Icons.Outlined.CloudUpload, "Not uploaded")
            LocalSyncState.FAILED,
            LocalSyncState.SKIPPED_TOO_LARGE -> Triple(Color(0xFFDC2626), Icons.Filled.ErrorOutline, "Upload failed or skipped")
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(5.dp)
                .clip(CircleShape)
                .background(badgeColor.copy(alpha = 0.92f))
                .padding(4.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = badgeIcon,
                contentDescription = badgeDesc,
                tint = Color.White,
                modifier = Modifier.size(14.dp)
            )
        }

        if (selectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (selected) MaterialTheme.colorScheme.primary
                        else Color.Black.copy(alpha = 0.45f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "Selected",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
