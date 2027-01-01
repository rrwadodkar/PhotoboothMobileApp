package com.photobooth.client.ui.usb

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.photobooth.client.data.api.dto.AlbumDto
import com.photobooth.client.data.api.dto.UsbFolderSummaryDto
import com.photobooth.client.ui.common.EmptyStateView
import com.photobooth.client.worker.LocalPhotoCleanupManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsbTransferScreen(
    viewModel: UsbTransferViewModel,
    onBack: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by remember { mutableIntStateOf(0) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            viewModel.onFolderPicked(treeUri)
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
                title = { Text("USB Transfer") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = viewModel::refreshOverview) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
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
            // ADB Cable & Library-Wide Deduplication Banner
            val adbCmd = "adb reverse tcp:${state.serverPort} tcp:${state.serverPort}"
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Usb,
                            contentDescription = null,
                            tint = if (state.usbConnectionState.activeUsbServerUrl != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.usbConnectionState.statusLabel,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = state.libraryHashesCount?.let { count ->
                                    "Library-wide deduplication active ($count items indexed across all albums)"
                                } ?: "Library-wide deduplication checks across all server albums",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "USB cable tip: run '$adbCmd'",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("adb reverse", adbCmd))
                                viewModel.notifyMessage("Copied: $adbCmd")
                            }
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Copy")
                        }
                    }
                }
            }

            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Device / USB Folder") }
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Server USB Drive") }
                )
            }

            when (selectedTab) {
                0 -> DeviceUsbFolderTab(
                    state = state,
                    onPickFolder = { folderPicker.launch(null) },
                    onRescan = viewModel::rescanPickedFolder,
                    onTogglePreserveFolders = viewModel::setPreserveFolders,
                    onSelectAlbum = viewModel::setSelectedTargetAlbum,
                    onStartTransfer = viewModel::startDeviceTransfer,
                    onCancelTransfer = viewModel::cancelDeviceTransfer
                )

                else -> ServerUsbImportTab(
                    state = state,
                    onRefreshSources = viewModel::loadServerUsbSources,
                    onSelectSource = viewModel::selectServerSource,
                    onTogglePreserveFolders = viewModel::setPreserveFolders,
                    onSelectAlbum = viewModel::setSelectedTargetAlbum,
                    onScan = viewModel::scanServerUsb,
                    onImport = viewModel::importServerUsb
                )
            }
        }
    }
}

