using keepITCore.Auth;
using keepITCore.Data;
using keepITCore.Notes.Dtos;
using keepITCore.Service;
using keepITCore.SignalR;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.EntityFrameworkCore;

namespace keepITCore.Notes;

/// <summary>
/// CRUD for a caller's notes. Access is "own OR shared" — every action resolves the caller's
/// <see cref="NoteAccess"/> through <see cref="NoteAccessService"/> (never a bare <c>OwnerId ==</c>
/// filter), so a collaborator can reach a shared note but no one can touch a note they neither own
/// nor hold a share on. Content mutations require Editor access; pin/archive/trash and list
/// membership are per-user and only need read access.
/// </summary>
[ApiController]
[Authorize]
[Route("api/notes")]
// Worst legitimate payload (100k body or 500×2k checklist chars + JSON overhead) stays well under
// 2 MB; anything bigger is abuse, so reject it before model binding instead of at Kestrel's ~28 MB.
[RequestSizeLimit(2 * 1024 * 1024)]
public class NotesController : ControllerBase
{
    private readonly AppDbContext _db;
    private readonly IRealtimeNotifier _notifier;
    private readonly NoteAccessService _access;
    private readonly IMediaStorage _media;
    private readonly NoteContentWriter _writer;
    private readonly PublicLinkService _links;
    private readonly NoteOrderService _order;

    /// <summary>Injects the database context, the realtime notifier, and the access resolver.</summary>
    /// <param name="db">The EF Core context.</param>
    /// <param name="notifier">Pushes change signals to affected users' devices.</param>
    /// <param name="access">Resolves "own OR shared" access and the realtime recipient set.</param>
    /// <param name="media">Storage port, used to purge a deleted note's images.</param>
    /// <param name="writer">The content write path, shared with editable public links.</param>
    /// <param name="links">Says which of the caller's notes are published.</param>
    /// <param name="order">The caller's custom note order.</param>
    public NotesController(
        AppDbContext db, IRealtimeNotifier notifier, NoteAccessService access, IMediaStorage media,
        NoteContentWriter writer, PublicLinkService links, NoteOrderService order)
    {
        _order = order;
        _writer = writer;
        _links = links;
        _db = db;
        _notifier = notifier;
        _access = access;
        _media = media;
    }

