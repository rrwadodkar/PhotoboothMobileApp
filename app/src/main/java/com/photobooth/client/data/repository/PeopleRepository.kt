package com.photobooth.client.data.repository

import android.content.Context
import android.net.Uri
import com.photobooth.client.data.api.ApiService
import com.photobooth.client.data.api.dto.*
import com.photobooth.client.worker.ContentUriRequestBody
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PeopleRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val apiService: ApiService
) {
    suspend fun listPeople(): Result<List<PersonDto>> = runCatching {
        apiService.listPeople()
    }

    suspend fun createPerson(name: String): Result<PersonDto> = runCatching {
        apiService.createPerson(PersonNameRequest(name.trim()))
    }

    suspend fun renamePerson(personId: String, name: String): Result<PersonDto> = runCatching {
        apiService.renamePerson(personId, PersonNameRequest(name.trim()))
    }

    suspend fun deletePerson(personId: String): Result<Unit> = runCatching {
        apiService.deletePerson(personId)
        Unit
    }

    suspend fun getPhotosByPerson(personId: String): Result<List<PhotoDto>> = runCatching {
        apiService.getPhotosByPerson(personId)
    }

    suspend fun enrollFaces(personId: String, uris: List<Uri>): Result<EnrollFacesResponse> = runCatching {
        val resolver = context.contentResolver
        val parts = uris.map { uri ->
            ContentUriRequestBody.createMultipartPart(
                contentResolver = resolver,
                uri = uri,
                partName = "files"
            )
        }
        apiService.enrollPersonFaces(personId, parts)
    }

    suspend fun getFaceClusters(): Result<List<FaceClusterDto>> = runCatching {
        apiService.getFaceClusters()
    }

    suspend fun assignFaceCluster(
        personId: String,
        faceIds: List<String>
    ): Result<AssignFaceClusterResponse> = runCatching {
        apiService.assignFaceCluster(AssignFaceClusterRequest(personId, faceIds))
    }

    suspend fun matchUnidentifiedFaces(): Result<Int> = runCatching {
        apiService.matchUnidentifiedFaces().matched
    }

    // --- Families ---
    suspend fun listFamilies(): Result<List<FamilyDto>> = runCatching {
        apiService.listFamilies()
    }

    suspend fun createFamily(
        name: String,
        description: String,
        personIds: List<String>
    ): Result<FamilyDto> = runCatching {
        apiService.createFamily(CreateFamilyRequest(name.trim(), description.trim(), personIds))
    }

    suspend fun getFamilyDetail(familyId: String): Result<FamilyDetailResponse> = runCatching {
        apiService.getFamily(familyId)
    }

    suspend fun deleteFamily(familyId: String): Result<Unit> = runCatching {
        apiService.deleteFamily(familyId)
        Unit
    }

    suspend fun addFamilyMember(familyId: String, personId: String): Result<FamilyDto> = runCatching {
        apiService.addFamilyMember(familyId, AddFamilyMemberRequest(personId))
    }

    suspend fun removeFamilyMember(familyId: String, personId: String): Result<FamilyDto> = runCatching {
        apiService.removeFamilyMember(familyId, personId)
    }

    // --- Family Groups ---
    suspend fun listFamilyGroups(): Result<List<FamilyGroupDto>> = runCatching {
        apiService.listFamilyGroups()
    }

    suspend fun createFamilyGroup(
        name: String,
        description: String,
        familyIds: List<String>
    ): Result<FamilyGroupDto> = runCatching {
        apiService.createFamilyGroup(CreateFamilyGroupRequest(name.trim(), description.trim(), familyIds))
    }

    suspend fun getFamilyGroupDetail(groupId: String): Result<FamilyGroupDetailResponse> = runCatching {
        apiService.getFamilyGroup(groupId)
    }

    suspend fun deleteFamilyGroup(groupId: String): Result<Unit> = runCatching {
        apiService.deleteFamilyGroup(groupId)
        Unit
    }

    suspend fun addFamilyToGroup(groupId: String, familyId: String): Result<FamilyGroupDto> = runCatching {
        apiService.addFamilyToGroup(groupId, AddFamilyToGroupRequest(familyId))
    }

    suspend fun removeFamilyFromGroup(groupId: String, familyId: String): Result<FamilyGroupDto> = runCatching {
        apiService.removeFamilyFromGroup(groupId, familyId)
    }
}
