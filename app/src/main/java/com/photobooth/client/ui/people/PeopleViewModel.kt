package com.photobooth.client.ui.people

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.photobooth.client.data.api.MediaUrlBuilder
import com.photobooth.client.data.api.dto.*
import com.photobooth.client.data.repository.ApiErrorParser
import com.photobooth.client.data.repository.PeopleRepository
import com.photobooth.client.ui.common.PhotoSessionHolder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PeopleUiState(
    val people: List<PersonDto> = emptyList(),
    val clusters: List<FaceClusterDto> = emptyList(),
    val families: List<FamilyDto> = emptyList(),
    val familyGroups: List<FamilyGroupDto> = emptyList(),
    val selectedPerson: PersonDto? = null,
    val selectedPersonPhotos: List<PhotoDto> = emptyList(),
    val selectedFamilyDetail: FamilyDetailResponse? = null,
    val selectedFamilyGroupDetail: FamilyGroupDetailResponse? = null,
    val isLoading: Boolean = false,
    val isMatching: Boolean = false,
    val snackbarMessage: String? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class PeopleViewModel @Inject constructor(
    private val peopleRepository: PeopleRepository,
    private val photoSessionHolder: PhotoSessionHolder,
    val mediaUrlBuilder: MediaUrlBuilder,
    private val errorParser: ApiErrorParser
) : ViewModel() {

    private val _uiState = MutableStateFlow(PeopleUiState())
    val uiState: StateFlow<PeopleUiState> = _uiState.asStateFlow()

    init {
        refreshAll()
    }

    fun refreshAll() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            peopleRepository.listPeople().onSuccess { people ->
                _uiState.update { it.copy(people = people) }
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = errorParser.messageFrom(err)) }
            }
            peopleRepository.getFaceClusters().onSuccess { clusters ->
                _uiState.update { it.copy(clusters = clusters) }
            }
            peopleRepository.listFamilies().onSuccess { families ->
                _uiState.update { it.copy(families = families) }
            }
            peopleRepository.listFamilyGroups().onSuccess { groups ->
                _uiState.update { it.copy(familyGroups = groups) }
            }
            _uiState.update { it.copy(isLoading = false) }
        }
    }

    fun createPerson(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            peopleRepository.createPerson(name)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Added $name") }
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun renamePerson(personId: String, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            peopleRepository.renamePerson(personId, name)
                .onSuccess { updated ->
                    _uiState.update { state ->
                        state.copy(
                            selectedPerson = if (state.selectedPerson?.id == personId) updated else state.selectedPerson,
                            snackbarMessage = "Renamed to ${updated.name}"
                        )
                    }
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun deletePerson(personId: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            peopleRepository.deletePerson(personId)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Person deleted") }
                    refreshAll()
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun loadPersonDetail(personId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val person = _uiState.value.people.firstOrNull { it.id == personId }
                ?: peopleRepository.listPeople().getOrNull()?.firstOrNull { it.id == personId }
            peopleRepository.getPhotosByPerson(personId)
                .onSuccess { photos ->
                    photoSessionHolder.setPhotos(photos)
                    _uiState.update {
                        it.copy(
                            selectedPerson = person,
                            selectedPersonPhotos = photos,
                            isLoading = false
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun enrollPersonFaces(personId: String, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isMatching = true) }
            peopleRepository.enrollFaces(personId, uris)
                .onSuccess { res ->
                    _uiState.update {
                        it.copy(
                            isMatching = false,
                            snackbarMessage = "Enrolled ${res.facesEnrolled} face(s), matched ${res.autoMatched}"
                        )
                    }
                    loadPersonDetail(personId)
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isMatching = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun assignClusterToPerson(faceIds: List<String>, personId: String) {
        viewModelScope.launch {
            peopleRepository.assignFaceCluster(personId, faceIds)
                .onSuccess { res ->
                    _uiState.update {
                        it.copy(snackbarMessage = "Assigned ${res.assigned}, auto-matched ${res.autoMatched}")
                    }
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun createPersonAndAssignCluster(name: String, faceIds: List<String>) {
        if (name.isBlank()) return
        viewModelScope.launch {
            peopleRepository.createPerson(name)
                .onSuccess { person ->
                    assignClusterToPerson(faceIds, person.id)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun matchUnidentifiedFaces() {
        viewModelScope.launch {
            _uiState.update { it.copy(isMatching = true) }
            peopleRepository.matchUnidentifiedFaces()
                .onSuccess { matched ->
                    _uiState.update {
                        it.copy(isMatching = false, snackbarMessage = "Auto-matched $matched face(s)")
                    }
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isMatching = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    // --- Families ---
    fun createFamily(name: String, description: String, personIds: List<String>) {
        if (name.isBlank()) return
        viewModelScope.launch {
            peopleRepository.createFamily(name, description, personIds)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Family created") }
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun loadFamilyDetail(familyId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            peopleRepository.getFamilyDetail(familyId)
                .onSuccess { detail ->
                    photoSessionHolder.setPhotos(detail.photos)
                    _uiState.update {
                        it.copy(selectedFamilyDetail = detail, isLoading = false)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun addFamilyMember(familyId: String, personId: String) {
        viewModelScope.launch {
            peopleRepository.addFamilyMember(familyId, personId)
                .onSuccess {
                    loadFamilyDetail(familyId)
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun removeFamilyMember(familyId: String, personId: String) {
        viewModelScope.launch {
            peopleRepository.removeFamilyMember(familyId, personId)
                .onSuccess {
                    loadFamilyDetail(familyId)
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun deleteFamily(familyId: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            peopleRepository.deleteFamily(familyId)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Family deleted") }
                    refreshAll()
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    // --- Family Groups ---
    fun createFamilyGroup(name: String, description: String, familyIds: List<String>) {
        if (name.isBlank()) return
        viewModelScope.launch {
            peopleRepository.createFamilyGroup(name, description, familyIds)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Family group created") }
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun loadFamilyGroupDetail(groupId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            peopleRepository.getFamilyGroupDetail(groupId)
                .onSuccess { detail ->
                    photoSessionHolder.setPhotos(detail.photos)
                    _uiState.update {
                        it.copy(selectedFamilyGroupDetail = detail, isLoading = false)
                    }
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isLoading = false, snackbarMessage = errorParser.messageFrom(err))
                    }
                }
        }
    }

    fun addFamilyToGroup(groupId: String, familyId: String) {
        viewModelScope.launch {
            peopleRepository.addFamilyToGroup(groupId, familyId)
                .onSuccess {
                    loadFamilyGroupDetail(groupId)
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun removeFamilyFromGroup(groupId: String, familyId: String) {
        viewModelScope.launch {
            peopleRepository.removeFamilyFromGroup(groupId, familyId)
                .onSuccess {
                    loadFamilyGroupDetail(groupId)
                    refreshAll()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun deleteFamilyGroup(groupId: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            peopleRepository.deleteFamilyGroup(groupId)
                .onSuccess {
                    _uiState.update { it.copy(snackbarMessage = "Family group deleted") }
                    refreshAll()
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(snackbarMessage = errorParser.messageFrom(err)) }
                }
        }
    }

    fun openPhotosInViewer(photos: List<PhotoDto>, photoId: String): Int {
        photoSessionHolder.setPhotos(photos)
        return photos.indexOfFirst { it.id == photoId }.coerceAtLeast(0)
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