    /// <summary>
    /// Lists the notes in the caller's grid (owned or shared with them), pinned first then most-
    /// recently updated — or, when the caller's <c>noteOrder</c> setting is <c>"custom"</c>, pinned
    /// first then by their <see cref="NoteDto.SortKey"/> (the grid, lists and archive; reminders
    /// and trash keep their own order). The pin/archive/trash view is the caller's own; pass <paramref name="archived"/>
    /// or <paramref name="trashed"/> for those views, and one or more <c>listId</c> values to filter
    /// to notes in any of the caller's matching lists (union).
    /// </summary>
    /// <param name="listIds">Optional list ids to filter by (repeatable: <c>?listId=…&amp;listId=…</c>).</param>
    /// <param name="archived">When true, return the caller's archived notes instead of the active grid.</param>
    /// <param name="trashed">When true, return the caller's trashed notes (overrides <paramref name="archived"/>).</param>
    /// <param name="reminders">When true, return the caller's notes with a reminder set (active and
    /// archived, never trashed), soonest first (overrides the other view flags).</param>
    /// <returns>200 with the matching notes.</returns>
    [HttpGet]
    public async Task<ActionResult<List<NoteDto>>> GetNotes(
        [FromQuery(Name = "listId")] Guid[]? listIds,
        [FromQuery] bool archived = false,
        [FromQuery] bool trashed = false,
        [FromQuery] bool reminders = false)
    {
        var callerId = User.GetUserId();
        if (callerId is null) return Unauthorized();

        // The grid is driven off the caller's per-user state rows: one exists for every note in
        // their grid (owned or accepted-share), and it carries their private pin/archive/trash view.
        var query = _db.NoteUserStates.AsNoTracking().Where(us => us.UserId == callerId);

        query = reminders
            // The reminders view spans active *and* archived (like Keep), but never trash.
            ? query.Where(us => !us.IsTrashed && us.Note.Reminders.Any(r => r.UserId == us.UserId))
            : trashed
                ? query.Where(us => us.IsTrashed)
                : query.Where(us => !us.IsTrashed && us.IsArchived == archived);

        if (listIds is { Length: > 0 })
            query = query.Where(us => us.Note.NoteLists.Any(nl => nl.UserId == callerId && listIds.Contains(nl.ListId)));

        // One query per collection, all seeing the same moment (see ReadSnapshot).
        await using var snapshot = await _db.BeginReadSnapshotAsync();
        var states = await query
            .AsSplitQuery()
            .Include(us => us.Note).ThenInclude(n => n.ChecklistItems)
            .Include(us => us.Note).ThenInclude(n => n.NoteLists.Where(nl => nl.UserId == callerId))
            .Include(us => us.Note).ThenInclude(n => n.NoteShares).ThenInclude(s => s.Grantee)
            .Include(us => us.Note).ThenInclude(n => n.Owner)
            .Include(us => us.Note).ThenInclude(n => n.Reminders.Where(r => r.UserId == callerId))
            .Include(us => us.Note).ThenInclude(n => n.Media)
            .OrderByDescending(us => us.IsPinned)
            .ThenByDescending(us => us.Note.UpdatedAtUtc)
            .ToListAsync();

        // The reminders view sorts by what's due next, ignoring pins (small result set, in-memory).
        if (reminders)
            states = states
                .OrderBy(us => us.Note.Reminders.FirstOrDefault()?.RemindAtUtc ?? DateTime.MaxValue)
                .ToList();
        // The custom order is compared ordinally, in memory: a database sorts text by its locale.
        else if (!trashed && await NoteOrderOfAsync(callerId.Value) == NoteOrders.Custom)
            states = states
                .OrderByDescending(us => us.IsPinned)
                .ThenBy(us => us.SortKey is null) // not placed yet: after the placed ones
                .ThenBy(us => us.SortKey, StringComparer.Ordinal)
                .ThenByDescending(us => us.Note.UpdatedAtUtc)
                .ThenBy(us => us.NoteId)
                .ToList();

        var published = await _links.PublishedNoteIdsAsync(callerId.Value, states.Select(us => us.NoteId).ToList());
        return Ok(states
            .Select(us => NoteProjection.ToDto(us.Note, us, callerId.Value, isPublic: published.Contains(us.NoteId)))
            .ToList());
    }

    /// <summary>Gets a single note by id (if the caller owns it or has a share on it).</summary>
    /// <param name="id">The note id.</param>
    /// <returns>200 with the note, or 404 if it doesn't exist or the caller has no access.</returns>
    [HttpGet("{id:guid}")]
    public async Task<ActionResult<NoteDto>> GetNote(Guid id)
    {
        var callerId = User.GetUserId();
        if (callerId is null) return Unauthorized();

        var dto = await LoadDtoAsync(id, callerId.Value);
        return dto is null ? NotFound() : Ok(dto);
    }

