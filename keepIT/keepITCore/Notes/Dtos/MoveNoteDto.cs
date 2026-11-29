namespace keepITCore.Notes.Dtos;

/// <summary>
/// Moves a note in the caller's custom order (<c>PUT api/notes/{id}/position</c>), by naming the
/// notes it now sits between as the caller saw them. The server places it right after
/// <see cref="AfterNoteId"/>, or right before <see cref="BeforeNoteId"/> when there is no note
/// before it; naming neither puts it at the top. Neighbours rather than an index or a key, so a
/// move queued offline still means "next to that note" when it reaches the server.
/// </summary>
public class MoveNoteDto
{
    /// <summary>The note just before it in the caller's view; null when it is now first.</summary>
    public Guid? AfterNoteId { get; set; }

    /// <summary>The note just after it in the caller's view; null when it is now last.</summary>
    public Guid? BeforeNoteId { get; set; }
}
