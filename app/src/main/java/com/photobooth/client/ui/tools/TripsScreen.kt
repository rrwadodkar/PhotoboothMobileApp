package com.photobooth.client.ui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Luggage
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.photobooth.client.data.api.dto.TripDto
import com.photobooth.client.ui.common.EmptyStateView
import com.photobooth.client.ui.common.OnResumeEffect
import com.photobooth.client.ui.memories.CompactReelCard
import com.photobooth.client.ui.memories.ReelFeatureController
import com.photobooth.client.ui.memories.ReelOverlayHost
import com.photobooth.client.ui.memories.rememberSaveReelWithPermission
import okhttp3.OkHttpClient
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripsScreen(
    viewModel: LibraryToolsViewModel,
    okHttpClient: OkHttpClient,
    onBack: () -> Unit,
    onOpenAlbum: (String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val reelState by viewModel.reelState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateDialog by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<TripDto?>(null) }
    val requestSaveReel = rememberSaveReelWithPermission(viewModel.reelController)

    OnResumeEffect {
        viewModel.loadTrips()
        viewModel.reelController.loadReels()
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
                title = { Text("Trips") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        viewModel.loadTrips()
                        viewModel.reelController.loadReels()
                    }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh trips")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    viewModel.clearTripPreview()
                    showCreateDialog = true
                }
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Create trip album")
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            when {
                state.isLoadingTrips && state.trips.isEmpty() -> {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                state.trips.isEmpty() -> {
                    EmptyStateView(
                        title = "No trips yet",
                        subtitle = "Create a trip by date range to auto-group matching photos into a dedicated album.",
                        icon = Icons.Filled.Luggage,
                        actionLabel = "Create Trip",
                        onAction = {
                            viewModel.clearTripPreview()
                            showCreateDialog = true
                        }
                    )
                }
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.trips, key = { it.id }) { trip ->
                            val tripReels = remember(reelState.reels, trip.id) {
                                ReelFeatureController.filterReelsForSource(reelState.reels, "trip", trip.id)
                            }
                            ElevatedCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (trip.albumId.isNotBlank()) {
                                            onOpenAlbum(trip.albumId)
                                        } else {
                                            viewModel.syncTrip(trip.id)
                                        }
                                    }
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            val coverId = trip.coverPhotoId
                                            if (!coverId.isNullOrBlank()) {
                                                AsyncImage(
                                                    model = viewModel.mediaUrlBuilder.photoThumbUrl(coverId),
                                                    contentDescription = trip.title,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(
                                                    Icons.Filled.Luggage,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }

                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = trip.title.ifBlank { "${trip.startDate} – ${trip.endDate}" },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${trip.startDate} → ${trip.endDate}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "${trip.photoCount} photo(s)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }

                                        IconButton(
                                            onClick = { viewModel.syncTrip(trip.id) },
                                            enabled = state.syncingTripId != trip.id
                                        ) {
                                            if (state.syncingTripId == trip.id) {
                                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                            } else {
                                                Icon(Icons.Filled.Sync, contentDescription = "Sync new photos")
                                            }
                                        }

                                        IconButton(onClick = { deleteTarget = trip }) {
                                            Icon(
                                                Icons.Filled.Delete,
                                                contentDescription = "Delete trip",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        FilledTonalButton(
                                            onClick = { viewModel.openCreateTripReel(trip) },
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier.height(34.dp)
                                        ) {
                                            Icon(
                                                Icons.Filled.MovieCreation,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text("Create reel", style = MaterialTheme.typography.labelMedium)
                                        }
                                        if (tripReels.isNotEmpty()) {
                                            Text(
                                                text = "${tripReels.size} reel(s)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }

                                    if (tripReels.isNotEmpty()) {
                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            items(tripReels, key = { it.id }) { reel ->
                                                CompactReelCard(
                                                    reel = reel,
                                                    mediaUrlBuilder = viewModel.mediaUrlBuilder,
                                                    isSaving = reelState.isSavingReelId == reel.id,
                                                    isSharing = reelState.isSharingReelId == reel.id,
                                                    onPlay = { viewModel.reelController.openPlayer(reel) },
                                                    onSave = { requestSaveReel(reel) },
                                                    onShare = { viewModel.reelController.shareReel(reel) },
                                                    onDelete = { viewModel.reelController.deleteReel(reel.id) }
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
        val today = remember { LocalDate.now() }
        var title by remember { mutableStateOf("") }
        var startDate by remember { mutableStateOf(today.minusDays(7).toString()) }
        var endDate by remember { mutableStateOf(today.toString()) }
        var moveFiles by remember { mutableStateOf(true) }

        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create Trip Album") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Trip Title (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = startDate,
                        onValueChange = { startDate = it },
                        label = { Text("Start Date (YYYY-MM-DD)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = endDate,
                        onValueChange = { endDate = it },
                        label = { Text("End Date (YYYY-MM-DD)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Move storage files", modifier = Modifier.weight(1f))
                        Switch(checked = moveFiles, onCheckedChange = { moveFiles = it })
                    }
                    state.tripPreview?.let { preview ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${preview.matchingCount} matching photo(s) found in this date range",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.previewTrip(title, startDate, endDate) },
                        enabled = !state.isPreviewingTrip && !state.isCreatingTrip,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (state.isPreviewingTrip) "Checking..." else "Preview Matching Count")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.createTrip(title, startDate, endDate, moveFiles) { albumId ->
                            showCreateDialog = false
                            onOpenAlbum(albumId)
                        }
                    },
                    enabled = !state.isCreatingTrip
                ) {
                    Text(if (state.isCreatingTrip) "Creating..." else "Create Trip")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    deleteTarget?.let { trip ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Remove trip '${trip.title.ifBlank { trip.startDate }}'?") },
            text = { Text("Removes only the trip entry. The album and all its photos remain in your library.") },
            confirmButton = {
                TextButton(onClick = {
                    val targetId = trip.id
                    deleteTarget = null
                    viewModel.deleteTrip(targetId, deleteAlbum = false)
                }) {
                    Text("Remove Trip", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }

    ReelOverlayHost(
        reelController = viewModel.reelController,
        okHttpClient = okHttpClient
    )
}