    /// <summary>
    /// Creates a note for the caller (its owner). A create that names an id the caller's own note
    /// already has is the same create sent again, its answer having been lost: it is answered with
    /// that note and changes nothing (see <see cref="CreateNoteDto.Id"/>).
    /// </summary>
    /// <param name="dto">The note's type, content, optional checklist items, and lists.</param>
    /// <returns>201 with the created note.</returns>
    [HttpPost]
    public async Task<ActionResult<NoteDto>> Create(CreateNoteDto dto)
    {
        var ownerId = User.GetUserId();
        if (ownerId is null) return Unauthorized();

        var wanted = dto.Id is { } picked && picked != Guid.Empty ? picked : (Guid?)null;
        if (wanted is { } resent && await LoadOwnDtoAsync(resent, ownerId.Value) is { } made)
            return CreatedAtAction(nameof(GetNote), new { id = resent }, made);

        var now = DateTime.UtcNow;
        var note = new Note
        {
            // An id someone else's note has is not the caller's to reuse: the note gets its own.
            Id = wanted is { } free && !await _db.Notes.AnyAsync(n => n.Id == free) ? free : Guid.NewGuid(),
            OwnerId = ownerId.Value,
            Type = dto.Type,
            Title = dto.Title,
            Body = dto.Body,
            Color = dto.Color,
            Background = dto.Background,
            CreatedAtUtc = now,
            UpdatedAtUtc = now,
        };

        if (dto.ChecklistItems is not null)
        {
            var order = 0;
            var items = new List<ChecklistItem>(dto.ChecklistItems.Count);
            var freeIds = await _writer.FreeItemIdsAsync(dto.ChecklistItems);
            foreach (var item in dto.ChecklistItems)
                items.Add(NoteContentWriter.NewChecklistItem(note.Id, item, order++, freeIds));

            // One nesting level only (see ChecklistHierarchy).
            ChecklistHierarchy.Normalize(items);

            foreach (var item in items)
                note.ChecklistItems.Add(item);
        }

        foreach (var listId in await OwnedListIdsAsync(ownerId.Value, dto.ListIds))
            note.NoteLists.Add(new NoteList { NoteId = note.Id, ListId = listId, UserId = ownerId.Value });

        // The owner's private view row — its existence puts the note in their grid. A new note goes
        // on top of their custom order too, as it does in the newest-first one.
        note.UserStates.Add(new NoteUserState
        {
            NoteId = note.Id,
            UserId = ownerId.Value,
            SortKey = await _order.TopKeyAsync(ownerId.Value),
        });

        _db.Notes.Add(note);
        try
        {
            await _db.SaveChangesAsync();
        }
        catch (DbUpdateException) when (wanted == note.Id)
        {
            // The same create, sent again while the first was still being saved (a client that
            // timed out), lost the race for the id: the first one's note is the answer.
            _db.ChangeTracker.Clear();
            if (await LoadOwnDtoAsync(note.Id, ownerId.Value) is not { } first) throw;
            return CreatedAtAction(nameof(GetNote), new { id = note.Id }, first);
        }
        await _notifier.NotifyAsync(ownerId.Value, RealtimeResources.Notes, RealtimeResources.Lists);

        var created = await LoadDtoAsync(note.Id, ownerId.Value);
        return CreatedAtAction(nameof(GetNote), new { id = note.Id }, created);
    }

    /// <summary>The caller's own note <paramref name="id"/>, or null when it isn't theirs or doesn't exist.</summary>
    /// <param name="id">The note id.</param>
    /// <param name="ownerId">The caller.</param>
    /// <returns>The note as the caller sees it, or null.</returns>
    private async Task<NoteDto?> LoadOwnDtoAsync(Guid id, Guid ownerId) =>
        await _db.Notes.AnyAsync(n => n.Id == id && n.OwnerId == ownerId)
            ? await LoadDtoAsync(id, ownerId)
            : null;

    /// <summary>
    /// Replaces a note's editable content (title, body, color, background, type, checklist items) — all of it, or
    /// only the fields the update names in <see cref="UpdateNoteDto.Fields"/>.
    /// </summary>
    /// <param name="id">The note id.</param>
    /// <param name="dto">The new content. Checklist items are replaced wholesale.</param>
    /// <returns>200 with the updated note, 403 if the caller is a viewer, or 404 if they have no access.</returns>
    [HttpPut("{id:guid}")]
    public async Task<ActionResult<NoteDto>> Update(Guid id, UpdateNoteDto dto)
    {
        var callerId = User.GetUserId();
        if (callerId is null) return Unauthorized();

        var access = await _access.ResolveAsync(id, callerId.Value);
        if (access is null) return NotFound();
        if (!access.Value.CanEdit) return Forbid();

        // Only the fields the update names (all of them when it names none; see UpdateNoteDto.Fields).
        // Naming none at all changes nothing, so nothing is written and nobody is told.
        if (dto.Fields is { Count: 0 }) return Ok((await LoadDtoAsync(id, callerId.Value))!);

        switch (await _writer.UpdateAsync(id, dto))
        {
            case NoteContentWriteResult.NotFound:
                return NotFound();
            case NoteContentWriteResult.ChecklistTooLong:
                ModelState.AddModelError(nameof(UpdateNoteDto.ChecklistItems),
                    $"A checklist holds at most {NoteLimits.ChecklistItems} items.");
                return ValidationProblem(ModelState);
            case NoteContentWriteResult.BodyTooLong:
                ModelState.AddModelError(nameof(UpdateNoteDto.Body),
                    $"With what someone else wrote meanwhile, the note is longer than {NoteLimits.Body:N0} characters.");
                return ValidationProblem(ModelState);
        }

        // Content is shared: fan the change out to the owner and every collaborator.
        await NotifyRecipientsAsync(id, RealtimeResources.Notes);
        return Ok((await LoadDtoAsync(id, callerId.Value))!);
    }

