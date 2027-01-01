package com.photobooth.client.ui.settings

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.photobooth.client.worker.LocalPhotoCleanupManager

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenDrawer: () -> Unit,
    onOpenDuplicates: () -> Unit = {},
    onOpenOrganize: () -> Unit = {},
    onOpenTrips: () -> Unit = {},
    onOpenUsbTransfer: () -> Unit = {},
    onSignedOut: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        viewModel.discoverNow()
    }

    var albumDropdownExpanded by remember { mutableStateOf(false) }
    var providerDropdownExpanded by remember { mutableStateOf(false) }
    var libraryFolderDropdownExpanded by remember { mutableStateOf(false) }

    var pendingBackupActionAfterPerm by remember { mutableStateOf<String?>(null) }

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
    ) { grants ->
        val mediaGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            grants[Manifest.permission.READ_MEDIA_IMAGES] == true ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_MEDIA_IMAGES
                ) == PackageManager.PERMISSION_GRANTED
        } else {
            grants[Manifest.permission.READ_EXTERNAL_STORAGE] == true ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
        }
        val action = pendingBackupActionAfterPerm
        pendingBackupActionAfterPerm = null
        if (mediaGranted) {
            when (action) {
                "manual_backup" -> viewModel.triggerManualBackup()
                "metadata_sync" -> viewModel.triggerMetadataSync(forceResyncAll = state.backupStats.metadataPendingCount == 0)
                else -> viewModel.setAutoBackupEnabled(true)
            }
        }
    }

    val deleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onDeleteConfirmationResult(result.resultCode == Activity.RESULT_OK)
    }

    var showCleanupConfirmDialog by remember { mutableStateOf(false) }
    var showFolderPickerDialog by remember { mutableStateOf(false) }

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
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.Filled.Menu, contentDescription = "Open menu")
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Server & Account
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Server & Account",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    state.username?.let { user ->
                        Text(
                            text = "Signed in as $user",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedTextField(
                        value = state.serverUrl,
                        onValueChange = viewModel::onServerUrlChanged,
                        label = { Text("Server Base URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = viewModel::saveServerUrl) {
                            Text("Save URL")
                        }
                        OutlinedButton(
                            onClick = { viewModel.logout(onSignedOut) },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Sign Out")
                        }
                    }
                }
            }

            // 1b. Network Discovery (LAN mDNS & Tailscale)
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto-Discovery (LAN & Tailscale)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (state.tailscaleActive) {
                                    "Tailscale VPN: Active"
                                } else {
                                    "Tailscale VPN: Inactive"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.tailscaleActive) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        Switch(
                            checked = state.autoDiscoveryEnabled,
                            onCheckedChange = viewModel::onAutoDiscoveryChanged
                        )
                    }

                    state.discoveryStatusText?.let { statusText ->
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    state.lastLanUrl?.let { lanUrl ->
                        Text(
                            text = "Remembered LAN: $lanUrl",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    state.lastTailscaleUrl?.let { tsUrl ->
                        Text(
                            text = "Remembered Tailscale: $tsUrl",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = state.tailscaleHostname,
                            onValueChange = viewModel::onTailscaleHostnameChanged,
                            label = { Text("Tailscale Hostname") },
                            placeholder = { Text("my-laptop.ts.net") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = state.serverPortInput,
                            onValueChange = viewModel::onServerPortChanged,
                            label = { Text("Port") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(96.dp)
                        )
                    }

                    OutlinedTextField(
                        value = state.tailscaleApiKeyInput,
                        onValueChange = viewModel::onTailscaleApiKeyChanged,
                        label = { Text("Tailscale API Key (optional)") },
                        supportingText = {
                            Text("Optional: discovers online Tailscale peers without setting a hostname")
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = viewModel::saveDiscoverySettings) {
                            Text("Save Discovery")
                        }
                        OutlinedButton(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= 37 &&
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.ACCESS_LOCAL_NETWORK
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                                } else {
                                    viewModel.discoverNow()
                                }
                            },
                            enabled = !state.isDiscovering
                        ) {
                            if (state.isDiscovering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(if (state.isDiscovering) "Discovering..." else "Discover Now")
                        }
                    }
                }
            }

            // 2. Original-Quality Camera Roll Auto-Backup
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Original-Quality Auto-Backup",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Streams raw bytes from MediaStore without recompression",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.backupSettings.autoBackupEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    permissionLauncher.launch(permissionsToRequest)
                                } else {
                                    viewModel.setAutoBackupEnabled(false)
                                }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Mirror mobile folders as albums")
                            Text(
                                text = "Camera → Camera Roll; other folders (e.g. WhatsApp Video) go to matching albums",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.backupSettings.mirrorFolderAlbums,
                            onCheckedChange = viewModel::setMirrorFolderAlbums
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            viewModel.loadDeviceFolders()
                            showFolderPickerDialog = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Folder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        val excludedCount = state.backupSettings.excludedFolderNames.size
                        Text(
                            if (excludedCount == 0) {
                                "Synced Folders: All mobile folders"
                            } else {
                                "Synced Folders: $excludedCount folder(s) excluded"
                            }
                        )
                    }

                    if (!state.backupSettings.mirrorFolderAlbums) {
                        // Target Album Selector (only used when Mirror Folders is off)
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = state.backupSettings.targetAlbumTitle ?: "Camera Roll (auto-create)",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Target Backup Album") },
                                trailingIcon = {
                                    Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { albumDropdownExpanded = true }
                            )
                            // Transparent click overlay for reliable dropdown trigger on readOnly field
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clickable { albumDropdownExpanded = true }
                            )
                            DropdownMenu(
                                expanded = albumDropdownExpanded,
                                onDismissRequest = { albumDropdownExpanded = false }
                            ) {
                                state.albums.forEach { album ->
                                    DropdownMenuItem(
                                        text = { Text(album.title) },
                                        onClick = {
                                            albumDropdownExpanded = false
                                            viewModel.setTargetAlbum(album)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Wi-Fi only (unmetered)", modifier = Modifier.weight(1f))
                        Switch(
                            checked = state.backupSettings.wifiOnly,
                            onCheckedChange = viewModel::setWifiOnly
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Only while charging", modifier = Modifier.weight(1f))
                        Switch(
                            checked = state.backupSettings.requiresCharging,
                            onCheckedChange = viewModel::setRequiresCharging
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("USB Transfer on USB connect")
                            Text(
                                text = state.usbState.statusLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (state.usbState.activeUsbServerUrl != null) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        Switch(
                            checked = state.backupSettings.usbTransferEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled) {
                                    viewModel.setUsbTransferEnabled(true)
                                } else {
                                    viewModel.setUsbTransferEnabled(false)
                                }
                            }
                        )
                    }

                    if (state.backupSettings.usbTransferEnabled) {
                        val port = state.serverPortInput.toIntOrNull() ?: 3000
                        val adbCmd = "adb reverse tcp:$port tcp:$port"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = onOpenUsbTransfer,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Filled.Usb, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("USB Transfer")
                            }
                            OutlinedButton(
                                onClick = viewModel::triggerUsbTransferNow,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Sync via USB")
                            }
                            IconButton(
                                onClick = {
                                    val cm = context.getSystemService(ClipboardManager::class.java)
                                    cm?.setPrimaryClip(ClipData.newPlainText("adb reverse", adbCmd))
                                    viewModel.notifyMessage("Copied: $adbCmd")
                                }
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = "Copy ADB command")
                            }
                        }
                        Text(
                            text = "Over USB cable: enable USB Tethering or run '$adbCmd' on your PC (works even with Wi-Fi off).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Categorize spam after backup")
                            Text(
                                text = "Automatically triggers spam scan after uploading new items",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = state.backupSettings.autoSpamScanAfterBackup,
                            onCheckedChange = viewModel::setAutoSpamScanAfterBackup
                        )
                    }

                    HorizontalDivider()

                    Text(
                        text = "Status: ${if (state.backupSettings.syncPaused) "Sync paused" else state.backupProgress.stateLabel}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                    if (!state.backupSettings.syncPaused && state.backupProgress.isRunning) {
                        if (state.backupProgress.total > 0) {
                            LinearProgressIndicator(
                                progress = {
                                    state.backupProgress.completed.toFloat() / state.backupProgress.total.toFloat()
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        state.backupProgress.currentFile?.let { file ->
                            Text(
                                text = file,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Text(
                        text = "Synced: ${state.backupStats.uploadedCount} uploaded • " +
                            "${state.backupStats.deduplicatedCount} deduplicated (409) • " +
                            "${state.backupStats.failedCount} failed • " +
                            "${state.backupStats.skippedCount} >4GB",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text(
                        text = "Metadata-only sync: ${state.backupStats.metadataPendingCount} pending" +
                            if (state.metadataSyncProgress.stateLabel != "Idle") {
                                " • ${state.metadataSyncProgress.stateLabel}"
                            } else {
                                ""
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!state.backupSettings.syncPaused && state.metadataSyncProgress.isRunning && state.metadataSyncProgress.total > 0) {
                        LinearProgressIndicator(
                            progress = {
                                state.metadataSyncProgress.completed.toFloat() / state.metadataSyncProgress.total.toFloat()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        fun runWithMediaPermissions(action: String, block: () -> Unit) {
                            val needsMediaLocation = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.ACCESS_MEDIA_LOCATION
                                ) != PackageManager.PERMISSION_GRANTED
                            val needsMediaRead = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.READ_MEDIA_IMAGES
                                ) != PackageManager.PERMISSION_GRANTED ||
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.READ_MEDIA_VIDEO
                                    ) != PackageManager.PERMISSION_GRANTED
                            } else {
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.READ_EXTERNAL_STORAGE
                                ) != PackageManager.PERMISSION_GRANTED
                            }
                            if (needsMediaRead || needsMediaLocation) {
                                pendingBackupActionAfterPerm = action
                                permissionLauncher.launch(permissionsToRequest)
                            } else {
                                block()
                            }
                        }

                        Button(onClick = {
                            runWithMediaPermissions("manual_backup") {
                                viewModel.triggerManualBackup()
                            }
                        }) {
                            Icon(Icons.Filled.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Back Up Now")
                        }

                        val anySyncRunning = state.backupProgress.isRunning || state.metadataSyncProgress.isRunning
                        if (state.backupSettings.syncPaused) {
                            OutlinedButton(onClick = viewModel::resumeSync) {
                                Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Resume Sync")
                            }
                        } else if (anySyncRunning || state.backupSettings.autoBackupEnabled) {
                            OutlinedButton(onClick = viewModel::pauseSync) {
                                Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Pause Sync")
                            }
                        }

                        if (state.backupStats.totalSyncedCount > 0) {
                            OutlinedButton(onClick = {
                                runWithMediaPermissions("metadata_sync") {
                                    viewModel.triggerMetadataSync(
                                        forceResyncAll = state.backupStats.metadataPendingCount == 0
                                    )
                                }
                            }) {
                                Text(
                                    if (state.backupStats.metadataPendingCount > 0) {
                                        "Sync Metadata (${state.backupStats.metadataPendingCount})"
                                    } else {
                                        "Re-sync Metadata"
                                    }
                                )
                            }
                            OutlinedButton(onClick = { showCleanupConfirmDialog = true }) {
                                Icon(Icons.Filled.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "Clean Up (${LocalPhotoCleanupManager.formatStorageSize(state.backupStats.uploadedSizeBytes)})"
                                )
                            }
                        }
                        if (state.backupStats.failedCount > 0) {
                            OutlinedButton(onClick = viewModel::retryFailedBackups) {
                                Text("Retry Failed")
                            }
                        }
                        if (state.backupStats.totalSyncedCount > 0) {
                            TextButton(onClick = viewModel::resetBackupHistory) {
                                Text("Reset Sync History")
                            }
                        }
                    }
                }
            }

            // 3. Library Scanner
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Server Library Scanner",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )

                    state.librarySettings?.let { lib ->
                        if (lib.folders.isNotEmpty()) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedTextField(
                                    value = lib.folder.ifBlank { lib.libraryRoot.ifBlank { "Default root" } },
                                    onValueChange = {},
                                    readOnly = true,
                                    label = { Text("Library Subfolder") },
                                    trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .clickable { libraryFolderDropdownExpanded = true }
                                )
                                DropdownMenu(
                                    expanded = libraryFolderDropdownExpanded,
                                    onDismissRequest = { libraryFolderDropdownExpanded = false }
                                ) {
                                    lib.folders.forEach { folder ->
                                        DropdownMenuItem(
                                            text = { Text("${folder.name} (${folder.imageCount})") },
                                            onClick = {
                                                libraryFolderDropdownExpanded = false
                                                viewModel.updateLibraryFolder(folder.relativePath)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    state.scanJob?.let { job ->
                        Text(
                            text = "Scan status: ${job.status} • seen ${job.seen}/${job.total} • indexed ${job.indexed}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (job.active) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }

                    state.spamScanSummary?.let { summary ->
                        val unscannedNote = if (summary.unscannedFaces > 0) {
                            " • ${summary.unscannedFaces} unscanned faces"
                        } else {
                            ""
                        }
                        Text(
                            text = "Spam scan: ${summary.scanned} checked • ${summary.spamCount} spam (${summary.newlyFlagged} new)$unscannedNote",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (state.isScanningSpam) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Button(onClick = { viewModel.triggerScan() }) {
                            Icon(Icons.Filled.FolderCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Trigger Server Scan")
                        }
                        OutlinedButton(
                            onClick = viewModel::triggerSpamScan,
                            enabled = !state.isScanningSpam
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ManageSearch,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.isScanningSpam) "Scanning Spam..." else "Categorize Spam")
                        }
                    }

                    HorizontalDivider()

                    Text(
                        text = "Library Tools",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(onClick = onOpenDuplicates) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Duplicate Check")
                        }
                        OutlinedButton(onClick = onOpenOrganize) {
                            Icon(Icons.Filled.AutoAwesomeMotion, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Auto-Organize")
                        }
                        OutlinedButton(onClick = onOpenTrips) {
                            Icon(Icons.Filled.Luggage, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Trips")
                        }
                    }
                }
            }

            // 4. AI Inference Settings
            state.aiSettings?.let { ai ->
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "AI Vision Inference",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )

                        Box(modifier = Modifier.fillMaxWidth()) {
                            val selectedLabel = state.aiProviders.firstOrNull { it.id == ai.provider }?.label
                                ?: ai.provider
                            OutlinedTextField(
                                value = selectedLabel,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Provider") },
                                trailingIcon = { Icon(Icons.Filled.ArrowDropDown, contentDescription = null) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .clickable { providerDropdownExpanded = true }
                            )
                            DropdownMenu(
                                expanded = providerDropdownExpanded,
                                onDismissRequest = { providerDropdownExpanded = false }
                            ) {
                                state.aiProviders.forEach { p ->
                                    DropdownMenuItem(
                                        text = { Text(p.label) },
                                        onClick = {
                                            providerDropdownExpanded = false
                                            viewModel.updateLocalAISettings {
                                                it.copy(
                                                    provider = p.id,
                                                    baseUrl = p.defaultBaseUrl.ifBlank { it.baseUrl },
                                                    model = p.defaultModel.ifBlank { it.model }
                                                )
                                            }
                                        }
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = ai.baseUrl,
                            onValueChange = { url ->
                                viewModel.updateLocalAISettings { it.copy(baseUrl = url) }
                            },
                            label = { Text("Inference Base URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = ai.model,
                            onValueChange = { model ->
                                viewModel.updateLocalAISettings { it.copy(model = model) }
                            },
                            label = { Text("Vision Model") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = state.aiApiKeyInput,
                            onValueChange = viewModel::onAIApiKeyChanged,
                            label = {
                                Text(if (ai.hasApiKey) "API Key (saved — leave blank to keep)" else "API Key (optional)")
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        state.aiProbeResult?.let { probe ->
                            Text(
                                text = if (probe.ok) {
                                    "Reachable! Models: ${probe.models.joinToString(", ").ifBlank { "default" }}"
                                } else {
                                    "Probe failed: ${probe.error}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (probe.ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = viewModel::testAIConnection,
                                enabled = !state.isTestingAI
                            ) {
                                if (state.isTestingAI) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("Test AI")
                                }
                            }
                            Button(
                                onClick = viewModel::saveAISettings,
                                enabled = !state.isSavingAI
                            ) {
                                if (state.isSavingAI) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("Save AI Settings")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCleanupConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showCleanupConfirmDialog = false },
            title = { Text("Clean up uploaded photos?") },
            text = {
                Text(
                    "Remove ${state.backupStats.totalSyncedCount} already-uploaded photo(s) from your phone " +
                        "(${LocalPhotoCleanupManager.formatStorageSize(state.backupStats.uploadedSizeBytes)})? " +
                        "The copies on your Photobooth server will remain intact."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showCleanupConfirmDialog = false
                    viewModel.requestCleanUpUploaded()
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

    if (showFolderPickerDialog) {
        val excludedLower = state.backupSettings.excludedFolderNames.map { it.lowercase() }.toSet()
        AlertDialog(
            onDismissRequest = { showFolderPickerDialog = false },
            title = { Text("Select Folders to Sync") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = viewModel::selectAllFoldersForSync) {
                            Text("All Folders")
                        }
                        TextButton(onClick = viewModel::selectCameraOnlyForSync) {
                            Text("Camera Only")
                        }
                    }
                    if (state.deviceFolders.isEmpty()) {
                        Text(
                            text = "No folders found yet. Grant media access or enable Auto-Backup first.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        state.deviceFolders.forEach { folder ->
                            val enabled = folder.lowercase() !in excludedLower
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { viewModel.toggleFolderSync(folder, !enabled) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = enabled,
                                    onCheckedChange = { checked ->
                                        viewModel.toggleFolderSync(folder, checked)
                                    }
                                )
                                Text(text = folder, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFolderPickerDialog = false }) {
                    Text("Done")
                }
            }
        )
    }
}
