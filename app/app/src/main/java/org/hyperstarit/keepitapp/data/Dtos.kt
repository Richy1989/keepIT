package org.hyperstarit.keepitapp.data

import kotlinx.serialization.Serializable

/**
 * Wire DTOs for the keepIT REST API, hand-mirrored from the C# DTOs in `keepIT/keepITCore` (the
 * single source of truth for the contract — there is no Kotlin OpenAPI generator wired up yet, so
 * when a C# DTO changes this file must be updated to match). JSON is camelCase (ASP.NET default);
 * enum-like fields (`type`, `role`) travel as their C# enum *names* thanks to the backend's
 * JsonStringEnumConverter, so they're modeled as strings here with the known values as constants.
 */

/** `NoteType` values as sent on the wire. */
object NoteTypes {
    const val TEXT = "Text"
    const val CHECKLIST = "Checklist"
}

/** `NoteField` values as sent on the wire: the parts of a note an [UpdateNoteDto] can name. */
object NoteFields {
    const val TYPE = "Type"
    const val TITLE = "Title"
    const val BODY = "Body"
    const val COLOR = "Color"
    const val CHECKLIST_ITEMS = "ChecklistItems"

    /**
     * The background image. Unlike the others, an update without fields never sets it, and a
     * server older than 1.3 refuses an update naming it — see [UpdateNoteDto.fields].
     */
    const val BACKGROUND = "Background"

    /** What an update without fields sets: every field but [BACKGROUND]. */
    val SET_BY_DEFAULT = listOf(TYPE, TITLE, BODY, COLOR, CHECKLIST_ITEMS)
}

/** `NoteMediaKind` values as sent on the wire. */
object MediaKinds {
    const val IMAGE = "Image"
    const val AUDIO = "Audio"
}

/** `NoteRole` values as sent on the wire. */
object NoteRoles {
    const val VIEWER = "Viewer"
    const val EDITOR = "Editor"
}

/** `ReminderRecurrence` values as sent on the wire. */
object ReminderRecurrences {
    const val NONE = "None"
    const val DAILY = "Daily"
    const val WEEKLY = "Weekly"
    const val MONTHLY = "Monthly"
    const val YEARLY = "Yearly"
}

/** `NotificationType` values as sent on the wire. */
object NotificationTypes {
    const val SYSTEM = "System"
    const val SHARE_INVITE = "ShareInvite"
    const val REMINDER = "Reminder"
}

@Serializable
data class UserDto(
    val id: String,
    val email: String,
    val displayName: String? = null,
)

@Serializable
data class AuthResponseDto(
    val accessToken: String,
    val accessTokenExpiresAtUtc: String,
    val user: UserDto,
)

/**
 * Signs in. [twoFactorCode] is sent once the first attempt came back with
 * [LoginFailureDto.twoFactorRequired]: a code from the authenticator app, or a recovery code.
 */
@Serializable
data class LoginRequestDto(val email: String, val password: String, val twoFactorCode: String? = null)

/**
 * Why a sign-in was refused (401). [twoFactorRequired] is only ever set once the password was
 * right: the app then asks for the authenticator code and sends the sign-in again with it.
 */
@Serializable
data class LoginFailureDto(val error: String = "", val twoFactorRequired: Boolean = false)

/** Whether the account asks for an authenticator code at sign-in, and how many recovery codes are left. */
@Serializable
data class TwoFactorStatusDto(val enabled: Boolean = false, val recoveryCodesLeft: Int = 0)

/** Starts setting up an authenticator app; the password is asked for again. */
@Serializable
data class TwoFactorSetupRequestDto(val password: String)

/**
 * A new authenticator key: [qrCode] to scan, one string per row of modules ('1' dark, '0' light,
 * border included), [sharedKey] to type, and [authenticatorUri] for an authenticator app on this
 * phone to open directly.
 */
@Serializable
data class TwoFactorSetupDto(
    val sharedKey: String,
    val authenticatorUri: String,
    val qrCode: List<String> = emptyList(),
)

/** Turns two-factor on with the code the app just set up shows. */
@Serializable
data class TwoFactorEnableRequestDto(val code: String)