    /// <summary>
    /// Toggles the caller's <em>private</em> pin / archive / trash view of a note. On a shared note
    /// this changes only the caller's own grid, never other collaborators' or the owner's.
    /// </summary>
    /// <param name="id">The note id.</param>
    /// <param name="dto">The flags to change; nulls are left as-is. Set <c>isTrashed=false</c> to restore.</param>
    /// <returns>200 with the updated note, or 404 if the caller has no access.</returns>
    [HttpPatch("{id:guid}/state")]
    public async Task<ActionResult<NoteDto>> SetState(Guid id, NoteStateDto dto)
    {
        var callerId = User.GetUserId();
        if (callerId is null) return Unauthorized();

        // Read access is enough — pinning/archiving/trashing your own view isn't a content mutation.
        var access = await _access.ResolveAsync(id, callerId.Value);
        if (access is null) return NotFound();

        var state = await _db.NoteUserStates.FirstOrDefaultAsync(us => us.NoteId == id && us.UserId == callerId);
        if (state is null)
        {
            state = new NoteUserState { NoteId = id, UserId = callerId.Value, SortKey = await _order.TopKeyAsync(callerId.Value) };
            _db.NoteUserStates.Add(state);
        }

        if (dto.IsPinned is not null) state.IsPinned = dto.IsPinned.Value;
        if (dto.IsArchived is not null) state.IsArchived = dto.IsArchived.Value;
        if (dto.IsTrashed is not null) state.IsTrashed = dto.IsTrashed.Value;

        await _db.SaveChangesAsync();
        // Per-user view state: only the caller's own devices need to resync.
        await _notifier.NotifyAsync(callerId.Value, RealtimeResources.Notes, RealtimeResources.Lists);
        return Ok((await LoadDtoAsync(id, callerId.Value))!);
    }

    /// <summary>
    /// Moves a note in the caller's <em>own</em> custom order, between the notes it was dropped
    /// between (see <see cref="MoveNoteDto"/>). Per user like pin/archive: read access suffices,
    /// nobody else's grid changes, and the note's <see cref="Note.UpdatedAtUtc"/> stays as it was —
    /// arranging a note is not editing it. Works whatever the caller's <c>noteOrder</c> is, so a
    /// move queued while offline still lands after the setting changed.
    /// </summary>
    /// <param name="id">The note to move.</param>
    /// <param name="dto">Its new neighbours.</param>
    /// <returns>200 with the note (its new <see cref="NoteDto.SortKey"/>), or 404 if the caller has no access.</returns>
    [HttpPut("{id:guid}/position")]
    public async Task<ActionResult<NoteDto>> Move(Guid id, MoveNoteDto dto)
    {
        var callerId = User.GetUserId();
        if (callerId is null) return Unauthorized();

        if (await _access.ResolveAsync(id, callerId.Value) is null) return NotFound();

        // A note the caller can reach but has no view row for (as SetState allows) gets one first:
        // the move below reads the saved rows.
        if (!await _db.NoteUserStates.AnyAsync(us => us.NoteId == id && us.UserId == callerId))
        {
            _db.NoteUserStates.Add(new NoteUserState { NoteId = id, UserId = callerId.Value });
            await _db.SaveChangesAsync();
        }

        if (!await _order.MoveAsync(callerId.Value, id, dto.AfterNoteId, dto.BeforeNoteId)) return NotFound();

        await _db.SaveChangesAsync();
        // Per-user order: only the caller's own devices need to resync.
        await _notifier.NotifyAsync(callerId.Value, RealtimeResources.Notes);
        return Ok((await LoadDtoAsync(id, callerId.Value))!);
    }

