using keepITCore.Data;
using keepITCore.Infrastructure;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Options;

namespace keepITCore.Service;

/// <summary>
/// How much more a user may store. Two limits, both under <c>App:Media</c>: a total per user
/// (<see cref="MediaOptions.MaxBytesPerUser"/>), and space left free on the data volume
/// (<see cref="MediaOptions.MinFreeDiskBytes"/>), since any number of accounts can each stay under
/// their total. Attachments count for the note's owner, in whose folder they are.
/// </summary>
public sealed class MediaQuota(AppDbContext db, IOptions<MediaOptions> options, ILogger<MediaQuota> logger)
{
    private readonly MediaOptions _options = options.Value;

    /// <summary>The bytes <paramref name="ownerId"/> may still add: never negative.</summary>
    public async Task<long> RemainingAsync(Guid ownerId, CancellationToken ct)
    {
        var remaining = long.MaxValue;
        if (_options.MaxBytesPerUser > 0)
        {
            var used = await db.NoteMedia
                .Where(m => m.Note.OwnerId == ownerId)
                .SumAsync(m => (long?)m.ByteSize, ct) ?? 0;
            remaining = _options.MaxBytesPerUser - used;
        }

        if (_options.MinFreeDiskBytes > 0 && FreeDiskBytes() is { } free)
        {
            var spare = free - _options.MinFreeDiskBytes;
            if (spare <= 0)
                logger.LogWarning(
                    "Attachments are refused: the data folder's volume has {Free} MB free, and {Floor} MB are "
                    + "kept free so the database can still write (App__Media__MinFreeDiskBytes).",
                    free / (1024 * 1024), _options.MinFreeDiskBytes / (1024 * 1024));
            remaining = Math.Min(remaining, spare);
        }

        return Math.Max(0, remaining);
    }

    /// <summary>What to tell someone whose attachment doesn't fit any more.</summary>
    public const string FullMessage = "There is no storage space left for this attachment.";

    /// <summary>Free space on the data volume, or null where the platform won't say.</summary>
    private static long? FreeDiskBytes()
    {
        try
        {
            return new DriveInfo(FolderManagement.RootPath).AvailableFreeSpace;
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or ArgumentException)
        {
            return null;
        }
    }
}