@Composable
private fun DestinationOptionsCard(
    preserveFolders: Boolean,
    albums: List<AlbumDto>,
    selectedAlbumId: String?,
    enabled: Boolean,
    onTogglePreserveFolders: (Boolean) -> Unit,
    onSelectAlbum: (String) -> Unit
) {
    var albumDropdownExpanded by remember { mutableStateOf(false) }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Create/match albums from USB folders",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Offloads each folder into a matching album instead of one fixed album",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = preserveFolders,
                    enabled = enabled,
                    onCheckedChange = onTogglePreserveFolders
                )
            }

            if (!preserveFolders) {
                val selectedTitle = albums.firstOrNull { it.id == selectedAlbumId }?.title
                    ?: "USB Import (auto-create)"
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = selectedTitle,
                        onValueChange = {},
                        readOnly = true,
                        enabled = enabled,
                        label = { Text("Destination Album") },
                        trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .clickable(enabled = enabled) { albumDropdownExpanded = true }
                    )
                    DropdownMenu(
                        expanded = albumDropdownExpanded,
                        onDismissRequest = { albumDropdownExpanded = false }
                    ) {
                        albums.forEach { album ->
                            DropdownMenuItem(
                                text = { Text(album.title) },
                                onClick = {
                                    albumDropdownExpanded = false
                                    onSelectAlbum(album.id)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceUsbFolderTab(
    state: UsbTransferUiState,
    onPickFolder: () -> Unit,
    onRescan: () -> Unit,
    onTogglePreserveFolders: (Boolean) -> Unit,
    onSelectAlbum: (String) -> Unit,
    onStartTransfer: () -> Unit,
    onCancelTransfer: () -> Unit
) {
    val busy = state.isScanningDeviceFolder || state.isTransferringDeviceFiles

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            DestinationOptionsCard(
                preserveFolders = state.preserveFolders,
                albums = state.albums,
                selectedAlbumId = state.selectedTargetAlbumId,
                enabled = !busy,
                onTogglePreserveFolders = onTogglePreserveFolders,
                onSelectAlbum = onSelectAlbum
            )
        }

        item {
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Step 1: Pick USB Drive, SD Card, or DCIM Folder",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    state.pickedFolderName?.let { folder ->
                        Text(
                            text = "Selected folder: $folder",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onPickFolder,
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.pickedFolderName == null) "Choose Folder" else "Change Folder")
                        }
                        if (state.pickedFolderName != null) {
                            OutlinedButton(
                                onClick = onRescan,
                                enabled = !busy
                            ) {
                                Text("Re-scan")
                            }
                        }
                    }

                    if (state.isScanningDeviceFolder) {
                        if (state.hashTotal > 0) {
                            LinearProgressIndicator(
                                progress = { state.hashCompleted.toFloat() / state.hashTotal.toFloat() },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "Hashing & checking ${state.hashCompleted}/${state.hashTotal}: ${state.currentScanFileName.orEmpty()}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = state.currentScanFileName ?: "Scanning folder...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        state.devicePreScanSummary?.let { summary ->
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Pre-scan Summary",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        val sizeText = LocalPhotoCleanupManager.formatStorageSize(summary.newBytes)
                        Text(
                            text = "${summary.totalFiles} total files · ${summary.alreadyInAlbumsCount} already in albums (skipped) · ${summary.newFilesCount} new files to transfer ($sizeText)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )

                        if (summary.newFilesCount > 0) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onStartTransfer,
                                    enabled = !state.isTransferringDeviceFiles && !state.isScanningDeviceFolder,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Filled.Upload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Transfer ${summary.newFilesCount} New File(s)")
                                }
                                if (state.isTransferringDeviceFiles) {
                                    OutlinedButton(onClick = onCancelTransfer) {
                                        Text("Cancel")
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = "All files in this folder are already backed up across your library.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                    }
                }
            }

            state.transferProgress?.let { prog ->
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = if (state.isTransferringDeviceFiles) "Step 2: Transferring..." else "Transfer Progress",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            val overallFrac = if (prog.total > 0) prog.completed.toFloat() / prog.total.toFloat() else 0f
                            LinearProgressIndicator(
                                progress = { overallFrac },
                                modifier = Modifier.fillMaxWidth()
                            )
                            val sentStr = LocalPhotoCleanupManager.formatStorageSize(prog.currentFileUploadedBytes)
                            val totStr = LocalPhotoCleanupManager.formatStorageSize(prog.currentFileTotalBytes)
                            Text(
                                text = "${prog.completed}/${prog.total} • ${prog.currentFileName} ($sentStr / $totStr)",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${prog.uploaded} uploaded · ${prog.deduplicated} skipped (409) · ${prog.failed} failed",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            state.lastDeviceTransferResult?.let { res ->
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "Transfer Complete",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Uploaded: ${res.uploaded} · Deduplicated: ${res.deduplicated} · Failed: ${res.failed} · Albums created: ${res.albumsCreated}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            if (summary.folderSummaries.isNotEmpty()) {
                item {
                    Text(
                        text = "Folders Breakdown",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(summary.folderSummaries, key = { it.albumTitle }) { folder ->
                    FolderSummaryRow(folder)
                }
            }
        }
    }
}

@Composable
private fun ServerUsbImportTab(
    state: UsbTransferUiState,
    onRefreshSources: () -> Unit,
    onSelectSource: (String) -> Unit,
    onTogglePreserveFolders: (Boolean) -> Unit,
    onSelectAlbum: (String) -> Unit,
    onScan: () -> Unit,
    onImport: () -> Unit
) {
    val busy = state.isLoadingServerSources || state.isScanningServerSource || state.isImportingServerSource

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            DestinationOptionsCard(
                preserveFolders = state.preserveFolders,
                albums = state.albums,
                selectedAlbumId = state.selectedTargetAlbumId,
                enabled = !busy,
                onTogglePreserveFolders = onTogglePreserveFolders,
                onSelectAlbum = onSelectAlbum
            )
        }

        if (state.isLoadingServerSources && state.serverSources.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
        } else if (!state.serverUsbMounted || state.serverSources.isEmpty()) {
            item {
                EmptyStateView(
                    title = if (state.serverUsbMounted) {
                        "No media drives found in ${state.serverUsbDir}"
                    } else {
                        "No server USB drive mounted"
                    },
                    subtitle = "Attach a USB drive or SD card to your Photobooth server (${state.serverUsbDir}) and tap Refresh.",
                    icon = Icons.Outlined.SdStorage,
                    actionLabel = "Refresh Server Mount",
                    onAction = onRefreshSources
                )
            }
        } else {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Mounted Sources (${state.serverUsbDir})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(onClick = onRefreshSources, enabled = !busy) {
                        Text("Refresh")
                    }
                }
            }

            items(state.serverSources, key = { it.source.ifBlank { "__root__" } }) { src ->
                val selected = state.selectedServerSource == src.source
                ElevatedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !busy) { onSelectSource(src.source) }
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RadioButton(
                            selected = selected,
                            onClick = { if (!busy) onSelectSource(src.source) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = src.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${src.mediaCount} media file(s) · ${LocalPhotoCleanupManager.formatStorageSize(src.totalBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (src.hasDcim) {
                            AssistChip(onClick = {}, label = { Text("DCIM") })
                        }
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onScan,
                        enabled = !busy && state.selectedServerSource != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (state.isScanningServerSource) "Scanning..." else "Scan Drive")
                    }
                    Button(
                        onClick = onImport,
                        enabled = !busy && state.selectedServerSource != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (state.isImportingServerSource) "Importing..." else "Import New")
                    }
                }
                if (state.isScanningServerSource || state.isImportingServerSource) {
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            state.serverScanResult?.let { scan ->
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Server USB Scan Summary",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${scan.totalFiles} total files · ${scan.alreadyInLibrary} already in albums (skipped) · ${scan.newFiles} new files (${LocalPhotoCleanupManager.formatStorageSize(scan.newBytes)})",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                if (scan.folders.isNotEmpty()) {
                    item {
                        Text(
                            text = "Destination Albums Preview",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(scan.folders, key = { it.albumTitle }) { folder ->
                        FolderSummaryRow(folder)
                    }
                }

                if (scan.sampleNew.isNotEmpty()) {
                    item {
                        Text(
                            text = "Sample New Files (${scan.sampleNew.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(scan.sampleNew, key = { it.relPath }) { sample ->
                        ListItem(
                            headlineContent = { Text(sample.filename, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text("${sample.albumTitle} · ${LocalPhotoCleanupManager.formatStorageSize(sample.size)}")
                            },
                            leadingContent = {
                                Icon(
                                    imageVector = if (sample.isVideo) Icons.Filled.Videocam else Icons.Filled.Image,
                                    contentDescription = null
                                )
                            }
                        )
                    }
                }
            }

            state.serverImportResult?.let { imp ->
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = "Server USB Import Complete",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Imported: ${imp.imported} · Skipped duplicates: ${imp.skippedDuplicates} · Failed: ${imp.failed} · Albums created: ${imp.albumsCreated}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderSummaryRow(folder: UsbFolderSummaryDto) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.albumTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${folder.total} total · ${folder.newCount} new",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                text = LocalPhotoCleanupManager.formatStorageSize(folder.newBytes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}