    /// <summary>The caller's <see cref="UserSettings.NoteOrder"/>; <see cref="NoteOrders.Updated"/> before they have settings.</summary>
    private async Task<string> NoteOrderOfAsync(Guid callerId) =>
        await _db.UserSettings.AsNoTracking()
            .Where(s => s.OwnerId == callerId)
            .Select(s => s.NoteOrder)
            .FirstOrDefaultAsync() ?? NoteOrders.Updated;

    /// <summary>
    /// Sets (or replaces) the caller's <em>private</em> reminder on a note. Like pin/archive/trash
    /// this is per-user — read access suffices (viewers set their own), and no other collaborator
    /// sees it. Rescheduling always resets the fired state.
    /// </summary>
    /// <param name="id">The note id.</param>
    /// <param name="dto">When to remind (UTC), how often to repeat, and on which clock.</param>
    /// <returns>200 with the updated note, or 404 if the caller has no access.</returns>
    [HttpPut("{id:guid}/reminder")]
    public async Task<ActionResult<NoteDto>> SetReminder(Guid id, SetNoteReminderDto dto)
    {
        var callerId = User.GetUserId();
        if (callerId is null) return Unauthorized();

        var access = await _access.ResolveAsync(id, callerId.Value);
        if (access is null) return NotFound();

        var reminder = await _db.NoteReminders.FirstOrDefaultAsync(r => r.NoteId == id && r.UserId == callerId);
        if (reminder is null)
        {
            reminder = new NoteReminder { NoteId = id, UserId = callerId.Value };
            _db.NoteReminders.Add(reminder);
        }

        reminder.RemindAtUtc = ReminderSchedule.AsUtc(dto.RemindAtUtc);
        reminder.Recurrence = dto.Recurrence;
        reminder.TimeZone = ReminderSchedule.KnownZoneId(dto.TimeZone);
        // A series can start before the occurrence being set (a restore, a replay), never after it.
        reminder.FirstAtUtc = dto.FirstAtUtc is { } first && ReminderSchedule.AsUtc(first) <= reminder.RemindAtUtc
            ? ReminderSchedule.AsUtc(first)
            : reminder.RemindAtUtc;
        reminder.FiredAtUtc = null;

        await _db.SaveChangesAsync();
        // Per-user state: only the caller's own devices need to resync.
        await _notifier.NotifyAsync(callerId.Value, RealtimeResources.Notes);
        return Ok((await LoadDtoAsync(id, callerId.Value))!);
    }

    /// <summary>Clears the caller's reminder on a note (idempotent — 200 even if none was set).</summary>
    /// <param name="id">The note id.</param>
    /// <returns>200 with the updated note, or 404 if the caller has no access.</returns>
    [HttpDelete("{id:guid}/reminder")]
    public async Task<ActionResult<NoteDto>> ClearReminder(Guid id)
    {
        var callerId = User.GetUserId();
        if (callerId is null) return Unauthorized();

        var access = await _access.ResolveAsync(id, callerId.Value);
        if (access is null) return NotFound();

        var reminder = await _db.NoteReminders.FirstOrDefaultAsync(r => r.NoteId == id && r.UserId == callerId);
        if (reminder is not null)
        {
            _db.NoteReminders.Remove(reminder);
            await _db.SaveChangesAsync();
            await _notifier.NotifyAsync(callerId.Value, RealtimeResources.Notes);
        }

        return Ok((await LoadDtoAsync(id, callerId.Value))!);
    }

