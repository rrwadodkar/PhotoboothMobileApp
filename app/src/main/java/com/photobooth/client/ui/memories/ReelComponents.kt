package com.photobooth.client.ui.memories

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.MemoryVideoDto
import okhttp3.OkHttpClient
import java.io.File
import kotlin.math.roundToInt

fun shareReelFile(context: Context, file: File, title: String) {
    val uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file
    )
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "video/mp4"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, "Share Highlight Reel"))
}

/**
 * Shared overlay host that manages Share intents, legacy Save storage permissions,
 * the Create Reel modal bottom sheet, and the Media3 ExoPlayer dialog.
 */
@Composable
fun ReelOverlayHost(
    reelController: ReelFeatureController,
    okHttpClient: OkHttpClient
) {
    val reelState by reelController.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var pendingSaveReel by remember { mutableStateOf<MemoryVideoDto?>(null) }

    val legacyWritePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val reel = pendingSaveReel
        pendingSaveReel = null
        if (granted && reel != null) {
            reelController.saveReel(reel)
        }
    }

    val saveWithPermissionCheck: (MemoryVideoDto) -> Unit = { reel ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingSaveReel = reel
            legacyWritePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            reelController.saveReel(reel)
        }
    }

    LaunchedEffect(reelState.sharePayload) {
        reelState.sharePayload?.let { payload ->
            shareReelFile(context, payload.file, payload.title)
            reelController.consumeSharePayload()
        }
    }

    reelState.sheet?.let { sheetState ->
        CreateReelBottomSheet(
            state = sheetState,
            mediaUrlBuilder = reelController.mediaUrlBuilder,
            onDismiss = reelController::dismissSheet,
            onTitleChange = reelController::updateTitle,
            onSelectionModeChange = reelController::updateSelectionMode,
            onPromptChange = reelController::updatePrompt,
            onThemeSelect = reelController::updateTheme,
            onMaxPhotosSelect = reelController::updateMaxPhotos,
            onTogglePhoto = reelController::toggleSelectedPhoto,
            onGenerate = reelController::generateReel
        )
    }

    val playbackReel = reelState.activePlaybackMemory
    val playbackUrl = reelState.activeStreamUrl
    if (playbackReel != null && playbackUrl != null) {
        ReelExoPlayerDialog(
            memory = playbackReel,
            streamUrl = playbackUrl,
            okHttpClient = okHttpClient,
            isSaving = reelState.isSavingReelId == playbackReel.id,
            isSharing = reelState.isSharingReelId == playbackReel.id,
            onShare = { reelController.shareReel(playbackReel) },
            onSave = { saveWithPermissionCheck(playbackReel) },
            onDelete = { reelController.deleteReel(playbackReel.id) },
            onDismiss = reelController::closePlayer
        )
    }
}

@Composable
fun rememberSaveReelWithPermission(reelController: ReelFeatureController): (MemoryVideoDto) -> Unit {
    val context = LocalContext.current
    var pendingSaveReel by remember { mutableStateOf<MemoryVideoDto?>(null) }
    val legacyWritePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val reel = pendingSaveReel
        pendingSaveReel = null
        if (granted && reel != null) {
            reelController.saveReel(reel)
        }
    }
    return remember(reelController, context) {
        { reel ->
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                pendingSaveReel = reel
                legacyWritePermLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                reelController.saveReel(reel)
            }
        }
    }
}

@Composable
fun ReelsHorizontalStrip(
    headerTitle: String,
    reels: List<MemoryVideoDto>,
    mediaUrlBuilder: MediaUrlBuilder,
    savingReelId: String?,
    sharingReelId: String?,
    onCreateReel: () -> Unit,
    onPlayReel: (MemoryVideoDto) -> Unit,
    onSaveReel: (MemoryVideoDto) -> Unit,
    onShareReel: (MemoryVideoDto) -> Unit,
    onDeleteReel: (MemoryVideoDto) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = headerTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            FilledTonalButton(
                onClick = onCreateReel,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.height(32.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.MovieCreation,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text("Create reel", style = MaterialTheme.typography.labelMedium)
            }
        }

        if (reels.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(reels, key = { it.id }) { reel ->
                    CompactReelCard(
                        reel = reel,
                        mediaUrlBuilder = mediaUrlBuilder,
                        isSaving = savingReelId == reel.id,
                        isSharing = sharingReelId == reel.id,
                        onPlay = { onPlayReel(reel) },
                        onSave = { onSaveReel(reel) },
                        onShare = { onShareReel(reel) },
                        onDelete = { onDeleteReel(reel) }
                    )
                }
            }
        }
    }
}

