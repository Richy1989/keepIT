using keepITCore.Data;
using Microsoft.EntityFrameworkCore;

namespace keepITCore.Notes;

/// <summary>
/// A user's custom note order (issue #66): the <see cref="NoteUserState.SortKey"/> of each note in
/// their grid. Per user, never on the shared note, so collaborators arrange their grids
/// independently. Every method changes tracked entities only; the caller saves.
/// <para>One order spans all of the user's notes. Views filter it (pinned and others, a list, the
/// archive), which is why a move is "after this note" rather than "at index 3": the index differs
/// per view, the neighbour does not. The keys are compared ordinally in memory (see
/// <see cref="SortKeys"/>); a user's whole set is a few hundred short strings.</para>
/// </summary>
public sealed class NoteOrderService(AppDbContext db)
{
    /// <summary>
    /// A key longer than this is re-spaced instead (with every other key of the user's). Only
    /// hundreds of drops into one gap get here, and re-spacing changes no one's order.
    /// </summary>
    public const int MaxKeyLength = 48;

    /// <summary>The key that puts a note above every note in <paramref name="userId"/>'s grid.</summary>
    public async Task<string> TopKeyAsync(Guid userId, CancellationToken ct = default)
    {
        var keys = await KeysAsync(userId, ct);
        return keys.Count == 0 ? SortKeys.Between(null, null) : SortKeys.Between(null, keys.Min(StringComparer.Ordinal));
    }

    /// <summary>
    /// <paramref name="count"/> ascending keys that put a block of notes above everything already in
    /// <paramref name="userId"/>'s grid (an import, keeping the archive's own order).
    /// </summary>
    public async Task<List<string>> TopKeysAsync(Guid userId, int count, CancellationToken ct = default)
    {
        var keys = await KeysAsync(userId, ct);
        return SortKeys.SequenceBefore(count, keys.Count == 0 ? null : keys.Min(StringComparer.Ordinal));
    }

    /// <summary>
    /// Gives a key to every note of <paramref name="userId"/>'s that has none: the rows from before
    /// custom order existed. They go after the keyed ones (which are all newer: every row made since
    /// gets a top key), most recently edited first, so the first custom order is the one the user
    /// was looking at.
    /// </summary>
    /// <returns>How many keys were given.</returns>
    public async Task<int> EnsureKeysAsync(Guid userId, CancellationToken ct = default)
    {
        var unkeyed = await db.NoteUserStates
            .Where(us => us.UserId == userId && us.SortKey == null)
            .Select(us => new { State = us, us.Note.UpdatedAtUtc })
            .ToListAsync(ct);
        if (unkeyed.Count == 0) return 0;

        var keys = await KeysAsync(userId, ct);
        var fresh = SortKeys.Sequence(unkeyed.Count, keys.Count == 0 ? null : keys.Max(StringComparer.Ordinal));
        var ordered = unkeyed.OrderByDescending(x => x.UpdatedAtUtc).ThenBy(x => x.State.NoteId).ToList();
        for (var i = 0; i < ordered.Count; i++)
            ordered[i].State.SortKey = fresh[i];
        return ordered.Count;
    }

    /// <summary>
    /// Moves <paramref name="noteId"/> in <paramref name="userId"/>'s order: right after
    /// <paramref name="afterNoteId"/> when that is one of their notes, else right before
    /// <paramref name="beforeNoteId"/>, else — when neither was named — to the top. Naming neighbours
    /// that are no longer in the grid (a move replayed after they were deleted) changes nothing.
    /// </summary>
    /// <returns>False when the note isn't in the user's grid.</returns>
    public async Task<bool> MoveAsync(
        Guid userId, Guid noteId, Guid? afterNoteId, Guid? beforeNoteId, CancellationToken ct = default)
    {
        await EnsureKeysAsync(userId, ct);

        var states = await db.NoteUserStates.Where(us => us.UserId == userId).ToListAsync(ct);
        // Keys made a moment ago by EnsureKeysAsync are on the tracked entities, which the query
        // above returns as they are in memory.
        var moving = states.FirstOrDefault(us => us.NoteId == noteId);
        if (moving is null) return false;

        var others = states
            .Where(us => us.NoteId != noteId)
            .OrderBy(us => us.SortKey, StringComparer.Ordinal)
            .ThenBy(us => us.NoteId)
            .ToList();

        var after = afterNoteId is { } a ? others.FindIndex(us => us.NoteId == a) : -1;
        var before = beforeNoteId is { } b ? others.FindIndex(us => us.NoteId == b) : -1;

        int slot; // where the note goes in `others`
        if (after >= 0) slot = after + 1;
        else if (before >= 0) slot = before;
        else if (afterNoteId is null && beforeNoteId is null) slot = 0;
        else return true; // its neighbours are gone: leave it where it is

        // Between the neighbours' keys, skipping any that tie (two devices placed notes into the same
        // gap at once): a key strictly between the distinct ones still lands in this slot.
        var low = slot > 0 ? others[slot - 1].SortKey : null;
        var high = others.Skip(slot).Select(us => us.SortKey).FirstOrDefault(k => string.CompareOrdinal(k, low) > 0);

        string? key;
        try
        {
            key = SortKeys.Between(low, high);
        }
        catch (ArgumentException)
        {
            key = null; // a malformed key in the set: re-spacing below replaces it
        }

        if (key is not null && key.Length <= MaxKeyLength)
        {
            moving.SortKey = key;
            return true;
        }

        others.Insert(slot, moving);
        var spaced = SortKeys.Sequence(others.Count);
        for (var i = 0; i < others.Count; i++)
            others[i].SortKey = spaced[i];
        return true;
    }

    /// <summary>The user's keys, saved and pending, in no order.</summary>
    private async Task<List<string>> KeysAsync(Guid userId, CancellationToken ct)
    {
        var saved = await db.NoteUserStates.AsNoTracking()
            .Where(us => us.UserId == userId && us.SortKey != null)
            .Select(us => new { us.NoteId, us.SortKey })
            .ToListAsync(ct);

        // Rows added or re-keyed in this unit of work but not yet saved count too, so two keys made
        // in one request (an import, a share accepted with a note) don't collide.
        var pending = db.ChangeTracker.Entries<NoteUserState>()
            .Where(e => e.Entity.UserId == userId && e.Entity.SortKey != null
                && e.State is EntityState.Added or EntityState.Modified)
            .Select(e => e.Entity)
            .ToList();
        var pendingIds = pending.Select(p => p.NoteId).ToHashSet();

        return saved.Where(s => !pendingIds.Contains(s.NoteId)).Select(s => s.SortKey!)
            .Concat(pending.Select(p => p.SortKey!))
            .ToList();
    }
}