    /// <summary>Replaces the set of the caller's lists this note belongs to (private to the caller).</summary>
    /// <param name="id">The note id.</param>
    /// <param name="dto">The complete new set of list ids (only the caller's own lists are honored).</param>
    /// <returns>200 with the updated note, or 404 if the caller has no access.</returns>
    [HttpPut("{id:guid}/lists")]
    public async Task<ActionResult<NoteDto>> SetLists(Guid id, SetNoteListsDto dto)
    {
        var callerId = User.GetUserId();
        if (callerId is null) return Unauthorized();

        var access = await _access.ResolveAsync(id, callerId.Value);
        if (access is null) return NotFound();

        var current = await _db.NoteLists
            .Where(nl => nl.NoteId == id && nl.UserId == callerId)
            .ToListAsync();

        var target = await OwnedListIdsAsync(callerId.Value, dto.ListIds);

        _db.NoteLists.RemoveRange(current.Where(nl => !target.Contains(nl.ListId)));
        var keep = current.Select(nl => nl.ListId).ToHashSet();
        foreach (var listId in target.Where(lid => !keep.Contains(lid)))
            _db.NoteLists.Add(new NoteList { NoteId = id, ListId = listId, UserId = callerId.Value });

        await _db.SaveChangesAsync();
        // List membership is private to the caller — only their devices resync.
        await _notifier.NotifyAsync(callerId.Value, RealtimeResources.Notes, RealtimeResources.Lists);
        return Ok((await LoadDtoAsync(id, callerId.Value))!);
    }

    /// <summary>
    /// Permanently deletes a note (purge from trash). Owner-only — cascades its shares, per-user
    /// state, list memberships, and checklist, so it vanishes from every collaborator's grid too.
    /// A collaborator wanting rid of a shared note should leave the share, not delete the note.
    /// </summary>
    /// <param name="id">The note id.</param>
    /// <returns>204 on success, 403 if the caller isn't the owner, or 404 if they have no access.</returns>
    [HttpDelete("{id:guid}")]
    public async Task<IActionResult> Delete(Guid id)
    {
        var callerId = User.GetUserId();
        if (callerId is null) return Unauthorized();

        var access = await _access.ResolveAsync(id, callerId.Value);
        if (access is null) return NotFound();
        if (!access.Value.IsOwner) return Forbid();

        // Capture recipients before the delete so collaborators also get told to resync.
        var recipients = await _access.RecipientIdsAsync(id);

        var note = await _db.Notes.FirstOrDefaultAsync(n => n.Id == id);
        if (note is null) return NotFound();

        _db.Notes.Remove(note);
        await _db.SaveChangesAsync();

        // Cascade removed the media rows (and with them the file names), so the whole folder goes.
        _media.DeleteNote(note.OwnerId, note.Id);

        await Task.WhenAll(recipients.Select(uid =>
            _notifier.NotifyAsync(uid, RealtimeResources.Notes, RealtimeResources.Lists)));
        return NoContent();
    }

    /// <summary>
    /// Empties the caller's trash. A note they own is deleted for good, as <see cref="Delete"/>
    /// does; from a note shared with them they are removed instead, as leaving the share does, so
    /// its owner and the other collaborators keep it.
    /// <para>
    /// It takes the ids the client showed rather than whatever the trash holds now, so a note
    /// trashed on another device a moment earlier is never purged unseen. An id that is no longer
    /// in the caller's trash (restored elsewhere, already gone, never theirs) is skipped, which
    /// also makes a replay from an offline queue harmless.
    /// </para>
    /// </summary>
    /// <param name="dto">The trashed notes to remove.</param>
    /// <returns>204, also when none of the notes was still in the trash.</returns>
    [HttpPost("trash/empty")]
    public async Task<IActionResult> EmptyTrash(EmptyTrashDto dto)
    {
        var callerId = User.GetUserId();
        if (callerId is null) return Unauthorized();

        var trashed = await _db.NoteUserStates.AsNoTracking()
            .Where(us => us.UserId == callerId && us.IsTrashed && dto.NoteIds.Contains(us.NoteId))
            .Select(us => new { us.NoteId, us.Note.OwnerId })
            .ToListAsync();
        if (trashed.Count == 0) return NoContent();

        var ownedIds = trashed.Where(t => t.OwnerId == callerId).Select(t => t.NoteId).ToList();
        var leftIds = trashed.Where(t => t.OwnerId != callerId).Select(t => t.NoteId).ToList();

        // Everyone else who sees these notes changes too: the collaborators of a purged note lose
        // it, the owner of a left note loses a collaborator. Gathered before the cascade.
        var others = await _db.NoteShares.AsNoTracking()
            .Where(s => ownedIds.Contains(s.NoteId))
            .Select(s => s.GranteeId)
            .ToListAsync();
        others.AddRange(trashed.Where(t => t.OwnerId != callerId).Select(t => t.OwnerId));

        var purged = await _db.Notes.Where(n => ownedIds.Contains(n.Id)).ToListAsync();
        _db.Notes.RemoveRange(purged);

        // Leaving, as NoteSharesController.RevokeShare does: the share, and everything private to
        // the caller on the note, their view state, list memberships and reminder.
        _db.NoteShares.RemoveRange(await _db.NoteShares
            .Where(s => s.GranteeId == callerId && leftIds.Contains(s.NoteId)).ToListAsync());
        _db.NoteUserStates.RemoveRange(await _db.NoteUserStates
            .Where(us => us.UserId == callerId && leftIds.Contains(us.NoteId)).ToListAsync());
        _db.NoteLists.RemoveRange(await _db.NoteLists
            .Where(nl => nl.UserId == callerId && leftIds.Contains(nl.NoteId)).ToListAsync());
        _db.NoteReminders.RemoveRange(await _db.NoteReminders
            .Where(r => r.UserId == callerId && leftIds.Contains(r.NoteId)).ToListAsync());

        await _db.SaveChangesAsync();

        foreach (var note in purged) _media.DeleteNote(note.OwnerId, note.Id);

        await Task.WhenAll(others.Append(callerId.Value).Distinct().Select(uid =>
            _notifier.NotifyAsync(uid, RealtimeResources.Notes, RealtimeResources.Lists)));
        return NoContent();
    }

