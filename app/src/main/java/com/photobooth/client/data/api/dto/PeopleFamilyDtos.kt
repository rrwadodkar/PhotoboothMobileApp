package com.photobooth.client.data.api.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PersonDto(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    val name: String,
    @SerialName("created_at") val createdAt: String = ""
)

@Serializable
data class PersonNameRequest(
    val name: String
)

@Serializable
data class FaceClusterDto(
    val id: String,
    val count: Int,
    @SerialName("sample_face") val sampleFace: DetectedFaceDto? = null,
    val faces: List<DetectedFaceDto> = emptyList()
)

@Serializable
data class AssignFaceClusterRequest(
    @SerialName("person_id") val personId: String,
    @SerialName("face_ids") val faceIds: List<String>
)

@Serializable
data class AssignFaceClusterResponse(
    val assigned: Int = 0,
    @SerialName("auto_matched") val autoMatched: Int = 0
)

@Serializable
data class MatchFacesResponse(
    val matched: Int = 0
)

@Serializable
data class EnrollFacesResponse(
    @SerialName("person_id") val personId: String,
    val images: Int = 0,
    @SerialName("faces_enrolled") val facesEnrolled: Int = 0,
    @SerialName("auto_matched") val autoMatched: Int = 0,
    @SerialName("photos_rescanned") val photosRescanned: Int = 0
)

@Serializable
data class FamilyDto(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    val name: String,
    val description: String = "",
    @SerialName("member_ids") val memberIds: List<String> = emptyList(),
    val members: List<PersonDto> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
data class CreateFamilyRequest(
    val name: String,
    val description: String = "",
    @SerialName("person_ids") val personIds: List<String> = emptyList()
)

@Serializable
data class AddFamilyMemberRequest(
    @SerialName("person_id") val personId: String
)

@Serializable
data class FamilyDetailResponse(
    val family: FamilyDto,
    val photos: List<PhotoDto> = emptyList()
)

@Serializable
data class FamilyGroupDto(
    val id: String,
    @SerialName("user_id") val userId: String? = null,
    val name: String,
    val description: String = "",
    @SerialName("family_ids") val familyIds: List<String> = emptyList(),
    val families: List<FamilyDto> = emptyList(),
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("updated_at") val updatedAt: String = ""
)

@Serializable
data class CreateFamilyGroupRequest(
    val name: String,
    val description: String = "",
    @SerialName("family_ids") val familyIds: List<String> = emptyList()
)

@Serializable
data class AddFamilyToGroupRequest(
    @SerialName("family_id") val familyId: String
)

@Serializable
data class FamilyGroupDetailResponse(
    val group: FamilyGroupDto,
    val photos: List<PhotoDto> = emptyList()
)