/** Turning two-factor off, or new recovery codes: the password, and a code or a recovery code. */
@Serializable
data class TwoFactorConfirmRequestDto(val password: String, val code: String)

/** Recovery codes, shown once: the server keeps only their hashes. */
@Serializable
data class TwoFactorRecoveryCodesDto(val codes: List<String> = emptyList())

@Serializable
data class RegisterRequestDto(
    val email: String,
    val password: String,
    val displayName: String? = null,
)

@Serializable
data class ForgotPasswordRequestDto(val email: String)

/**
 * Changes the signed-in user's display name; the caller comes from the access token. Null or blank
 * removes the name (the server trims and stores null), and the app falls back to the email.
 */
@Serializable
data class UpdateProfileRequestDto(val displayName: String?)

/** Changes the signed-in user's password; the caller comes from the access token. */
@Serializable
data class ChangePasswordRequestDto(
    val currentPassword: String,
    val newPassword: String,
)

/** Deletes the signed-in user's account; the password is asked for again. */
@Serializable
data class DeleteAccountRequestDto(val password: String)

/** Public facts about the server instance (`GET api/meta`, anonymous). */
@Serializable
data class MetaDto(val version: String = "")

@Serializable
data class ChecklistItemDto(
    /**
     * The row's id. A row made on this device gets one straight away ([newChecklistRowId]), which a
     * server from [ServerFeatures.CHECKLIST_MERGE] on keeps: rows are matched by id, so one sent
     * twice is added once. An older server gives the row an id of its own.
     */
    val id: String? = null,
    val text: String = "",
    val isChecked: Boolean = false,
    /**
     * 0 for a top-level row, 1 for a sub-item of the top-level row above it. Defaults to 0 so notes
     * cached before sub-items existed still decode; the server normalises anything else on save.
     */
    val indent: Int = 0,
    val order: Int = 0,
)

/**
 * One image attached to a note — mirrors `NoteMediaDto` in the C# API (the source of truth).
 *
 * Carries no URL: the path is built from the note and media ids and fetched as an authenticated
 * request (see [org.hyperstarit.keepitapp.data.offline.MediaCache]). [width]/[height] are here so a
 * card can reserve the right box before the bytes arrive, instead of reflowing as images land.
 */
@Serializable
data class NoteMediaDto(
    val id: String,
    /** [MediaKinds] - a picture or a voice note. */
    val kind: String = MediaKinds.IMAGE,
    val width: Int = 0,
    val height: Int = 0,
    /** Length of a recording in milliseconds; null for an image, or when it could not be read. */
    val durationMs: Int? = null,
    val byteSize: Long = 0,
    val order: Int = 0,
    val createdAtUtc: String = "",
) {
    /** True for a voice note, which has no thumbnail and no pixel size. */
    val isAudio: Boolean get() = kind == MediaKinds.AUDIO
}

/**
 * Someone else on a shared note, as its card shows them: a round picture, or the first letter of
 * their [email] without one. [profileImageVersion] changes with every new picture and is null when
 * there is none, so [org.hyperstarit.keepitapp.data.offline.CollaboratorPictures] keeps one file per
 * user and version and never asks for a picture that doesn't exist.
 */
@Serializable
data class NoteCollaboratorDto(
    val userId: String,
    val email: String = "",
    val isOwner: Boolean = false,
    val profileImageVersion: String? = null,
)

