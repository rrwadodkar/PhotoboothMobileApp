package com.photobooth.client.ui.people

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.photobooth.client.ui.common.EmptyStateView
import com.photobooth.client.ui.common.StaggeredPhotoTile

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonDetailScreen(
    personId: String,
    viewModel: PeopleViewModel,
    onBack: () -> Unit,
    onPhotoClick: (Int) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showRenameDialog by remember { mutableStateOf(false) }

    val enrollPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.enrollPersonFaces(personId, uris)
        }
    }

    LaunchedEffect(personId) {
        viewModel.loadPersonDetail(personId)
    }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    val person = state.selectedPerson
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(person?.name ?: "Person") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showRenameDialog = true }) {
                        Icon(Icons.Filled.Edit, contentDescription = "Rename")
                    }
                    IconButton(onClick = { viewModel.deletePerson(personId, onBack) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete")
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    enrollPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                icon = { Icon(Icons.Filled.AddAPhoto, contentDescription = null) },
                text = { Text("Enroll Faces") }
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
                state.isLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                state.selectedPersonPhotos.isEmpty() -> EmptyStateView(
                    title = "No tagged photos yet",
                    subtitle = "Tap Enroll Faces to import reference portraits and auto-match across your library."
                )
                else -> {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Adaptive(minSize = 140.dp),
                        contentPadding = PaddingValues(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalItemSpacing = 8.dp,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.selectedPersonPhotos, key = { it.id }) { photo ->
                            StaggeredPhotoTile(
                                photo = photo,
                                thumbUrl = viewModel.mediaUrlBuilder.photoThumbUrl(photo.id),
                                onClick = {
                                    val idx = viewModel.openPhotosInViewer(state.selectedPersonPhotos, photo.id)
                                    onPhotoClick(idx)
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRenameDialog && person != null) {
        SingleNameDialog(
            title = "Rename Person",
            label = "Name",
            initialValue = person.name,
            onDismiss = { showRenameDialog = false },
            onConfirm = { newName ->
                showRenameDialog = false
                viewModel.renamePerson(personId, newName)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyDetailScreen(
    familyId: String,
    viewModel: PeopleViewModel,
    onBack: () -> Unit,
    onPhotoClick: (Int) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val detail = state.selectedFamilyDetail
    var showAddMember by remember { mutableStateOf(false) }

    LaunchedEffect(familyId) {
        viewModel.loadFamilyDetail(familyId)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(detail?.family?.name ?: "Family") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showAddMember = true }) {
                        Icon(Icons.Filled.PersonAdd, contentDescription = "Add member")
                    }
                    IconButton(onClick = { viewModel.deleteFamily(familyId, onBack) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete family")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            detail?.family?.members?.let { members ->
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(members, key = { it.id }) { member ->
                        InputChip(
                            selected = true,
                            onClick = { viewModel.removeFamilyMember(familyId, member.id) },
                            label = { Text("${member.name} ×") }
                        )
                    }
                }
            }

            val photos = detail?.photos.orEmpty()
            if (state.isLoading && photos.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (photos.isEmpty()) {
                EmptyStateView(
                    title = "No family photos yet",
                    subtitle = "Add members or tag family members in photos to see their combined feed."
                )
            } else {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Adaptive(minSize = 140.dp),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalItemSpacing = 8.dp,
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(photos, key = { it.id }) { photo ->
                        StaggeredPhotoTile(
                            photo = photo,
                            thumbUrl = viewModel.mediaUrlBuilder.photoThumbUrl(photo.id),
                            onClick = {
                                val idx = viewModel.openPhotosInViewer(photos, photo.id)
                                onPhotoClick(idx)
                            }
                        )
                    }
                }
            }
        }
    }

    if (showAddMember) {
        val currentIds = detail?.family?.memberIds.orEmpty().toSet()
        val candidates = state.people.filterNot { it.id in currentIds }
        AlertDialog(
            onDismissRequest = { showAddMember = false },
            title = { Text("Add Family Member") },
            text = {
                if (candidates.isEmpty()) {
                    Text("All people are already in this family.")
                } else {
                    Column {
                        candidates.forEach { p ->
                            TextButton(
                                onClick = {
                                    showAddMember = false
                                    viewModel.addFamilyMember(familyId, p.id)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(p.name, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddMember = false }) { Text("Close") }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FamilyGroupDetailScreen(
    groupId: String,
    viewModel: PeopleViewModel,
    onBack: () -> Unit,
    onPhotoClick: (Int) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val detail = state.selectedFamilyGroupDetail
    var showAddFamily by remember { mutableStateOf(false) }

    LaunchedEffect(groupId) {
        viewModel.loadFamilyGroupDetail(groupId)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(detail?.group?.name ?: "Family Group") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showAddFamily = true }) {
                        Icon(Icons.Filled.PersonAdd, contentDescription = "Add family")
                    }
                    IconButton(onClick = { viewModel.deleteFamilyGroup(groupId, onBack) }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete group")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            detail?.group?.families?.let { families ->
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(families, key = { it.id }) { fam ->
                        InputChip(
                            selected = true,
                            onClick = { viewModel.removeFamilyFromGroup(groupId, fam.id) },
                            label = { Text("${fam.name} ×") }
                        )
                    }
                }
            }

            val photos = detail?.photos.orEmpty()
            if (state.isLoading && photos.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (photos.isEmpty()) {
                EmptyStateView(
                    title = "No group photos yet",
                    subtitle = "Link families to browse extended household photos here."
                )
            } else {
                LazyVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Adaptive(minSize = 140.dp),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalItemSpacing = 8.dp,
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(photos, key = { it.id }) { photo ->
                        StaggeredPhotoTile(
                            photo = photo,
                            thumbUrl = viewModel.mediaUrlBuilder.photoThumbUrl(photo.id),
                            onClick = {
                                val idx = viewModel.openPhotosInViewer(photos, photo.id)
                                onPhotoClick(idx)
                            }
                        )
                    }
                }
            }
        }
    }

    if (showAddFamily) {
        val currentIds = detail?.group?.familyIds.orEmpty().toSet()
        val candidates = state.families.filterNot { it.id in currentIds }
        AlertDialog(
            onDismissRequest = { showAddFamily = false },
            title = { Text("Add Family to Group") },
            text = {
                if (candidates.isEmpty()) {
                    Text("All families are already in this group.")
                } else {
                    Column {
                        candidates.forEach { f ->
                            TextButton(
                                onClick = {
                                    showAddFamily = false
                                    viewModel.addFamilyToGroup(groupId, f.id)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(f.name, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAddFamily = false }) { Text("Close") }
            }
        )
    }
}
