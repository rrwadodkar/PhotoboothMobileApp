package com.photobooth.client.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.FamilyRestroom
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.SubcomposeAsyncImage
import com.photobooth.client.data.api.dto.FaceClusterDto
import com.photobooth.client.data.api.dto.PersonDto
import com.photobooth.client.ui.common.EmptyStateView

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeopleScreen(
    viewModel: PeopleViewModel,
    onOpenDrawer: () -> Unit,
    onPersonClick: (String) -> Unit,
    onFamilyClick: (String) -> Unit,
    onFamilyGroupClick: (String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showCreatePersonDialog by remember { mutableStateOf(false) }
    var showCreateFamilyDialog by remember { mutableStateOf(false) }
    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var assignClusterTarget by remember { mutableStateOf<FaceClusterDto?>(null) }

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("People & Families") },
                navigationIcon = {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.Filled.Menu, contentDescription = "Open menu")
                    }
                },
                actions = {
                    if (selectedTab == 1) {
                        IconButton(
                            onClick = viewModel::matchUnidentifiedFaces,
                            enabled = !state.isMatching
                        ) {
                            Icon(Icons.Filled.AutoAwesome, contentDescription = "Auto-match faces")
                        }
                    }
                    IconButton(onClick = viewModel::refreshAll) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                }
            )
        },
        floatingActionButton = {
            when (selectedTab) {
                0 -> FloatingActionButton(onClick = { showCreatePersonDialog = true }) {
                    Icon(Icons.Filled.PersonAdd, contentDescription = "Add person")
                }
                2 -> FloatingActionButton(onClick = { showCreateFamilyDialog = true }) {
                    Icon(Icons.Filled.GroupAdd, contentDescription = "Add family")
                }
                3 -> FloatingActionButton(onClick = { showCreateGroupDialog = true }) {
                    Icon(Icons.Filled.Add, contentDescription = "Add family group")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("People") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Clusters") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Families") })
                Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }, text = { Text("Groups") })
            }

            if (state.isLoading && state.people.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else {
                when (selectedTab) {
                    0 -> PeopleGridTab(
                        people = state.people,
                        avatarUrlProvider = viewModel.mediaUrlBuilder::personAvatarUrl,
                        onPersonClick = onPersonClick,
                        onCreateClick = { showCreatePersonDialog = true }
                    )

                    1 -> ClustersTab(
                        clusters = state.clusters,
                        faceCropUrlProvider = viewModel.mediaUrlBuilder::faceCropUrl,
                        onAssignCluster = { assignClusterTarget = it },
                        onMatchAll = viewModel::matchUnidentifiedFaces
                    )

                    2 -> FamiliesTab(
                        families = state.families,
                        avatarUrlProvider = viewModel.mediaUrlBuilder::personAvatarUrl,
                        onFamilyClick = onFamilyClick,
                        onCreateClick = { showCreateFamilyDialog = true }
                    )

                    3 -> FamilyGroupsTab(
                        groups = state.familyGroups,
                        onGroupClick = onFamilyGroupClick,
                        onCreateClick = { showCreateGroupDialog = true }
                    )
                }
            }
        }
    }

    if (showCreatePersonDialog) {
        SingleNameDialog(
            title = "Add Person",
            label = "Name",
            onDismiss = { showCreatePersonDialog = false },
            onConfirm = { name ->
                showCreatePersonDialog = false
                viewModel.createPerson(name)
            }
        )
    }

    if (showCreateFamilyDialog) {
        CreateFamilyDialog(
            people = state.people,
            onDismiss = { showCreateFamilyDialog = false },
            onConfirm = { name, desc, memberIds ->
                showCreateFamilyDialog = false
                viewModel.createFamily(name, desc, memberIds)
            }
        )
    }

    if (showCreateGroupDialog) {
        CreateFamilyGroupDialog(
            families = state.families,
            onDismiss = { showCreateGroupDialog = false },
            onConfirm = { name, desc, familyIds ->
                showCreateGroupDialog = false
                viewModel.createFamilyGroup(name, desc, familyIds)
            }
        )
    }

    assignClusterTarget?.let { cluster ->
        AssignClusterDialog(
            cluster = cluster,
            people = state.people,
            faceCropUrlProvider = viewModel.mediaUrlBuilder::faceCropUrl,
            onDismiss = { assignClusterTarget = null },
            onAssignExisting = { personId ->
                assignClusterTarget = null
                val faceIds = cluster.faces.map { it.id }
                viewModel.assignClusterToPerson(faceIds, personId)
            },
            onCreateAndAssign = { newName ->
                assignClusterTarget = null
                val faceIds = cluster.faces.map { it.id }
                viewModel.createPersonAndAssignCluster(newName, faceIds)
            }
        )
    }
}

