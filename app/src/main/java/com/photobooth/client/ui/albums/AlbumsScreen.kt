package com.photobooth.client.ui.albums

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.photobooth.client.data.api.dto.AlbumDto
import com.photobooth.client.ui.common.EmptyStateView
import com.photobooth.client.ui.common.OnResumeEffect

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumsScreen(
    viewModel: AlbumsViewModel,
    onOpenDrawer: () -> Unit,
    onOpenSpam: () -> Unit = {},
    onOpenTrips: () -> Unit = {},
    onOpenDuplicates: () -> Unit = {},
    onOpenOrganize: () -> Unit = {},
    onOpenUsbTransfer: () -> Unit = {},
    onAlbumClick: (String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current

    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<AlbumDto?>(null) }
    var deleteTarget by remember { mutableStateOf<AlbumDto?>(null) }
    var pendingDownloadAlbum by remember { mutableStateOf<AlbumDto?>(null) }

    OnResumeEffect {
        viewModel.loadAlbums()
    }

    val legacyWritePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val album = pendingDownloadAlbum
        pendingDownloadAlbum = null
        if (granted && album != null) {
            viewModel.downloadAlbum(album.id, album.title)
        }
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
                title = { Text("Albums") },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSpam) {
                        Icon(Icons.Filled.Report, contentDescription = "Spam filter")
                    }
                    IconButton(onClick = viewModel::loadAlbums) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showCreateDialog = true }) {
                Icon(Icons.Filled.CreateNewFolder, contentDescription = "Create album")
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AssistChip(
                    onClick = onOpenSpam,
                    label = { Text("Spam") },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Report,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                AssistChip(
                    onClick = onOpenTrips,
                    label = { Text("Trips") },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Luggage,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                AssistChip(
                    onClick = onOpenOrganize,
                    label = { Text("Auto-Organize") },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.AutoAwesomeMotion,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                AssistChip(
                    onClick = onOpenDuplicates,
                    label = { Text("Duplicates") },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                AssistChip(
                    onClick = onOpenUsbTransfer,
                    label = { Text("USB Transfer") },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Usb,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }

            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    state.isLoading && state.albums.isEmpty() -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }

                    state.albums.isEmpty() -> {
                        EmptyStateView(
                            title = "No albums yet",
                            subtitle = "Create an album to organize your photos or share a public read-only link.",
                            icon = Icons.Outlined.PhotoAlbum,
                            actionLabel = "New Album",
                            onAction = { showCreateDialog = true }
                        )
                    }

                    else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 160.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.albums, key = { it.id }) { album ->
                            val coverId = state.albumCovers[album.id]
                            val count = state.albumCounts[album.id]
                            var menuExpanded by remember { mutableStateOf(false) }

                            ElevatedCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onAlbumClick(album.id) }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(130.dp)
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (coverId != null) {
                                        AsyncImage(
                                            model = viewModel.mediaUrlBuilder.photoThumbUrl(coverId),
                                            contentDescription = album.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Outlined.PhotoAlbum,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(40.dp)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, top = 8.dp, bottom = 10.dp, end = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = album.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = count?.let { "$it photo(s)" } ?: album.description.ifBlank { "Album" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Box {
                                        IconButton(onClick = { menuExpanded = true }) {
                                            Icon(Icons.Filled.MoreVert, contentDescription = "Album options")
                                        }
                                        DropdownMenu(
                                            expanded = menuExpanded,
                                            onDismissRequest = { menuExpanded = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("Download Album") },
                                                leadingIcon = { Icon(Icons.Filled.Download, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                                                        ContextCompat.checkSelfPermission(
                                                            context,
                                                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                                                        ) != PackageManager.PERMISSION_GRANTED
                                                    ) {
                                                        pendingDownloadAlbum = album
                                                        legacyWritePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                                    } else {
                                                        viewModel.downloadAlbum(album.id, album.title)
                                                    }
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Copy Share Link") },
                                                leadingIcon = { Icon(Icons.Filled.Share, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    viewModel.createAndCopyShareLink(album.id)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Revoke Share Link") },
                                                leadingIcon = { Icon(Icons.Filled.LinkOff, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    viewModel.revokeShareLink(album.id)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Rename") },
                                                leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    renameTarget = album
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Delete") },
                                                leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    deleteTarget = album
                                                }
                                            )
                                        }
                                    }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        AlbumFormDialog(
            dialogTitle = "Create Album",
            initialTitle = "",
            initialDescription = "",
            onDismiss = { showCreateDialog = false },
            onConfirm = { title, desc ->
                showCreateDialog = false
                viewModel.createAlbum(title, desc)
            }
        )
    }

    renameTarget?.let { album ->
        AlbumFormDialog(
            dialogTitle = "Rename Album",
            initialTitle = album.title,
            initialDescription = album.description,
            onDismiss = { renameTarget = null },
            onConfirm = { title, desc ->
                renameTarget = null
                viewModel.renameAlbum(album.id, title, desc)
            }
        )
    }

    deleteTarget?.let { album ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete '${album.title}'?") },
            text = { Text("Removes only the album wrapper. All photos and storage files remain in your library.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    viewModel.deleteAlbum(album.id)
                }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
fun AlbumFormDialog(
    dialogTitle: String,
    initialTitle: String,
    initialDescription: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var title by remember { mutableStateOf(initialTitle) }
    var description by remember { mutableStateOf(initialDescription) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dialogTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(title, description) },
                enabled = title.isNotBlank()
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
