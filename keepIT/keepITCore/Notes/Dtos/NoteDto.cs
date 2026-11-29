using keepITCore.Data;

namespace keepITCore.Notes.Dtos;

/// <summary>
/// A note returned to the client. Content is shared across collaborators, but the pin/archive/trash
/// flags and <see cref="ListIds"/> are resolved <em>for the calling user</em> (their private view),
/// and the access fields (<see cref="IsOwner"/>, <see cref="Role"/>, <see cref="CanEdit"/>) tell the
/// UI what this caller may do with it.
/// </summary>
public class NoteDto
{
    public Guid Id { get; set; }
    public NoteType Type { get; set; }
    public string? Title { get; set; }
    public string? Body { get; set; }
    public string? Color { get; set; }

    /// <summary>
    /// The background image tiled over <see cref="Color"/>, by name: a file in the repository's
    /// <c>backgrounds/</c> folder without its extension. Null = none. A client that doesn't have the
    /// image draws the note without it.
    /// </summary>
    public string? Background { get; set; }

    /// <summary>The caller's private pin/archive/trash view (from their <see cref="NoteUserState"/>).</summary>
    public bool IsPinned { get; set; }
    public bool IsArchived { get; set; }
    public bool IsTrashed { get; set; }

    /// <summary>
    /// Where the note sits in the caller's custom order (their own, like the flags above): a
    /// fractional key, lowest first, compared ordinally — never by a locale's collation. Clients
    /// sort by it when the caller's <c>noteOrder</c> setting is <c>"custom"</c> and never make one
    /// to send: a move names its neighbours (<c>PUT api/notes/{id}/position</c>). Null for a note
    /// placed before custom order existed, until the caller first moves a note or turns it on.
    /// </summary>
    public string? SortKey { get; set; }

    /// <summary>The caller's reminder on this note (per-user, like the flags above). Null = none set.</summary>
    public DateTime? RemindAtUtc { get; set; }

    /// <summary>The reminder's recurrence; null when no reminder is set.</summary>
    public ReminderRecurrence? ReminderRecurrence { get; set; }

    /// <summary>
    /// The IANA time zone whose wall clock the reminder's repeats keep; null when no reminder is set.
    /// Never null for a reminder: one set without a zone reports the server's, which is the zone the
    /// server counts it in.
    /// </summary>
    public string? ReminderTimeZone { get; set; }

    /// <summary>The occurrence the reminder was set for, which its repeats count from; null when no reminder is set.</summary>
    public DateTime? ReminderFirstAtUtc { get; set; }

    /// <summary>True when a one-time reminder has already fired (renders as past until cleared or rescheduled).</summary>
    public bool ReminderFired { get; set; }

    public DateTime CreatedAtUtc { get; set; }
    public DateTime UpdatedAtUtc { get; set; }

    /// <summary>True when the caller owns this note (as opposed to it being shared with them).</summary>
    public bool IsOwner { get; set; }

    /// <summary>The caller's collaborator role when the note is shared with them; null when they own it.</summary>
    public NoteRole? Role { get; set; }

    /// <summary>Whether the caller may edit content (owner or Editor). Convenience for the UI.</summary>
    public bool CanEdit { get; set; }

    /// <summary>True when the caller owns the note and it is shared with at least one other user.</summary>
    public bool IsShared { get; set; }

    /// <summary>
    /// True when the caller owns the note and it is published with a public link that hasn't
    /// expired (see <c>NotePublicLinksController</c>). Always false for a collaborator, and in an
    /// export archive, which never carries links.
    /// </summary>
    public bool IsPublic { get; set; }

    /// <summary>Checklist rows, ordered. Empty for non-checklist notes.</summary>
    public List<ChecklistItemDto> ChecklistItems { get; set; } = new();

    /// <summary>Image attachments, ordered. Empty when the note has none.</summary>
    public List<NoteMediaDto> Media { get; set; } = new();

    /// <summary>Ids of the caller's lists this note belongs to.</summary>
    public List<Guid> ListIds { get; set; } = new();

    /// <summary>
    /// Everyone else on the note, owner first: for the owner, the users it is shared with; for a
    /// collaborator, the owner and the other collaborators. Unanswered invites are not on it. Empty
    /// when the note isn't shared, and always empty in an export archive, which must not carry
    /// other people's details.
    /// </summary>
    public List<NoteCollaboratorDto> Collaborators { get; set; } = new();
}