@Composable
private fun PeopleGridTab(
    people: List<PersonDto>,
    avatarUrlProvider: (String) -> String,
    onPersonClick: (String) -> Unit,
    onCreateClick: () -> Unit
) {
    if (people.isEmpty()) {
        EmptyStateView(
            title = "No people yet",
            subtitle = "Add people or tag faces in the photo viewer to organize your library.",
            icon = Icons.Outlined.Face,
            actionLabel = "Add Person",
            onAction = onCreateClick
        )
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(people, key = { it.id }) { person ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onPersonClick(person.id) }
                    .padding(6.dp)
            ) {
                PersonAvatar(
                    name = person.name,
                    avatarUrl = avatarUrlProvider(person.id),
                    sizeDp = 76
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = person.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun PersonAvatar(
    name: String,
    avatarUrl: String,
    sizeDp: Int = 56
) {
    val initials = name.trim()
        .split(" ")
        .filter { it.isNotEmpty() }
        .take(2)
        .joinToString("") { it.first().uppercaseChar().toString() }
        .ifEmpty { "?" }

    SubcomposeAsyncImage(
        model = avatarUrl,
        contentDescription = name,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        error = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initials,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    )
}

@Composable
private fun ClustersTab(
    clusters: List<FaceClusterDto>,
    faceCropUrlProvider: (String) -> String,
    onAssignCluster: (FaceClusterDto) -> Unit,
    onMatchAll: () -> Unit
) {
    if (clusters.isEmpty()) {
        EmptyStateView(
            title = "No unidentified face clusters",
            subtitle = "Unidentified faces detected in your library will group here for 1-tap naming.",
            icon = Icons.Outlined.Face,
            actionLabel = "Run Auto-Match",
            onAction = onMatchAll
        )
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(clusters, key = { it.id }) { cluster ->
            ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val sampleId = cluster.sampleFace?.id
                        SubcomposeAsyncImage(
                            model = sampleId?.let(faceCropUrlProvider),
                            contentDescription = "Cluster sample",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${cluster.count} similar face(s)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Assign all faces in this cluster to a person",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(onClick = { onAssignCluster(cluster) }) {
                            Text("Name")
                        }
                    }

                    if (cluster.faces.size > 1) {
                        Spacer(modifier = Modifier.height(10.dp))
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(cluster.faces.take(8), key = { it.id }) { face ->
                                SubcomposeAsyncImage(
                                    model = faceCropUrlProvider(face.id),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FamiliesTab(
    families: List<com.photobooth.client.data.api.dto.FamilyDto>,
    avatarUrlProvider: (String) -> String,
    onFamilyClick: (String) -> Unit,
    onCreateClick: () -> Unit
) {
    if (families.isEmpty()) {
        EmptyStateView(
            title = "No families yet",
            subtitle = "Group related people into a family to view all their photos together.",
            icon = Icons.Outlined.FamilyRestroom,
            actionLabel = "Create Family",
            onAction = onCreateClick
        )
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(families, key = { it.id }) { family ->
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onFamilyClick(family.id) }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = family.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (family.description.isNotBlank()) {
                        Text(
                            text = family.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        family.members.take(5).forEach { member ->
                            PersonAvatar(
                                name = member.name,
                                avatarUrl = avatarUrlProvider(member.id),
                                sizeDp = 36
                            )
                        }
                        Text(
                            text = "${family.members.size} member(s)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FamilyGroupsTab(
    groups: List<com.photobooth.client.data.api.dto.FamilyGroupDto>,
    onGroupClick: (String) -> Unit,
    onCreateClick: () -> Unit
) {
    if (groups.isEmpty()) {
        EmptyStateView(
            title = "No family groups yet",
            subtitle = "Combine multiple families into an extended family group.",
            icon = Icons.Outlined.Groups,
            actionLabel = "Create Group",
            onAction = onCreateClick
        )
        return
    }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(groups, key = { it.id }) { group ->
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onGroupClick(group.id) }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = group.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (group.description.isNotBlank()) {
                        Text(
                            text = group.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "${group.families.size} family/families: " +
                            group.families.joinToString(", ") { it.name }.ifBlank { "None" },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun SingleNameDialog(
    title: String,
    label: String,
    initialValue: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun CreateFamilyDialog(
    people: List<PersonDto>,
    onDismiss: () -> Unit,
    onConfirm: (String, String, List<String>) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Family") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Family Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text("Description") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (people.isNotEmpty()) {
                    Text("Members", style = MaterialTheme.typography.labelLarge)
                    LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
                        items(people, key = { it.id }) { p ->
                            val checked = p.id in selected
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (checked) selected.remove(p.id) else selected.add(p.id)
                                    }
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        if (checked) selected.remove(p.id) else selected.add(p.id)
                                    }
                                )
                                Text(p.name)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(name, desc, selected.toList()) }, enabled = name.isNotBlank()) {
                Text("Create")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CreateFamilyGroupDialog(
    families: List<com.photobooth.client.data.api.dto.FamilyDto>,
    onDismiss: () -> Unit,
    onConfirm: (String, String, List<String>) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Family Group") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Group Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text("Description") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (families.isNotEmpty()) {
                    Text("Families", style = MaterialTheme.typography.labelLarge)
                    LazyColumn(modifier = Modifier.heightIn(max = 180.dp)) {
                        items(families, key = { it.id }) { f ->
                            val checked = f.id in selected
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (checked) selected.remove(f.id) else selected.add(f.id)
                                    }
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        if (checked) selected.remove(f.id) else selected.add(f.id)
                                    }
                                )
                                Text(f.name)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(name, desc, selected.toList()) }, enabled = name.isNotBlank()) {
                Text("Create")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AssignClusterDialog(
    cluster: FaceClusterDto,
    people: List<PersonDto>,
    faceCropUrlProvider: (String) -> String,
    onDismiss: () -> Unit,
    onAssignExisting: (String) -> Unit,
    onCreateAndAssign: (String) -> Unit
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Assign ${cluster.count} face(s)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                cluster.sampleFace?.id?.let { sampleId ->
                    SubcomposeAsyncImage(
                        model = faceCropUrlProvider(sampleId),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .align(Alignment.CenterHorizontally)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("New person") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onCreateAndAssign(newName) },
                        enabled = newName.isNotBlank()
                    ) {
                        Text("Add")
                    }
                }
                LazyColumn(modifier = Modifier.heightIn(max = 200.dp)) {
                    items(people, key = { it.id }) { person ->
                        ListItem(
                            headlineContent = { Text(person.name) },
                            modifier = Modifier.clickable { onAssignExisting(person.id) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
