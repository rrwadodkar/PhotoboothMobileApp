package com.photobooth.client.data.api

import com.photobooth.client.data.api.dto.*
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.*

interface ApiService {

    // --- Health ---
    @GET("healthz")
    suspend fun healthz(): Response<HealthResponse>

    // --- Auth ---
    @POST("api/v1/auth/register")
    suspend fun register(@Body request: RegisterRequest): Response<RegisterResponse>

    @POST("api/v1/auth/login")
    suspend fun login(@Body request: LoginRequest): Response<LoginResponse>

    @GET("api/v1/auth/media-token")
    suspend fun refreshMediaToken(): Response<MediaTokenResponse>

    @POST("api/v1/auth/logout")
    suspend fun logout(): Response<Unit>

    // --- Albums & Scanning ---
    @GET("api/v1/albums")
    suspend fun getAlbums(): List<AlbumDto>

    @POST("api/v1/albums")
    suspend fun createAlbum(@Body request: CreateAlbumRequest): AlbumDto

    @PUT("api/v1/albums/{id}")
    suspend fun updateAlbum(
        @Path("id") albumId: String,
        @Body request: UpdateAlbumRequest
    ): AlbumDto

    @DELETE("api/v1/albums/{id}")
    suspend fun deleteAlbum(@Path("id") albumId: String): MessageResponse

    @POST("api/v1/albums/{id}/share")
    suspend fun createAlbumShare(@Path("id") albumId: String): AlbumShareDto

    @DELETE("api/v1/albums/{id}/share")
    suspend fun revokeAlbumShare(@Path("id") albumId: String): Response<Unit>

    @POST("api/v1/scan")
    suspend fun triggerScan(@Body request: ScanRequest = ScanRequest()): ScanResultDto

    @GET("api/v1/scan/status")
    suspend fun getScanStatus(): ScanJobDto

    // --- Photos & Lossless Upload ---
    @GET("api/v1/photos")
    suspend fun listAllPhotos(
        @Query("limit") limit: Int? = null,
        @Query("offset") offset: Int? = null
    ): List<PhotoDto>

    @GET("api/v1/albums/{id}/photos")
    suspend fun listAlbumPhotos(
        @Path("id") albumId: String,
        @Query("limit") limit: Int? = null,
        @Query("offset") offset: Int? = null
    ): List<PhotoDto>

    @Multipart
    @POST("api/v1/albums/{id}/photos")
    suspend fun uploadPhoto(
        @Path("id") albumId: String,
        @Part file: MultipartBody.Part,
        @Header("X-File-SHA256") sha256: String? = null
    ): Response<UploadPhotoResponse>

    @POST("api/v1/photos/sync/check")
    suspend fun checkSyncStatus(@Body request: SyncCheckRequest): Response<SyncCheckResponse>

    @GET("api/v1/photos/hashes")
    suspend fun listSyncedHashes(): Response<SyncedHashesResponse>

    // --- Server-Mounted USB Drive / SD Card Import (/usb) ---
    @GET("api/v1/usb/sources")
    suspend fun listUsbSources(): Response<UsbSourcesResponse>

    @POST("api/v1/usb/scan")
    suspend fun scanUsbSource(@Body request: UsbScanRequest): Response<UsbScanResponse>

    @POST("api/v1/usb/import")
    suspend fun importUsbSource(@Body request: UsbScanRequest): Response<UsbImportResponse>

    // --- Resumable Chunked Upload Sessions (> 16 MB) ---
    @POST("api/v1/uploads/sessions")
    suspend fun createUploadSession(@Body request: CreateUploadSessionRequest): Response<UploadSessionResponse>

    @GET("api/v1/uploads/sessions/{upload_id}")
    suspend fun getUploadSession(@Path("upload_id") uploadId: String): Response<UploadSessionResponse>

    @PATCH("api/v1/uploads/sessions/{upload_id}")
    suspend fun uploadSessionChunk(
        @Path("upload_id") uploadId: String,
        @Query("offset") offset: Long,
        @Header("Upload-Offset") uploadOffset: Long,
        @Body chunk: RequestBody
    ): Response<UploadSessionResponse>

    @POST("api/v1/uploads/sessions/{upload_id}/complete")
    suspend fun completeUploadSession(@Path("upload_id") uploadId: String): Response<UploadPhotoResponse>

    @DELETE("api/v1/uploads/sessions/{upload_id}")
    suspend fun deleteUploadSession(@Path("upload_id") uploadId: String): Response<Unit>

    @PATCH("api/v1/photos/{id}")
    suspend fun updatePhotoMetadata(
        @Path("id") photoId: String,
        @Body request: UpdatePhotoMetadataRequest
    ): PhotoDto