    // ---- helpers ----

    /// <summary>Notifies the owner and every collaborator of a note that the given resources changed.</summary>
    /// <param name="noteId">The note whose recipients to reach.</param>
    /// <param name="resources">The affected resource names (see <see cref="RealtimeResources"/>).</param>
    private async Task NotifyRecipientsAsync(Guid noteId, params string[] resources)
    {
        var recipients = await _access.RecipientIdsAsync(noteId);
        await Task.WhenAll(recipients.Select(uid => _notifier.NotifyAsync(uid, resources)));
    }

    /// <summary>Loads a note (no tracking) and projects it for a caller, or null if they have no access.</summary>
    /// <param name="id">The note id.</param>
    /// <param name="callerId">The caller, used to scope list memberships, per-user state, and access.</param>
    /// <returns>The note DTO, or null if it doesn't exist or the caller neither owns nor has a share on it.</returns>
    private async Task<NoteDto?> LoadDtoAsync(Guid id, Guid callerId)
    {
        await using var snapshot = await _db.BeginReadSnapshotAsync();
        var note = await _db.Notes.AsNoTracking()
            .AsSplitQuery()
            .Where(n => n.Id == id)
            .Include(n => n.ChecklistItems)
            .Include(n => n.NoteLists.Where(nl => nl.UserId == callerId))
            .Include(n => n.NoteShares).ThenInclude(s => s.Grantee)
            .Include(n => n.Owner)
            .Include(n => n.Reminders.Where(r => r.UserId == callerId))
            .Include(n => n.Media)
            .FirstOrDefaultAsync();

        if (note is null) return null;
        if (note.OwnerId != callerId && note.NoteShares.All(s => s.GranteeId != callerId)) return null;

        var state = await _db.NoteUserStates.AsNoTracking()
            .FirstOrDefaultAsync(us => us.NoteId == id && us.UserId == callerId);

        var published = await _links.PublishedNoteIdsAsync(callerId, [id]);
        return NoteProjection.ToDto(note, state, callerId, isPublic: published.Contains(id));
    }

    /// <summary>Filters the requested list ids down to those the caller actually owns.</summary>
    /// <param name="ownerId">The caller's id.</param>
    /// <param name="requested">The requested list ids (may be null/empty).</param>
    /// <returns>The subset of ids that are the caller's own lists.</returns>
    private async Task<List<Guid>> OwnedListIdsAsync(Guid ownerId, List<Guid>? requested)
    {
        if (requested is not { Count: > 0 }) return new List<Guid>();
        return await _db.Lists
            .Where(l => l.OwnerId == ownerId && requested.Contains(l.Id))
            .Select(l => l.Id)
            .ToListAsync();
    }
}
