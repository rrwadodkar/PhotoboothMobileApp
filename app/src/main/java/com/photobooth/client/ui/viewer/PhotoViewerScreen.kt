package com.photobooth.client.ui.viewer

import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.photobooth.client.data.api.dto.DetectedFaceDto
import com.photobooth.client.data.api.dto.PhotoDto
import com.photobooth.client.ui.common.DateGrouping
import okhttp3.OkHttpClient
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoViewerScreen(
    initialIndex: Int,
    viewModel: PhotoViewerViewModel,
    okHttpClient: OkHttpClient,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    if (state.photos.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center
        ) {
            TextButton(onClick = onBack) {
                Text("No photos to display. Go back.", color = Color.White)
            }
        }
        return
    }

    val safeInitial = initialIndex.coerceIn(0, (state.photos.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitial) { state.photos.size }
    val currentPhoto = state.photos.getOrNull(pagerState.currentPage)

    var showChrome by remember { mutableStateOf(true) }
    var showInfoEditorSheet by remember { mutableStateOf(false) }
    var activeFaceToTag by remember { mutableStateOf<DetectedFaceDto?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(currentPhoto?.id) {
        currentPhoto?.id?.let { viewModel.loadDetectedFaces(it) }
    }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    Scaffold(
        containerColor = Color.Black,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Color.Black)
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize()
            ) { page ->
                val photo = state.photos[page]
                if (photo.isVideo) {
                    VideoPlayerPage(
                        streamUrl = viewModel.mediaUrlBuilder.photoStreamUrl(photo.id),
                        okHttpClient = okHttpClient,
                        isActivePage = pagerState.currentPage == page,
                        onTap = { showChrome = !showChrome }
                    )
                } else {
                    val faces = state.detectedFacesByPhoto[photo.id].orEmpty()
                    ZoomablePhotoWithFaceBoxes(
                        photo = photo,
                        fullUrl = viewModel.mediaUrlBuilder.photoFullUrl(photo.id),
                        faces = faces,
                        showFaceOverlay = state.showFaceOverlay,
                        onTapPhoto = { showChrome = !showChrome },
                        onTapFace = { face -> activeFaceToTag = face }
                    )
                }
            }

            if (showChrome && currentPhoto != null) {
                // Top Overlay Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = currentPhoto.title.ifBlank { "Photo ${pagerState.currentPage + 1}/${state.photos.size}" },
                            color = Color.White,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1
                        )
                        Text(
                            text = DateGrouping.formatDetailTimestamp(currentPhoto.displayTimestamp),
                            color = Color.White.copy(alpha = 0.75f),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    if (!currentPhoto.isVideo) {
                        IconButton(onClick = viewModel::toggleFaceOverlay) {
                            Icon(
                                imageVector = if (state.showFaceOverlay) Icons.Filled.Face else Icons.Filled.FaceRetouchingOff,
                                contentDescription = "Toggle face boxes",
                                tint = if (state.showFaceOverlay) Color(0xFF38BDF8) else Color.White
                            )
                        }
                        IconButton(
                            onClick = { viewModel.autotagPhoto(currentPhoto.id) },
                            enabled = !state.isRunningAutotag
                        ) {
                            if (state.isRunningAutotag) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = Color.White,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.AutoFixHigh,
                                    contentDescription = "Detect faces",
                                    tint = Color.White
                                )
                            }
                        }
                    }
                }

                // Bottom Action Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Color.Black.copy(alpha = 0.6f))
                        .padding(vertical = 10.dp, horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { viewModel.toggleFavorite(currentPhoto.id) }) {
                        Icon(
                            imageVector = if (currentPhoto.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (currentPhoto.isFavorite) Color(0xFFFB7185) else Color.White
                        )
                    }
                    IconButton(onClick = { showInfoEditorSheet = true }) {
                        Icon(
                            imageVector = Icons.Filled.Info,
                            contentDescription = "EXIF & Edit Details",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = { showInfoEditorSheet = true }) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Edit AI description and tags",
                            tint = Color.White
                        )
                    }
                    IconButton(onClick = { showDeleteConfirm = true }) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = "Trash photo",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }

    // EXIF + AI Metadata Editor Sheet
    if (showInfoEditorSheet && currentPhoto != null) {
        PhotoDetailsAndEditorSheet(
            photo = currentPhoto,
            isSaving = state.isSavingMetadata,
            onDismiss = { showInfoEditorSheet = false },
            onSave = { title, desc, tagsCsv, place ->
                viewModel.saveMetadata(currentPhoto.id, title, desc, tagsCsv, place) {
                    showInfoEditorSheet = false
                }
            }
        )
    }

    // One-Tap Detected Face Tagging Sheet
    activeFaceToTag?.let { face ->
        currentPhoto?.let { photo ->
            FaceAssignSheet(
                face = face,
                faceCropUrl = viewModel.mediaUrlBuilder.faceCropUrl(face.id),
                people = state.people,
                onDismiss = { activeFaceToTag = null },
                onSelectPerson = { personId ->
                    activeFaceToTag = null
                    viewModel.assignFaceToPerson(photo.id, face.id, personId)
                },
                onCreateAndAssign = { newName ->
                    activeFaceToTag = null
                    viewModel.createPersonAndAssignFace(photo.id, face.id, newName)
                }
            )
        }
    }

    if (showDeleteConfirm && currentPhoto != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Move photo to Trash?") },
            text = { Text("You can restore trashed photos later from the Trash screen.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    viewModel.deletePhoto(currentPhoto.id, permanent = false, onRemoved = onBack)
                }) {
                    Text("Move to Trash", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ZoomablePhotoWithFaceBoxes(
    photo: PhotoDto,
    fullUrl: String,
    faces: List<DetectedFaceDto>,
    showFaceOverlay: Boolean,
    onTapPhoto: () -> Unit,
    onTapFace: (DetectedFaceDto) -> Unit
) {
    var scale by remember(photo.id) { mutableFloatStateOf(1f) }
    var offset by remember(photo.id) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var intrinsicRatio by remember(photo.id) { mutableFloatStateOf(photo.aspectRatio) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .pointerInput(photo.id) {
                detectTapGestures(
                    onDoubleTap = {
                        if (scale > 1.2f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    },
                    onTap = { onTapPhoto() }
                )
            }
            .pointerInput(photo.id) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(1f, 5f)
                    scale = nextScale
                    offset = if (nextScale > 1.05f) {
                        val maxX = containerSize.width * (nextScale - 1f) / 2f
                        val maxY = containerSize.height * (nextScale - 1f) / 2f
                        Offset(
                            x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                            y = (offset.y + pan.y).coerceIn(-maxY, maxY)
                        )
                    } else {
                        Offset.Zero
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(
                    scaleX = scale,
                    scaleY = scale,
                    translationX = offset.x,
                    translationY = offset.y
                )
        ) {
            AsyncImage(
                model = fullUrl,
                contentDescription = photo.title.ifBlank { "Full resolution photo" },
                contentScale = ContentScale.Fit,
                onSuccess = { result ->
                    val size = result.painter.intrinsicSize
                    if (size.width > 0f && size.height > 0f) {
                        intrinsicRatio = size.width / size.height
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            if (showFaceOverlay && faces.isNotEmpty() && containerSize.width > 0 && containerSize.height > 0) {
                val cw = containerSize.width.toFloat()
                val ch = containerSize.height.toFloat()
                val containerRatio = cw / ch
                val (drawW, drawH, padX, padY) = if (containerRatio > intrinsicRatio) {
                    val h = ch
                    val w = ch * intrinsicRatio
                    listOf(w, h, (cw - w) / 2f, 0f)
                } else {
                    val w = cw
                    val h = cw / intrinsicRatio
                    listOf(w, h, 0f, (ch - h) / 2f)
                }

                val density = LocalDensity.current
                faces.forEach { face ->
                    val leftPx = padX + (face.x.toFloat() * drawW)
                    val topPx = padY + (face.y.toFloat() * drawH)
                    val boxW = with(density) { (face.w.toFloat() * drawW).toDp() }
                    val boxH = with(density) { (face.h.toFloat() * drawH).toDp() }
                    val identified = face.person != null
                    val boxColor = if (identified) Color(0xFF38BDF8) else Color(0xFFFBBF24)

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
                            .size(boxW.coerceAtLeast(28.dp), boxH.coerceAtLeast(28.dp))
                            .border(2.dp, boxColor, RoundedCornerShape(8.dp))
                            .clickable { onTapFace(face) }
                    ) {
                        Surface(
                            color = boxColor,
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.align(Alignment.BottomCenter)
                        ) {
                            Text(
                                text = face.person?.name ?: "Tap to tag",
                                color = Color.Black,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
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
private fun PhotoDetailsAndEditorSheet(
    photo: PhotoDto,
    isSaving: Boolean,
    onDismiss: () -> Unit,
    onSave: (title: String, description: String, tagsCsv: String, place: String) -> Unit
) {
    var title by remember(photo.id) { mutableStateOf(photo.title) }
    var description by remember(photo.id) { mutableStateOf(photo.description) }
    var tagsCsv by remember(photo.id) { mutableStateOf(photo.tags.joinToString(", ")) }
    var place by remember(photo.id) { mutableStateOf(photo.place) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Photo Details & AI Metadata",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            // EXIF Summary Card
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("EXIF & Capture Info", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = "Date: ${DateGrouping.formatDetailTimestamp(photo.displayTimestamp)}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    val cameraLine = listOfNotNull(photo.make, photo.camera).distinct().joinToString(" ")
                    if (cameraLine.isNotBlank()) {
                        Text("Camera: $cameraLine", style = MaterialTheme.typography.bodySmall)
                    }
                    if (photo.width != null && photo.height != null) {
                        Text("Resolution: ${photo.width} x ${photo.height}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (photo.gpsLat != null && photo.gpsLng != null) {
                        Text(
                            text = "GPS: %.5f, %.5f".format(photo.gpsLat, photo.gpsLng),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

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
                label = { Text("AI Description") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = tagsCsv,
                onValueChange = { tagsCsv = it },
                label = { Text("Tags (comma-separated)") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = place,
                onValueChange = { place = it },
                label = { Text("Place / Location") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Button(
                onClick = { onSave(title, description, tagsCsv, place) },
                enabled = !isSaving,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text("Save Metadata")
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FaceAssignSheet(
    face: DetectedFaceDto,
    faceCropUrl: String,
    people: List<com.photobooth.client.data.api.dto.PersonDto>,
    onDismiss: () -> Unit,
    onSelectPerson: (String) -> Unit,
    onCreateAndAssign: (String) -> Unit
) {
    var newPersonName by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AsyncImage(
                    model = faceCropUrl,
                    contentDescription = "Detected face",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
                Column {
                    Text(
                        text = face.person?.name?.let { "Tagged: $it" } ?: "Who is this?",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Tap a person to assign & enroll this face",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = newPersonName,
                    onValueChange = { newPersonName = it },
                    label = { Text("New person name") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { onCreateAndAssign(newPersonName) },
                    enabled = newPersonName.isNotBlank()
                ) {
                    Text("Add")
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
            ) {
                items(people, key = { it.id }) { person ->
                    ListItem(
                        headlineContent = { Text(person.name) },
                        leadingContent = {
                            Icon(Icons.Filled.Person, contentDescription = null)
                        },
                        modifier = Modifier.clickable { onSelectPerson(person.id) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun VideoPlayerPage(
    streamUrl: String,
    okHttpClient: OkHttpClient,
    isActivePage: Boolean,
    onTap: () -> Unit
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
            }
    }

    LaunchedEffect(isActivePage) {
        exoPlayer.playWhenReady = isActivePage
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.release()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = onTap)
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
    }
}