@Serializable
data class NoteDto(
    val id: String,
    val type: String = NoteTypes.TEXT,
    val title: String? = null,
    val body: String? = null,
    val color: String? = null,
    /**
     * The background image tiled over [color], by name: a file in the repository's `backgrounds/`
     * folder, which this app ships ([org.hyperstarit.keepitapp.ui.notes.NoteBackgrounds]). Null =
     * none, as from a server older than the field. A name this build has no image for draws as
     * none, and stays on the note.
     */
    val background: String? = null,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val isTrashed: Boolean = false,
    /**
     * Where the note sits in the caller's custom order (their own, like the flags above): a
     * fractional key ([SortKeys]), lowest first, compared by code unit. Null for a note placed
     * before custom order existed, from a server older than 1.7, and for a note made offline until
     * [org.hyperstarit.keepitapp.data.offline.applyOp] gives it one.
     */
    val sortKey: String? = null,
    /** The caller's reminder on this note (per-user, like the flags above). Null = none set. */
    val remindAtUtc: String? = null,
    /** The reminder's recurrence ([ReminderRecurrences]); null when no reminder is set. */
    val reminderRecurrence: String? = null,
    /**
     * The IANA time zone whose wall clock the reminder's repeats keep (`Europe/Vienna`); null when
     * no reminder is set, or from a server too old to say, which counted repeats in UTC.
     */
    val reminderTimeZone: String? = null,
    /** The occurrence the reminder was set for, which its repeats count from; null as above. */
    val reminderFirstAtUtc: String? = null,
    /** True when a one-time reminder has already fired (renders as past until cleared or rescheduled). */
    val reminderFired: Boolean = false,
    val createdAtUtc: String = "",
    val updatedAtUtc: String = "",
    val isOwner: Boolean = true,
    val role: String? = null,
    val canEdit: Boolean = true,
    val isShared: Boolean = false,
    /**
     * True when the caller owns the note and it is published with a public link that hasn't expired
     * ([PublicLinkDto]). False for a collaborator, from a server older than 1.6, and in an archive.
     */
    val isPublic: Boolean = false,
    val checklistItems: List<ChecklistItemDto> = emptyList(),
    /** Image attachments, ordered. Empty when the note has none. */
    val media: List<NoteMediaDto> = emptyList(),
    val listIds: List<String> = emptyList(),
    /**
     * Everyone else on the note, owner first; empty when it isn't shared — and from a server older
     * than this field, which then leaves the card its "Shared" label. Never in an export archive.
     */
    val collaborators: List<NoteCollaboratorDto> = emptyList(),
)

/**
 * `keepit-export.json` — the manifest at the root of an export archive, mirroring
 * `NoteArchiveDto` in the C# API (the source of truth).
 *
 * The archive deliberately carries the same [NoteDto] and [ListDto] shapes the API serves rather
 * than a format of its own, which is why this device can both read one the server wrote and write
 * one the server can read: [org.hyperstarit.keepitapp.data.offline.CacheSnapshot] already holds
 * exactly this pair.
 *
 * Fields the server derives per caller — [NoteDto.isOwner], [NoteDto.role], [NoteDto.canEdit],
 * [NoteDto.isShared], [ListDto.noteCount] — are a snapshot and are ignored on import.
 */
