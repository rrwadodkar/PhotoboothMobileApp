package com.photobooth.client.ui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FindInPage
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
import com.photobooth.client.data.api.dto.DuplicateGroupDto
import com.photobooth.client.ui.common.DateGrouping
import com.photobooth.client.ui.common.EmptyStateView

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicatesScreen(
    viewModel: LibraryToolsViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showTrashAllConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (state.duplicateScan == null) {
            viewModel.scanDuplicates()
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
                title = { Text("Duplicate Check") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if ((state.duplicateScan?.redundantCount ?: 0) > 0) {
                        TextButton(
                            onClick = { showTrashAllConfirm = true },
                            enabled = !state.isTrashingDuplicates
                        ) {
                            Text("Trash All", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (state.isScanningDuplicates || state.isTrashingDuplicates) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val scan = state.duplicateScan
                    Text(
                        text = if (scan != null) {
                            "Scanned ${scan.totalPhotosScanned} photos • ${scan.duplicateGroups} group(s) • ${scan.redundantCount} redundant copy/copies"
                        } else {
                            "Find exact SHA-256 duplicate copies in your library"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    FilledTonalButton(
                        onClick = viewModel::scanDuplicates,
                        enabled = !state.isScanningDuplicates && !state.isTrashingDuplicates
                    ) {
                        Icon(Icons.Filled.FindInPage, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.isScanningDuplicates) "Scanning..." else "Scan")
                    }
                }
            }

            val scan = state.duplicateScan
            when {
                state.isScanningDuplicates && scan == null -> {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                scan == null || scan.groups.isEmpty() -> {
                    EmptyStateView(
                        title = "No duplicate copies found",
                        subtitle = "Your server library has no redundant SHA-256 duplicate files.",
                        icon = Icons.Filled.ContentCopy,
                        actionLabel = "Scan Again",
                        onAction = viewModel::scanDuplicates
                    )
                }
                else -> {
                    LazyColumn(
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(scan.groups, key = { it.fileHash.ifBlank { it.keep?.id ?: it.hashCode().toString() } }) { group ->
                            DuplicateGroupCard(
                                group = group,
                                thumbUrlForId = viewModel.mediaUrlBuilder::photoThumbUrl,
                                isBusy = state.isTrashingDuplicates,
                                onTrashDuplicateIds = viewModel::trashDuplicates
                            )
                        }
                    }
                }
            }
        }
    }

    if (showTrashAllConfirm) {
        val redundant = state.duplicateScan?.redundantCount ?: 0
        AlertDialog(
            onDismissRequest = { showTrashAllConfirm = false },
            title = { Text("Move all duplicates to Trash?") },
            text = {
                Text("This moves $redundant redundant copy/copies to Trash while keeping one original copy per group.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showTrashAllConfirm = false
                    viewModel.trashDuplicates(emptyList())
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

@Composable
private fun DuplicateGroupCard(
    group: DuplicateGroupDto,
    thumbUrlForId: (String) -> String,
    isBusy: Boolean,
    onTrashDuplicateIds: (List<String>) -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Hash ${group.fileHash.take(12)}…",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (group.duplicates.size > 1) {
                    TextButton(
                        onClick = { onTrashDuplicateIds(group.duplicates.map { it.id }) },
                        enabled = !isBusy
                    ) {
                        Text("Trash group (${group.duplicates.size})", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            group.keep?.let { keeper ->
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AsyncImage(
                            model = thumbUrlForId(keeper.id),
                            contentDescription = "Keeper",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "KEEP • ${keeper.filePath.substringAfterLast('/').ifBlank { keeper.id }}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = DateGrouping.formatDetailTimestamp(keeper.displayTimestamp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            group.duplicates.forEach { dup ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AsyncImage(
                        model = thumbUrlForId(dup.id),
                        contentDescription = "Duplicate copy",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(52.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = dup.filePath.substringAfterLast('/').ifBlank { dup.id },
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Duplicate • ${DateGrouping.formatDetailTimestamp(dup.displayTimestamp)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = { onTrashDuplicateIds(listOf(dup.id)) },
                        enabled = !isBusy
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Move duplicate to Trash",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}
