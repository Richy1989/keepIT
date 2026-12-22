using System.Data;
using Microsoft.Data.Sqlite;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Storage;

namespace keepITCore.Data;

/// <summary>
/// Reads that see the database at one moment. A note is loaded with one query per collection
/// (<c>AsSplitQuery</c>): joining a checklist, attachments, lists and shares in a single query
/// multiplies their rows, so one long shared checklist with a few photos cost seconds. Separate
/// queries can have another device's save land between them, though, and hand out a note whose
/// checklist is newer than its text. A snapshot transaction rules that out.
/// </summary>
public static class ReadSnapshot
{
    /// <summary>
    /// Starts one, for the reads until it is disposed. It takes no write lock on either database, so
    /// nobody waits for it. Inside a transaction that is already open it does nothing.
    /// </summary>
    public static async Task<IAsyncDisposable> BeginReadSnapshotAsync(this AppDbContext db, CancellationToken ct = default)
    {
        if (db.Database.CurrentTransaction is not null) return new Nothing();
        if (!db.Database.IsSqlite())
            return await db.Database.BeginTransactionAsync(IsolationLevel.RepeatableRead, ct);

        // SQLite's own begin takes the write lock up front; a deferred one only reads.
        await db.Database.OpenConnectionAsync(ct);
        try
        {
            var transaction = ((SqliteConnection)db.Database.GetDbConnection()).BeginTransaction(deferred: true);
            var tracked = (await db.Database.UseTransactionAsync(transaction, ct))!;
            return new SqliteSnapshot(db, tracked, transaction);
        }
        catch
        {
            await db.Database.CloseConnectionAsync();
            throw;
        }
    }

    private sealed class SqliteSnapshot(AppDbContext db, IDbContextTransaction tracked, SqliteTransaction transaction)
        : IAsyncDisposable
    {
        public async ValueTask DisposeAsync()
        {
            // EF doesn't own a transaction handed to it, so both are ended here.
            await tracked.DisposeAsync();
            await transaction.DisposeAsync();
            await db.Database.CloseConnectionAsync();
        }
    }

    private sealed class Nothing : IAsyncDisposable
    {
        public ValueTask DisposeAsync() => ValueTask.CompletedTask;
    }
}