@Serializable
data class NoteArchiveDto(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAtUtc: String = "",
    val appVersion: String = "",
    val lists: List<ListDto> = emptyList(),
    val notes: List<NoteDto> = emptyList(),
) {
    companion object {
        /**
         * The archive format this build writes and reads. An archive declaring a higher version is
         * refused rather than half-read: this build cannot know what was added to it.
         */
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/**
 * What an import did, mirroring `ImportResultDto` in the C# API. Import never overwrites, so these
 * are counts of things added. Anything the archive asked for but was not done lands in [warnings]
 * rather than failing the whole import.
 */
@Serializable
data class ImportResultDto(
    val notesImported: Int = 0,
    val listsCreated: Int = 0,
    val listsReused: Int = 0,
    val attachmentsImported: Int = 0,
    val attachmentsSkipped: Int = 0,
    val warnings: List<String> = emptyList(),
)

@Serializable
data class CreateNoteDto(
    val type: String = NoteTypes.TEXT,
    val title: String? = null,
    val body: String? = null,
    val color: String? = null,
    /** The background image's name ([NoteDto.background]). A server older than 1.3 ignores it. */
    val background: String? = null,
    val checklistItems: List<ChecklistItemDto>? = null,
    val listIds: List<String>? = null,
    /**
     * The id picked for the note, so a create sent again (its answer lost) gets back the note the
     * first one made instead of a copy; the server keeps it unless something else has it. Null lets
     * the server pick, as a server older than 1.5.1 always does.
     */
    val id: String? = null,
)

@Serializable
data class UpdateNoteDto(
    val type: String,
    val title: String? = null,
    val body: String? = null,
    /**
     * The text this edit started from, empty when there was none. With it, the server applies only
     * the lines that differ between this and [body] to the text as it is now, so what someone else
     * wrote meanwhile survives; without it, and on a server from before it, the text is replaced whole.
     */
    val bodyBase: String? = null,
    val color: String? = null,
    /** The background image's name ([NoteDto.background]); set only when [fields] names it. */
    val background: String? = null,
    val checklistItems: List<ChecklistItemDto>? = null,
    /**
     * The checklist rows this edit started from. With it, the server applies only what changed
     * between these and [checklistItems] to the list as it is now, so ticks, rows and deletions other
     * people made meanwhile survive ([mergeChecklist]); without it, the list is replaced whole. A
     * server older than [ServerFeatures.CHECKLIST_MERGE] ignores it and replaces the list.
     */
    val checklistBase: List<ChecklistItemDto>? = null,
    /**
     * The [NoteFields] this update sets; the server keeps the rest as they are now. Null sets them
     * all but the background ([NoteFields.SET_BY_DEFAULT]). An edit queued offline replays long
     * after it was made, and the whole note sent then undid whatever had changed meanwhile in the
     * parts the edit never touched.
     *
     * A server older than 1.3 doesn't know [NoteFields.BACKGROUND] and refuses the whole update
     * naming it, so [org.hyperstarit.keepitapp.data.offline.SyncEngine] takes it out before
     * sending to one ([org.hyperstarit.keepitapp.data.offline.forServer]).
     */
    val fields: List<String>? = null,
)

@Serializable
data class NoteStateDto(
    val isPinned: Boolean? = null,
    val isArchived: Boolean? = null,
    val isTrashed: Boolean? = null,
)

@Serializable
data class SetNoteListsDto(val listIds: List<String>)

/**
 * Moves a note in the caller's custom order (`PUT api/notes/{id}/position`), by naming the notes it
 * now sits between as the app showed them; neither puts it at the top. Neighbours rather than a key,
 * so a move queued offline still means "next to that note" when it reaches the server.
 */
@Serializable
data class MoveNoteDto(
    val afterNoteId: String? = null,
    val beforeNoteId: String? = null,
)

/**
 * The caller's settings (`GET`/`PUT api/settings`). The app reads only [noteOrder]: its theme is
 * chosen per device ([Appearance]). An update sends [theme] and [globalAccentColor] back as the
 * server gave them, since the server sets both from every update.
 */
@Serializable
data class UserSettingsDto(
    val id: String? = null,
    val globalAccentColor: String = "forest",
    val theme: String = "dark",
    /** [NoteOrders]: how the notes are ordered on all the user's devices. Null from a server older than 1.7. */
    val noteOrder: String? = null,
)

/** The values of [UserSettingsDto.noteOrder], as the server's `NoteOrders` holds them. */
object NoteOrders {
    /** Most recently edited first (pinned notes still on top). The default. */
    const val UPDATED = "updated"

    /** The user's own arrangement, by [NoteDto.sortKey]. */
    const val CUSTOM = "custom"

    /** [value] as a known order; anything else, a missing one included, is [UPDATED]. */
    fun of(value: String?): String = if (value == CUSTOM) CUSTOM else UPDATED
}

/** The trashed notes to remove, as the user saw them; ones no longer in the trash are skipped. */
@Serializable
data class EmptyTrashDto(val noteIds: List<String>)

/**
 * Sets (or replaces) the caller's reminder on a note. `remindAtUtc` is an ISO-8601 UTC instant; a
 * past value is allowed — the server's dispatcher fires it on its next tick.
 *
 * [timeZone] is the IANA zone of the phone setting it, whose wall clock a repeating reminder keeps
 * when the clocks change; a server that doesn't know it uses its own. [firstAtUtc] is where a
 * repeating series starts when that is earlier than `remindAtUtc` (a restore, or a replay of a
 * reminder this phone has already moved on); left out, the series starts at `remindAtUtc`.
 */
@Serializable
data class SetNoteReminderDto(
    val remindAtUtc: String,
    val recurrence: String = ReminderRecurrences.NONE,
    val timeZone: String? = null,
    val firstAtUtc: String? = null,
)

/**
 * A server-created notification from the caller's inbox (`GET api/notifications`) — the flat shape
 * with a [NotificationTypes] discriminator plus the superset of subtype fields (null when they
 * don't apply). The app surfaces active ones as native Android notifications.
 */
@Serializable
data class UserNotificationDto(
    val id: String? = null,
    val type: String = NotificationTypes.SYSTEM,
    val notificationText: String = "",
    val severity: String = "",
    val isActive: Boolean = true,
    val createdAtUtc: String = "",
    // ShareInvite-only fields.
    val sharedNoteId: String? = null,
    val sharedNoteTitle: String? = null,
    val sharedByUserEmail: String? = null,
    val role: String? = null,
    // Reminder-only fields.
    val reminderNoteId: String? = null,
    val reminderNoteTitle: String? = null,
)

@Serializable
data class ListDto(
    val id: String,
    val name: String = "",
    val color: String? = null,
    /** One emoji or other single symbol; null shows the generic list icon. */
    val icon: String? = null,
    val noteCount: Int = 0,
    val createdAtUtc: String = "",
)

@Serializable
data class CreateListDto(
    val name: String,
    val color: String? = null,
    val icon: String? = null,
    /** The id picked for the list, as for [CreateNoteDto.id]. */
    val id: String? = null,
)

/**
 * Renames, recolors and/or re-icons a list; a null field is left unchanged, so an [icon] of `""` is
 * how one is removed.
 */
@Serializable
data class UpdateListDto(val name: String? = null, val color: String? = null, val icon: String? = null)

/**
 * One collaborator on a note (from `GET api/notes/{id}/shares`): who and at what [NoteRoles] role.
 * [pending] marks an invite that hasn't been answered yet (owner-only rows).
 */
@Serializable
data class NoteShareDto(
    val granteeId: String,
    val email: String = "",
    val role: String = NoteRoles.VIEWER,
    val createdAtUtc: String = "",
    val pending: Boolean = false,
)

/** Invites a user (by email) to collaborate on a note at a [NoteRoles] role. */
@Serializable
data class CreateShareDto(val email: String, val role: String = NoteRoles.VIEWER)

/** Changes an existing collaborator's role. */
@Serializable
data class UpdateShareRoleDto(val role: String)

/**
 * A note's public link as its owner sees it, mirroring `PublicLinkDto` in the C# API (the source of
 * truth). The link is `{server}/p#{token}`: the token sits in the fragment, which a browser never
 * sends to a server, so it never reaches a log. [url] is the whole link when the server knows its
 * public address, else null and the app builds it ([publicLinkUrl]).
 */
@Serializable
data class PublicLinkDto(
    val token: String = "",
    val url: String? = null,
    val hasPassword: Boolean = false,
    val allowEdit: Boolean = false,
    val expiresAtUtc: String? = null,
    val isExpired: Boolean = false,
    val createdAtUtc: String = "",
)

/**
 * Publishes a note or changes how, mirroring `UpsertPublicLinkDto` in the C# API. Every setting is
 * sent each time except the password: [password] sets a new one, [clearPassword] removes it, and
 * neither keeps the one there is.
 */
@Serializable
data class UpsertPublicLinkDto(
    val password: String? = null,
    val clearPassword: Boolean = false,
    val expiresAtUtc: String? = null,
    val allowEdit: Boolean = false,
    val regenerate: Boolean = false,
)

/**
 * The link to hand out for [link]: the server's own when it has one (built on its configured public
 * address), else [serverUrl] — the address this app signs in at — with `/p#{token}`.
 */
fun publicLinkUrl(serverUrl: String, link: PublicLinkDto): String =
    link.url ?: "${serverUrl.trimEnd('/')}/p#${link.token}"

/** The recipient's answer to a share invite: accept (gain access) or decline. */
@Serializable
data class ShareResponseDto(val accept: Boolean)
