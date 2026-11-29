package org.hyperstarit.keepitapp.data

import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

/**
 * The keepIT REST endpoints used by the app (v1 scope: auth + notes + lists). Auth-free routes and
 * bearer attachment are handled by the OkHttp interceptor in [ApiClient] — nothing here carries
 * auth explicitly. The refresh call is NOT on this interface on purpose: it must run on the bare
 * client (no auth interceptor) to avoid recursion; see [ApiClient.refreshBlocking].
 */
interface KeepItApi {

    // ---- auth ----

    @POST("api/auth/login")
    suspend fun login(@Body body: LoginRequestDto): AuthResponseDto

    @POST("api/auth/register")
    suspend fun register(@Body body: RegisterRequestDto): AuthResponseDto

    /** Requests a reset link (always 204 — the server never reveals whether the email exists).
     *  The reset itself is completed in the browser via the emailed link, not in the app. */
    @POST("api/auth/forgot-password")
    suspend fun forgotPassword(@Body body: ForgotPasswordRequestDto)

    @POST("api/auth/logout")
    suspend fun logout()

    @GET("api/auth/me")
    suspend fun me(): UserDto

    /** Renames the signed-in user (blank or null removes the name); answers with the updated user. */
    @PUT("api/auth/me")
    suspend fun updateMe(@Body body: UpdateProfileRequestDto): UserDto

    /** Changes the password. The server revokes all other sessions and returns fresh tokens for this one. */
    @POST("api/auth/changepassword")
    suspend fun changePassword(@Body body: ChangePasswordRequestDto): AuthResponseDto

    /** Deletes the account and everything it owns. 204 on success, 400 for a wrong password. */
    @POST("api/auth/delete-account")
    suspend fun deleteAccount(@Body body: DeleteAccountRequestDto)

    // ---- two-factor authentication ----

    @GET("api/auth/two-factor")
    suspend fun twoFactorStatus(): TwoFactorStatusDto

    /** A new authenticator key; 400 for a wrong password, 409 while two-factor is already on. */
    @POST("api/auth/two-factor/setup")
    suspend fun twoFactorSetup(@Body body: TwoFactorSetupRequestDto): TwoFactorSetupDto

    /** Turns two-factor on; 400 for a wrong code. */
    @POST("api/auth/two-factor/enable")
    suspend fun twoFactorEnable(@Body body: TwoFactorEnableRequestDto): TwoFactorRecoveryCodesDto

    /** Turns two-factor off; 204, or 400 for a wrong password or code. */
    @POST("api/auth/two-factor/disable")
    suspend fun twoFactorDisable(@Body body: TwoFactorConfirmRequestDto)

    /** Replaces the recovery codes; 400 for a wrong password or code. */
    @POST("api/auth/two-factor/recovery-codes")
    suspend fun twoFactorRecoveryCodes(@Body body: TwoFactorConfirmRequestDto): TwoFactorRecoveryCodesDto

    /**
     * Streams a user's profile picture; 404 when they have none (or the caller may not see it).
     * Raw so [ProfileImage] can write it straight to disk.
     */
    @Streaming
    @GET("api/settings/getProfileImage/{userId}")
    suspend fun profileImage(@Path("userId") userId: String): ResponseBody

    // ---- meta ----

    /** The server's public metadata (version). Anonymous. */
    @GET("api/meta")
    suspend fun meta(): MetaDto

    // ---- notes ----

    /** The caller's grid for a view; `listId` may repeat to filter by lists (union). */
    @GET("api/notes")
    suspend fun notes(
        @Query("archived") archived: Boolean = false,
        @Query("trashed") trashed: Boolean = false,
        @Query("listId") listIds: List<String>? = null,
    ): List<NoteDto>

    @GET("api/notes/{id}")
    suspend fun note(@Path("id") id: String): NoteDto

    @POST("api/notes")
    suspend fun createNote(@Body body: CreateNoteDto): NoteDto

    @PUT("api/notes/{id}")
    suspend fun updateNote(@Path("id") id: String, @Body body: UpdateNoteDto): NoteDto

    @PATCH("api/notes/{id}/state")
    suspend fun setNoteState(@Path("id") id: String, @Body body: NoteStateDto): NoteDto

    /** Moves a note in the caller's custom order (server 1.7+, see [ServerFeatures.NOTE_ORDER]). */
    @PUT("api/notes/{id}/position")
    suspend fun moveNote(@Path("id") id: String, @Body body: MoveNoteDto): NoteDto

    @GET("api/settings")
    suspend fun settings(): UserSettingsDto

    @PUT("api/settings")
    suspend fun updateSettings(@Body body: UserSettingsDto): UserSettingsDto

    @PUT("api/notes/{id}/lists")
    suspend fun setNoteLists(@Path("id") id: String, @Body body: SetNoteListsDto): NoteDto

    @DELETE("api/notes/{id}")
    suspend fun deleteNote(@Path("id") id: String)

    /**
     * Empties the trash of the listed notes: the caller's own are deleted, and they leave the ones
     * shared with them.
     */
    @POST("api/notes/trash/empty")
    suspend fun emptyTrash(@Body body: EmptyTrashDto)

