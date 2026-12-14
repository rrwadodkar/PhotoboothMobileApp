package com.photobooth.client.ui.favorites

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.CheckCircleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Report
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.photobooth.client.ui.common.EmptyStateView
import com.photobooth.client.ui.common.StaggeredPhotoTile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesScreen(
    viewModel: TrashFavoritesViewModel,
    onOpenDrawer: () -> Unit,
    onPhotoClick: (Int) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.loadFavorites()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Favorites") },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                state.isLoading && state.favorites.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                state.favorites.isEmpty() -> {
                    EmptyStateView(
                        title = "No favorite photos",
                        subtitle = "Tap the heart icon on any photo to save it here.",
                        icon = Icons.Outlined.FavoriteBorder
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
                        items(state.favorites, key = { it.id }) { photo ->
                            StaggeredPhotoTile(
                                photo = photo,
                                thumbUrl = viewModel.mediaUrlBuilder.photoThumbUrl(photo.id),
                                onClick = {
                                    val idx = viewModel.openFavoriteInViewer(photo.id)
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(
    viewModel: TrashFavoritesViewModel,
    onOpenDrawer: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showEmptyConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.loadTrash()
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
                title = { Text("Trash") },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                    }
                },
                actions = {
                    if (state.trashed.isNotEmpty()) {
                        TextButton(onClick = { showEmptyConfirm = true }) {
                            Text("Empty", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                state.isLoading && state.trashed.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                state.trashed.isEmpty() -> {
                    EmptyStateView(
                        title = "Trash is empty",
                        subtitle = "Deleted photos appear here for 30 days before permanent purge.",
                        icon = Icons.Outlined.DeleteOutline
                    )
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 150.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.trashed, key = { it.id }) { photo ->
                            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                                Column {
                                    AsyncImage(
                                        model = viewModel.mediaUrlBuilder.photoThumbUrl(photo.id),
                                        contentDescription = "Trashed photo",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(130.dp)
                                            .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceEvenly
                                    ) {
                                        IconButton(onClick = { viewModel.restorePhoto(photo.id) }) {
                                            Icon(Icons.Filled.RestoreFromTrash, contentDescription = "Restore")
                                        }
                                        IconButton(onClick = { viewModel.deletePermanently(photo.id) }) {
                                            Icon(
                                                Icons.Filled.DeleteForever,
                                                contentDescription = "Delete permanently",
                                                tint = MaterialTheme.colorScheme.error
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

    if (showEmptyConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyConfirm = false },
            title = { Text("Empty Trash?") },
            text = { Text("All trashed photos will be permanently deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    showEmptyConfirm = false
                    viewModel.emptyTrash()
                }) {
                    Text("Empty Trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SpamScreen(
    viewModel: TrashFavoritesViewModel,
    onOpenDrawer: () -> Unit,
    onPhotoClick: (Int) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showTrashAllConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.loadSpam()
    }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    Scaffold(
        topBar = {
            if (state.selectedSpamIds.isNotEmpty()) {
                TopAppBar(
                    title = { Text("${state.selectedSpamIds.size} selected") },
                    navigationIcon = {
                        IconButton(onClick = viewModel::clearSpamSelection) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear selection")
                        }
                    },
                    actions = {
                        TextButton(onClick = { viewModel.markNotSpam(state.selectedSpamIds.toList()) }) {
                            Text("Not Spam")
                        }
                        IconButton(onClick = { viewModel.trashSpam(state.selectedSpamIds.toList()) }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "Move selected to Trash",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                )
            } else {
                TopAppBar(
                    title = { Text("Spam (${state.spam.size})") },
                    navigationIcon = {
                        IconButton(onClick = onOpenDrawer) {
                            Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = viewModel::scanSpam,
                            enabled = !state.isScanningSpam
                        ) {
                            if (state.isScanningSpam) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.AutoMirrored.Filled.ManageSearch, contentDescription = "Scan for spam")
                            }
                        }
                        if (state.spam.isNotEmpty()) {
                            TextButton(onClick = { showTrashAllConfirm = true }) {
                                Text("Trash All", color = MaterialTheme.colorScheme.error)
                            }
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
            if (state.isScanningSpam) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val summary = state.spamSummary
                    val summaryText = if (summary != null) {
                        val unscannedPart = if (summary.unscannedFaces > 0) {
                            " • ${summary.unscannedFaces} pending face/AI scan"
                        } else {
                            ""
                        }
                        val clearedPart = if (summary.cleared > 0) {
                            " • ${summary.cleared} cleared"
                        } else {
                            ""
                        }
                        "Last scan: ${summary.scanned} checked • ${summary.spamCount} spam (${summary.newlyFlagged} new)$clearedPart$unscannedPart"
                    } else {
                        "Detect screenshots, receipts, memes, documents, or photos with no faces"
                    }
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = viewModel::scanSpam,
                        enabled = !state.isScanningSpam
                    ) {
                        Text(if (state.isScanningSpam) "Scanning..." else "Scan for Spam")
                    }
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    (state.isLoading || state.isScanningSpam) && state.spam.isEmpty() -> {
                        CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                    }
                    state.spam.isEmpty() -> {
                        EmptyStateView(
                            title = "No spam flagged",
                            subtitle = "Run a spam scan to detect screenshots, receipts, memes, documents, or photos with no faces.",
                            icon = Icons.Outlined.Report,
                            actionLabel = "Scan for Spam",
                            onAction = viewModel::scanSpam
                        )
                    }
                    else -> {
                        val selectionMode = state.selectedSpamIds.isNotEmpty()
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 150.dp),
                            contentPadding = PaddingValues(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(state.spam, key = { it.id }) { photo ->
                                val isSelected = photo.id in state.selectedSpamIds
                                ElevatedCard(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(
                                            if (isSelected) {
                                                Modifier.border(
                                                    2.dp,
                                                    MaterialTheme.colorScheme.primary,
                                                    RoundedCornerShape(12.dp)
                                                )
                                            } else {
                                                Modifier
                                            }
                                        )
                                ) {
                                    Column {
                                        AsyncImage(
                                            model = viewModel.mediaUrlBuilder.photoThumbUrl(photo.id),
                                            contentDescription = "Spam image",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(130.dp)
                                                .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                .combinedClickable(
                                                    onClick = {
                                                        if (selectionMode) {
                                                            viewModel.toggleSpamSelection(photo.id)
                                                        } else {
                                                            val idx = viewModel.openSpamInViewer(photo.id)
                                                            onPhotoClick(idx)
                                                        }
                                                    },
                                                    onLongClick = { viewModel.toggleSpamSelection(photo.id) }
                                                )
                                        )
                                        photo.spamReasonLabel?.let { reason ->
                                            Text(
                                                text = formatSpamReason(reason),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceEvenly
                                        ) {
                                            IconButton(onClick = { viewModel.markNotSpam(listOf(photo.id)) }) {
                                                Icon(
                                                    Icons.Filled.CheckCircleOutline,
                                                    contentDescription = "Not spam",
                                                    tint = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            IconButton(onClick = { viewModel.trashSpam(listOf(photo.id)) }) {
                                                Icon(
                                                    Icons.Filled.Delete,
                                                    contentDescription = "Move to Trash",
                                                    tint = MaterialTheme.colorScheme.error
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

    if (showTrashAllConfirm) {
        AlertDialog(
            onDismissRequest = { showTrashAllConfirm = false },
            title = { Text("Move all spam to Trash?") },
            text = { Text("All ${state.spam.size} flagged item(s) will be moved to Trash.") },
            confirmButton = {
                TextButton(onClick = {
                    showTrashAllConfirm = false
                    viewModel.trashSpam(emptyList())
                }) {
                    Text("Move to Trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showTrashAllConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

private fun formatSpamReason(raw: String): String = when (raw.lowercase()) {
    "no_faces" -> "No faces"
    "meme" -> "Meme"
    "screenshot" -> "Screenshot"
    "receipt" -> "Receipt"
    "document" -> "Document"
    else -> raw.replace('_', ' ').replaceFirstChar { it.uppercase() }
}