@Composable
fun CompactReelCard(
    reel: MemoryVideoDto,
    mediaUrlBuilder: MediaUrlBuilder,
    isSaving: Boolean,
    isSharing: Boolean,
    onPlay: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isPending = reel.status == "queued" || reel.status == "rendering"
    val isCompleted = reel.status == "completed"

    ElevatedCard(
        modifier = modifier
            .width(240.dp)
            .clickable(enabled = isCompleted) { onPlay() }
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val coverId = reel.coverPhotoId ?: reel.photoIds.firstOrNull()
                if (!coverId.isNullOrBlank()) {
                    AsyncImage(
                        model = mediaUrlBuilder.photoThumbUrl(coverId),
                        contentDescription = reel.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Movie,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(32.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = if (isPending) 0.45f else 0.25f))
                )

                when {
                    isPending -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                color = Color.White,
                                strokeWidth = 2.5.dp
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = if (reel.status == "queued") "Queued..." else "Rendering...",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                        }
                    }

                    isCompleted -> {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.PlayArrow,
                                contentDescription = "Play reel",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier
                                    .padding(8.dp)
                                    .size(24.dp)
                            )
                        }
                    }

                    else -> {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.errorContainer
                        ) {
                            Text(
                                text = "Failed",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                Text(
                    text = reel.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildString {
                    append(reel.theme.replaceFirstChar { it.uppercase() })
                    if (reel.durationSeconds > 0) {
                        append(" • ${reel.durationSeconds.roundToInt()}s")
                    } else if (reel.photoIds.isNotEmpty()) {
                        append(" • ${reel.photoIds.size} clips")
                    }
                }
                Text(
                    text = if (reel.status == "failed" && !reel.errorMessage.isNullOrBlank()) {
                        reel.errorMessage
                    } else {
                        meta
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (reel.status == "failed") {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isCompleted) {
                        IconButton(
                            onClick = onShare,
                            enabled = !isSharing,
                            modifier = Modifier.size(32.dp)
                        ) {
                            if (isSharing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    Icons.Filled.Share,
                                    contentDescription = "Share reel",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = onSave,
                            enabled = !isSaving,
                            modifier = Modifier.size(32.dp)
                        ) {
                            if (isSaving) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    Icons.Filled.Download,
                                    contentDescription = "Save reel",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Filled.DeleteOutline,
                            contentDescription = "Delete reel",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateReelBottomSheet(
    state: CreateReelSheetState,
    mediaUrlBuilder: MediaUrlBuilder,
    onDismiss: () -> Unit,
    onTitleChange: (String) -> Unit,
    onSelectionModeChange: (String) -> Unit,
    onPromptChange: (String) -> Unit,
    onThemeSelect: (ReelThemeOption) -> Unit,
    onMaxPhotosSelect: (Int) -> Unit,
    onTogglePhoto: (String) -> Unit,
    onGenerate: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isPickMode = state.selectionMode == ReelDefaults.SELECTION_PICK_PHOTOS

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Create Highlight Reel",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                    if (state.sourceTitle.isNotBlank()) {
                        Text(
                            text = "From ${state.sourceType}: ${state.sourceTitle}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close")
                }
            }

            OutlinedTextField(
                value = state.title,
                onValueChange = onTitleChange,
                label = { Text("Reel Title") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Text("Selection", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = state.selectionMode == ReelDefaults.SELECTION_BEST,
                    onClick = { onSelectionModeChange(ReelDefaults.SELECTION_BEST) },
                    label = { Text("Best highlights") }
                )
                FilterChip(
                    selected = state.selectionMode == ReelDefaults.SELECTION_FAVORITES,
                    onClick = { onSelectionModeChange(ReelDefaults.SELECTION_FAVORITES) },
                    label = { Text("Favorites only") }
                )
                FilterChip(
                    selected = isPickMode,
                    onClick = { onSelectionModeChange(ReelDefaults.SELECTION_PICK_PHOTOS) },
                    label = { Text("Pick photos") }
                )
            }

            if (!isPickMode) {
                OutlinedTextField(
                    value = state.prompt,
                    onValueChange = onPromptChange,
                    label = { Text("Focus on moments (optional)") },
                    placeholder = { Text("e.g. sunset, family, dinner") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Text("Theme", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReelDefaults.THEME_OPTIONS.forEach { option ->
                    FilterChip(
                        selected = state.theme == option.id,
                        onClick = { onThemeSelect(option) },
                        label = { Text("${option.label} (${option.durationLabel})") }
                    )
                }
            }

            if (!isPickMode) {
                Text("Clip count", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ReelDefaults.CLIP_COUNTS.forEach { count ->
                        FilterChip(
                            selected = state.maxPhotos == count,
                            onClick = { onMaxPhotosSelect(count) },
                            label = { Text("$count") }
                        )
                    }
                }

                // Live curation preview section
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (state.isPreviewLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "Curating highlights...",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            } else if (state.previewError != null) {
                                Icon(
                                    Icons.Filled.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = state.previewError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            } else if (state.preview != null) {
                                Icon(
                                    Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Curated ${state.preview.selectedCount} best highlights of ${state.preview.totalCandidates} photos",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        val previewPhotos = state.preview?.photos.orEmpty()
                        if (previewPhotos.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                items(previewPhotos, key = { it.id }) { item ->
                                    Column(
                                        modifier = Modifier.width(86.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(86.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                        ) {
                                            AsyncImage(
                                                model = mediaUrlBuilder.photoThumbUrl(item.id),
                                                contentDescription = item.reason,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                            if (item.isFavorite) {
                                                Icon(
                                                    imageVector = Icons.Filled.Favorite,
                                                    contentDescription = null,
                                                    tint = Color(0xFFFF4D6D),
                                                    modifier = Modifier
                                                        .align(Alignment.TopEnd)
                                                        .padding(4.dp)
                                                        .size(14.dp)
                                                )
                                            }
                                        }
                                        if (item.reason.isNotBlank()) {
                                            Surface(
                                                color = MaterialTheme.colorScheme.surface,
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    text = item.reason,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = "${state.selectedPhotoIds.size} photo(s) selected",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )
                when {
                    state.isLoadingAvailablePhotos -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }

                    state.availablePhotos.isEmpty() -> {
                        Text(
                            text = "No photos available in this album to pick.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(3),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp)
                        ) {
                            items(state.availablePhotos, key = { it.id }) { photo ->
                                val selected = photo.id in state.selectedPhotoIds
                                Box(
                                    modifier = Modifier
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(
                                            width = if (selected) 3.dp else 0.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .clickable { onTogglePhoto(photo.id) }
                                ) {
                                    AsyncImage(
                                        model = mediaUrlBuilder.photoThumbUrl(photo.id),
                                        contentDescription = photo.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                    Icon(
                                        imageVector = if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.85f),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(22.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val canGenerate = !state.isSubmitting && if (isPickMode) {
                state.selectedPhotoIds.isNotEmpty()
            } else {
                state.preview == null || state.preview.selectedCount > 0
            }

            Button(
                onClick = onGenerate,
                enabled = canGenerate,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (state.isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Starting render...")
                } else {
                    Icon(Icons.Filled.MovieCreation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Generate reel")
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun ReelExoPlayerDialog(
    memory: MemoryVideoDto,
    streamUrl: String,
    okHttpClient: OkHttpClient,
    isSaving: Boolean = false,
    isSharing: Boolean = false,
    onShare: (() -> Unit)? = null,
    onSave: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val exoPlayer = remember(streamUrl) {
        val dataSourceFactory = OkHttpDataSource.Factory(okHttpClient)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(streamUrl))
                prepare()
                playWhenReady = true
            }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.release()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        player = exoPlayer
                        useController = true
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close player", tint = Color.White)
                }
                Text(
                    text = memory.title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (onShare != null) {
                    IconButton(onClick = onShare, enabled = !isSharing) {
                        if (isSharing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = Color.White,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Filled.Share, contentDescription = "Share reel", tint = Color.White)
                        }
                    }
                }
                if (onSave != null) {
                    IconButton(onClick = onSave, enabled = !isSaving) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = Color.White,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Filled.Download, contentDescription = "Save reel", tint = Color.White)
                        }
                    }
                }
                if (onDelete != null) {
                    IconButton(onClick = onDelete) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = "Delete reel", tint = Color(0xFFFF7A7A))
                    }
                }
            }
        }
    }
}