    /** Sets (or replaces) the caller's per-user reminder — read access suffices, viewers included. */
    @PUT("api/notes/{id}/reminder")
    suspend fun setReminder(@Path("id") id: String, @Body body: SetNoteReminderDto): NoteDto

    /** Clears the caller's reminder (idempotent — 200 even if none was set). */
    @DELETE("api/notes/{id}/reminder")
    suspend fun clearReminder(@Path("id") id: String): NoteDto

    // ---- note media ----

    /**
     * Attaches one image to a note. One file per request, so each carries its own failure. [id] is
     * the id picked for the attachment, so a resend gets the first upload's back (a server older
     * than 1.5.1 ignores it); null lets the server pick.
     */
    @Multipart
    @POST("api/notes/{noteId}/media")
    suspend fun uploadNoteMedia(
        @Path("noteId") noteId: String,
        @Part file: MultipartBody.Part,
        @Part("id") id: RequestBody? = null,
    ): NoteMediaDto

    /**
     * Streams one image; [size] is "thumb" or "full". Returned as a raw body so
     * [org.hyperstarit.keepitapp.data.offline.MediaCache] can write it straight to disk rather than
     * hold it in memory.
     */
    @Streaming
    @GET("api/notes/{noteId}/media/{mediaId}")
    suspend fun downloadNoteMedia(
        @Path("noteId") noteId: String,
        @Path("mediaId") mediaId: String,
        @Query("size") size: String,
    ): ResponseBody

    /** Removes one image from a note. */
    @DELETE("api/notes/{noteId}/media/{mediaId}")
    suspend fun deleteNoteMedia(
        @Path("noteId") noteId: String,
        @Path("mediaId") mediaId: String,
    )

    // ---- note shares ----

    /** The note's collaborators; for the owner this also includes still-pending invites. */
    @GET("api/notes/{id}/shares")
    suspend fun shares(@Path("id") noteId: String): List<NoteShareDto>

    /** Invites a user by email (owner-only). Access is granted only when they accept. */
    @POST("api/notes/{id}/shares")
    suspend fun createShare(@Path("id") noteId: String, @Body body: CreateShareDto)

    /** Changes a collaborator's role (owner-only). */
    @PATCH("api/notes/{id}/shares/{granteeId}")
    suspend fun updateShareRole(
        @Path("id") noteId: String,
        @Path("granteeId") granteeId: String,
        @Body body: UpdateShareRoleDto,
    )

    /** Revokes a share or cancels a pending invite; a collaborator revokes themselves to leave. */
    @DELETE("api/notes/{id}/shares/{granteeId}")
    suspend fun revokeShare(@Path("id") noteId: String, @Path("granteeId") granteeId: String)

    // ---- public links (server 1.6+, see ServerFeatures.PUBLIC_LINKS) ----

    /** The note's public link (owner-only); 204 with no body when the note isn't published. */
    @GET("api/notes/{id}/public-link")
    suspend fun publicLink(@Path("id") noteId: String): Response<PublicLinkDto>

    /** Publishes the note, or changes how it is published (owner-only). */
    @PUT("api/notes/{id}/public-link")
    suspend fun upsertPublicLink(@Path("id") noteId: String, @Body body: UpsertPublicLinkDto): PublicLinkDto

    /** Takes the note off the internet (owner-only). */
    @DELETE("api/notes/{id}/public-link")
    suspend fun deletePublicLink(@Path("id") noteId: String)

    // ---- lists ----

    @GET("api/lists")
    suspend fun lists(): List<ListDto>

    @POST("api/lists")
    suspend fun createList(@Body body: CreateListDto): ListDto

    @PATCH("api/lists/{id}")
    suspend fun updateList(@Path("id") id: String, @Body body: UpdateListDto): ListDto

    /** Deletes a list. Notes filed in it are untouched — only the memberships go. */
    @DELETE("api/lists/{id}")
    suspend fun deleteList(@Path("id") id: String)

    // ---- export / import ----

    /**
     * Streams a zip of everything the caller owns. Returned as a raw body so it can be written
     * straight to the file the user picked rather than held in memory.
     */
    @Streaming
    @GET("api/export")
    suspend fun export(): ResponseBody

    /** Uploads an archive, adding its contents to the caller's account. Never overwrites. */
    @Multipart
    @POST("api/import")
    suspend fun importArchive(@Part file: MultipartBody.Part): ImportResultDto

    // ---- notifications ----

    /** The caller's notification inbox, newest first — the in-app inbox, and native notifications. */
    @GET("api/notifications")
    suspend fun notifications(): List<UserNotificationDto>

    /**
     * Marks every notification read (clears `isActive`), which zeroes the bell's count. The rows
     * stay listed, and an invite stays answerable, until dismissed or answered.
     */
    @POST("api/notifications/mark-read")
    suspend fun markNotificationsRead()

    /** Answers a share invite (accept = gain access / decline). Either way the invite is consumed. */
    @POST("api/notifications/{id}/respond")
    suspend fun respondToInvite(@Path("id") id: String, @Body body: ShareResponseDto)

    /** Dismisses (permanently deletes) one notification. */
    @DELETE("api/notifications/{id}")
    suspend fun deleteNotification(@Path("id") id: String)
}
