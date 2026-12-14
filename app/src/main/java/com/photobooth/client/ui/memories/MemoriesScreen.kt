package com.photobooth.client.ui.memories

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.MovieCreation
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.photobooth.client.data.api.dto.MemorySuggestionDto
import com.photobooth.client.data.api.dto.MemoryVideoDto
import com.photobooth.client.ui.common.EmptyStateView
import okhttp3.OkHttpClient

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoriesScreen(
    viewModel: MemoriesViewModel,
    okHttpClient: OkHttpClient,
    onOpenDrawer: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showCreateDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Memories") },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                    }
                },
                actions = {
                    IconButton(
                        onClick = viewModel::autoGenerateAll,
                        enabled = !state.isCreating
                    ) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = "Auto-generate reels")
                    }
                    IconButton(onClick = viewModel::loadMemories) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showCreateDialog = true },
                icon = { Icon(Icons.Filled.MovieFilter, contentDescription = null) },
                text = { Text("Create Reel") }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (state.suggestions.isNotEmpty()) {
                item {
                    Text(
                        text = "Curated Suggestions",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(state.suggestions, key = { it.key }) { suggestion ->
                            SuggestionCard(
                                suggestion = suggestion,
                                coverUrl = suggestion.coverPhotoId?.let(viewModel.mediaUrlBuilder::photoThumbUrl),
                                onGenerate = { viewModel.createFromSuggestion(suggestion) }
                            )
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Your Memory Reels",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            when {
                state.isLoading && state.memories.isEmpty() -> {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }

                state.memories.isEmpty() -> {
                    item {
                        EmptyStateView(
                            title = "No memory reels yet",
                            subtitle = "Pick a curated suggestion above or enter a custom prompt to render a highlight video.",
                            icon = Icons.Outlined.MovieCreation,
                            actionLabel = "Create Custom Reel",
                            onAction = { showCreateDialog = true }
                        )
                    }
                }

                else -> {
                    items(state.memories, key = { it.id }) { memory ->
                        MemoryReelCard(
                            memory = memory,
                            coverUrl = memory.coverPhotoId?.let(viewModel.mediaUrlBuilder::photoThumbUrl),
                            onPlay = { viewModel.openPlayer(memory) },
                            onDelete = { viewModel.deleteMemory(memory.id) }
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateCustomMemoryDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { title, prompt, theme ->
                showCreateDialog = false
                viewModel.createFromPrompt(title, prompt, theme)
            }
        )
    }

    state.activeStreamUrl?.let { url ->
        MemoryExoPlayerDialog(
            title = state.activePlaybackTitle ?: "Memory Reel",
            streamUrl = url,
            okHttpClient = okHttpClient,
            onDismiss = viewModel::closePlayer
        )
    }
}

@Composable
private fun SuggestionCard(
    suggestion: MemorySuggestionDto,
    coverUrl: String?,
    onGenerate: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.width(210.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(110.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (coverUrl != null) {
                    AsyncImage(
                        model = coverUrl,
                        contentDescription = suggestion.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = suggestion.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${suggestion.photoCount} photos • ${suggestion.defaultTheme}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                FilledTonalButton(
                    onClick = onGenerate,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Render Reel")
                }
            }
        }
    }
}

@Composable
private fun MemoryReelCard(
    memory: MemoryVideoDto,
    coverUrl: String?,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    val isReady = memory.status == "completed"
    val isPending = memory.status == "queued" || memory.status == "rendering"

    ElevatedCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = isReady, onClick = onPlay)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (coverUrl != null) {
                    AsyncImage(
                        model = coverUrl,
                        contentDescription = memory.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (isReady) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(50)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = "Play",
                            tint = Color.White,
                            modifier = Modifier.padding(6.dp)
                        )
                    }
                } else if (isPending) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = memory.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (memory.subtitle.isNotBlank()) {
                    Text(
                        text = memory.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AssistChip(
                        onClick = {},
                        label = {
                            Text(
                                text = when (memory.status) {
                                    "completed" -> "Ready (${memory.durationSeconds.toInt()}s)"
                                    "rendering" -> "Rendering..."
                                    "queued" -> "Queued"
                                    else -> "Failed"
                                },
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    )
                }
                if (memory.status == "failed" && !memory.errorMessage.isNullOrBlank()) {
                    Text(
                        text = memory.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 2
                    )
                }
            }

            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete reel")
            }
        }
    }
}

@Composable
private fun CreateCustomMemoryDialog(
    onDismiss: () -> Unit,
    onCreate: (title: String, prompt: String, theme: String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var theme by remember { mutableStateOf("warm") }
    val themes = listOf("warm", "upbeat", "cinematic", "minimal")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Memory Reel") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("Prompt (e.g. beach sunset trip)") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Theme", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    themes.forEach { t ->
                        FilterChip(
                            selected = theme == t,
                            onClick = { theme = t },
                            label = { Text(t) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(title, prompt, theme) },
                enabled = prompt.isNotBlank() || title.isNotBlank()
            ) {
                Text("Render")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun MemoryExoPlayerDialog(
    title: String,
    streamUrl: String,
    okHttpClient: OkHttpClient,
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
                    .background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close player", tint = Color.White)
                }
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