    @DELETE("api/v1/photos/{id}")
    suspend fun deletePhoto(
        @Path("id") photoId: String,
        @Query("permanent") permanent: Boolean? = null
    ): MessageResponse

    @POST("api/v1/photos/{id}/favorite")
    suspend fun toggleFavorite(@Path("id") photoId: String): ToggleFavoriteResponse

    @POST("api/v1/photos/{id}/restore")
    suspend fun restorePhoto(@Path("id") photoId: String): MessageResponse

    @GET("api/v1/photos/trash")
    suspend fun listTrash(): List<PhotoDto>

    @DELETE("api/v1/photos/trash")
    suspend fun emptyTrash(): MessageResponse

    @GET("api/v1/albums/spam")
    suspend fun getSpamAlbum(): SpamAlbumResponse

    @POST("api/v1/albums/spam/scan")
    suspend fun scanSpam(): SpamScanResponse

    @POST("api/v1/albums/spam/not-spam")
    suspend fun markPhotosNotSpam(@Body request: SpamPhotoIdsRequest): Response<Unit>

    @POST("api/v1/albums/spam/trash")
    suspend fun trashSpamPhotos(@Body request: SpamPhotoIdsRequest): Response<Unit>

    // --- Duplicates, Auto-Organize & Trips ---
    @POST("api/v1/photos/duplicates/scan")
    suspend fun scanDuplicates(): DuplicateScanResponse

    @POST("api/v1/photos/duplicates/trash")
    suspend fun trashDuplicates(@Body request: DuplicateTrashRequest): Response<MessageResponse>

    @POST("api/v1/albums/organize/preview")
    suspend fun previewOrganizeAlbums(@Body request: OrganizeAlbumsRequest): OrganizeResponse

    @POST("api/v1/albums/organize")
    suspend fun organizeAlbums(@Body request: OrganizeAlbumsRequest): OrganizeResponse

    @GET("api/v1/trips")
    suspend fun listTrips(): List<TripDto>

    @POST("api/v1/trips/preview")
    suspend fun previewTrip(@Body request: TripPreviewRequest): TripPreviewResponse

    @POST("api/v1/trips")
    suspend fun createTrip(@Body request: CreateTripRequest): CreateTripResponse

    @POST("api/v1/trips/{id}/sync")
    suspend fun syncTrip(@Path("id") tripId: String): TripSyncResponse

    @DELETE("api/v1/trips/{id}")
    suspend fun deleteTrip(
        @Path("id") tripId: String,
        @Query("delete_album") deleteAlbum: Boolean = false
    ): Response<Unit>

    @GET("api/v1/search")
    suspend fun searchPhotos(
        @Query("q") query: String? = null,
        @Query("person_id") personId: String? = null,
        @Query("album_id") albumId: String? = null,
        @Query("favorite") favorite: Boolean? = null,
        @Query("from") from: String? = null,
        @Query("to") to: String? = null,
        @Query("limit") limit: Int? = null,
        @Query("offset") offset: Int? = null
    ): List<PhotoDto>

    @POST("api/v1/photos/batch")
    suspend fun batchPhotos(@Body request: BatchPhotosRequest): BatchPhotosResponse

    // --- People, Tags & Face Detection ---
    @GET("api/v1/people")
    suspend fun listPeople(): List<PersonDto>

    @POST("api/v1/people")
    suspend fun createPerson(@Body request: PersonNameRequest): PersonDto

    @PATCH("api/v1/people/{id}")
    suspend fun renamePerson(
        @Path("id") personId: String,
        @Body request: PersonNameRequest
    ): PersonDto

    @DELETE("api/v1/people/{id}")
    suspend fun deletePerson(@Path("id") personId: String): Response<Unit>

    @GET("api/v1/people/{id}/photos")
    suspend fun getPhotosByPerson(@Path("id") personId: String): List<PhotoDto>

    @Multipart
    @POST("api/v1/people/{id}/enroll")
    suspend fun enrollPersonFaces(
        @Path("id") personId: String,
        @Part files: List<MultipartBody.Part>
    ): EnrollFacesResponse

    @GET("api/v1/people/clusters")
    suspend fun getFaceClusters(): List<FaceClusterDto>

    @POST("api/v1/people/clusters/assign")
    suspend fun assignFaceCluster(@Body request: AssignFaceClusterRequest): AssignFaceClusterResponse

    @POST("api/v1/people/match")
    suspend fun matchUnidentifiedFaces(): MatchFacesResponse

    @GET("api/v1/photos/{id}/tags")
    suspend fun listPhotoTags(@Path("id") photoId: String): List<PhotoTagDto>

