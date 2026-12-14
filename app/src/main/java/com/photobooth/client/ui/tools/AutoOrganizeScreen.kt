package com.photobooth.client.ui.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesomeMotion
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AutoOrganizeScreen(
    viewModel: LibraryToolsViewModel,
    onBack: () -> Unit,
    onOrganized: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var albumMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.loadAlbumsForOrganize()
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
                title = { Text("Auto-Organize Albums") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Grouping Mode",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "place" to "By Place",
                                "month" to "By Month",
                                "place_month" to "Place + Month"
                            ).forEach { (id, label) ->
                                FilterChip(
                                    selected = state.organizeMode == id,
                                    onClick = { viewModel.setOrganizeMode(id) },
                                    label = { Text(label) }
                                )
                            }
                        }

                        Box(modifier = Modifier.fillMaxWidth()) {
                            val selectedAlbumTitle = state.albums
                                .firstOrNull { it.id == state.organizeSourceAlbumId }
                                ?.title ?: "All Photos (All Albums)"
                            OutlinedTextField(
                                value = selectedAlbumTitle,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Source Scope") },
                                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clickable { albumMenuExpanded = true }
                            )
                            DropdownMenu(
                                expanded = albumMenuExpanded,
                                onDismissRequest = { albumMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("All Photos (All Albums)") },
                                    onClick = {
                                        albumMenuExpanded = false
                                        viewModel.setOrganizeSourceAlbumId(null)
                                    }
                                )
                                state.albums.forEach { album ->
                                    DropdownMenuItem(
                                        text = { Text(album.title) },
                                        onClick = {
                                            albumMenuExpanded = false
                                            viewModel.setOrganizeSourceAlbumId(album.id)
                                        }
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Move storage files")
                                Text(
                                    text = "Relocate files into destination album directories",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = state.organizeMoveFiles,
                                onCheckedChange = viewModel::setOrganizeMoveFiles
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Prune empty albums")
                                Text(
                                    text = "Delete source albums that become empty after migration",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = state.organizePruneEmptyAlbums,
                                onCheckedChange = viewModel::setOrganizePruneEmptyAlbums
                            )
                        }

                        if (state.isPreviewingOrganize || state.isApplyingOrganize) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = viewModel::previewOrganize,
                                enabled = !state.isPreviewingOrganize && !state.isApplyingOrganize,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Preview")
                            }
                            Button(
                                onClick = { viewModel.applyOrganize(onCompleted = onOrganized) },
                                enabled = !state.isPreviewingOrganize && !state.isApplyingOrganize,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Filled.AutoAwesomeMotion,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Apply")
                            }
                        }
                    }
                }
            }

            state.organizePreview?.let { plan ->
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Organization Summary",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Albums created: ${plan.albumsCreated} • Photos migrated: ${plan.photosMigrated} • Files moved: ${plan.filesMoved} • Skipped: ${plan.skipped}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                items(plan.albums) { item ->
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    text = if (item.created) "New album" else "Existing album",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.created) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "${item.migratedCount} photo(s)",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }
        }
    }
}