    @POST("api/v1/photos/{id}/tags")
    suspend fun addPhotoTag(
        @Path("id") photoId: String,
        @Body request: AddPhotoTagRequest
    ): PhotoTagDto

    @DELETE("api/v1/tags/{id}")
    suspend fun deleteTag(@Path("id") tagId: String): Response<Unit>

    @POST("api/v1/photos/{id}/autotag")
    suspend fun autotagPhoto(@Path("id") photoId: String): AutotagPhotoResponse

    @GET("api/v1/photos/{id}/detected-faces")
    suspend fun listDetectedFaces(@Path("id") photoId: String): List<DetectedFaceDto>

    @POST("api/v1/photos/{id}/detected-faces/{faceID}/assign")
    suspend fun assignDetectedFace(
        @Path("id") photoId: String,
        @Path("faceID") faceId: String,
        @Body request: AssignFaceRequest
    ): PhotoTagDto

    // --- Families & Family Groups ---
    @GET("api/v1/families")
    suspend fun listFamilies(): List<FamilyDto>

    @POST("api/v1/families")
    suspend fun createFamily(@Body request: CreateFamilyRequest): FamilyDto

    @GET("api/v1/families/{id}")
    suspend fun getFamily(@Path("id") familyId: String): FamilyDetailResponse

    @DELETE("api/v1/families/{id}")
    suspend fun deleteFamily(@Path("id") familyId: String): MessageResponse

    @GET("api/v1/families/{id}/photos")
    suspend fun listFamilyPhotos(@Path("id") familyId: String): List<PhotoDto>

    @POST("api/v1/families/{id}/members")
    suspend fun addFamilyMember(
        @Path("id") familyId: String,
        @Body request: AddFamilyMemberRequest
    ): FamilyDto

    @DELETE("api/v1/families/{id}/members/{personID}")
    suspend fun removeFamilyMember(
        @Path("id") familyId: String,
        @Path("personID") personId: String
    ): FamilyDto

    @GET("api/v1/family-groups")
    suspend fun listFamilyGroups(): List<FamilyGroupDto>

    @POST("api/v1/family-groups")
    suspend fun createFamilyGroup(@Body request: CreateFamilyGroupRequest): FamilyGroupDto

    @GET("api/v1/family-groups/{id}")
    suspend fun getFamilyGroup(@Path("id") groupId: String): FamilyGroupDetailResponse

    @DELETE("api/v1/family-groups/{id}")
    suspend fun deleteFamilyGroup(@Path("id") groupId: String): MessageResponse

    @GET("api/v1/family-groups/{id}/photos")
    suspend fun listFamilyGroupPhotos(@Path("id") groupId: String): List<PhotoDto>

    @POST("api/v1/family-groups/{id}/families")
    suspend fun addFamilyToGroup(
        @Path("id") groupId: String,
        @Body request: AddFamilyToGroupRequest
    ): FamilyGroupDto

    @DELETE("api/v1/family-groups/{id}/families/{familyID}")
    suspend fun removeFamilyFromGroup(
        @Path("id") groupId: String,
        @Path("familyID") familyId: String
    ): FamilyGroupDto

    // --- Memories ---
    @GET("api/v1/memories")
    suspend fun listMemories(): List<MemoryVideoDto>

    @GET("api/v1/memories/suggestions")
    suspend fun listMemorySuggestions(): List<MemorySuggestionDto>

    @POST("api/v1/memories/preview")
    suspend fun previewMemory(@Body request: PreviewMemoryRequest): MemoryPreviewResponse

    @POST("api/v1/memories")
    suspend fun createMemory(@Body request: CreateMemoryRequest): MemoryVideoDto

    @POST("api/v1/memories/auto")
    suspend fun autoGenerateMemories(): List<MemoryVideoDto>

    @Streaming
    @GET("api/v1/memories/{id}/video")
    suspend fun downloadMemoryVideo(@Path("id") memoryId: String): Response<ResponseBody>

    @DELETE("api/v1/memories/{id}")
    suspend fun deleteMemory(@Path("id") memoryId: String): Response<Unit>

    // --- Settings ---
    @GET("api/v1/settings/ai")
    suspend fun getAISettings(): AISettingsResponse

    @PUT("api/v1/settings/ai")
    suspend fun updateAISettings(@Body request: UpdateAISettingsRequest): AISettingsResponse

    @POST("api/v1/settings/ai/test")
    suspend fun testAISettings(@Body request: TestAISettingsRequest): AIProbeResultDto

    @GET("api/v1/settings/library")
    suspend fun getLibrarySettings(): LibrarySettingsResponse

    @PUT("api/v1/settings/library")
    suspend fun updateLibrarySettings(@Body request: UpdateLibrarySettingsRequest): LibrarySettingsResponse
}
