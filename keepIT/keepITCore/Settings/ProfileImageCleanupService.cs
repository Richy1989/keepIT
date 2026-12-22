using keepITCore.Data;
using keepITCore.Infrastructure;
using keepITCore.Service;
using Microsoft.EntityFrameworkCore;

namespace keepITCore.Settings;

/// <summary>
/// Takes the metadata out of profile pictures stored before uploads were cleaned: up to 1.11 a phone
/// photo kept its GPS position, and everyone the user shares a note with can download the picture.
/// Runs once after each start. Only a picture that still carries metadata is rewritten, which is read
/// from its header, so once done it costs next to nothing.
/// </summary>
public sealed class ProfileImageCleanupService(
    IServiceScopeFactory scopes, ILogger<ProfileImageCleanupService> logger) : BackgroundService
{
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        try
        {
            // Not in the way of the start itself.
            await Task.Delay(TimeSpan.FromSeconds(30), stoppingToken);
            await CleanAsync(stoppingToken);
        }
        catch (OperationCanceledException) when (stoppingToken.IsCancellationRequested) { }
        catch (Exception ex)
        {
            logger.LogError(ex, "Cleaning the stored profile pictures failed; it is tried again at the next start.");
        }
    }

    /// <summary>Cleans every stored profile picture that needs it.</summary>
    /// <returns>How many were rewritten.</returns>
    public async Task<int> CleanAsync(CancellationToken ct)
    {
        using var scope = scopes.CreateScope();
        var db = scope.ServiceProvider.GetRequiredService<AppDbContext>();
        var images = scope.ServiceProvider.GetRequiredService<ImageService>();

        var stored = await db.Users.AsNoTracking()
            .Where(u => u.ProfileImageFileName != null && u.ProfileImageFileName != "")
            .Select(u => new { u.Id, u.ProfileImageFileName })
            .ToListAsync(ct);

        var cleaned = 0;
        foreach (var user in stored)
        {
            var path = Path.Combine(
                FolderManagement.GetUserProfileImageFolder(user.Id.ToString()), user.ProfileImageFileName!);
            try
            {
                if (await images.StripStoredAsync(path, ct)) cleaned++;
            }
            catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
            {
                logger.LogWarning(ex, "Could not clean the profile picture of user {UserId}.", user.Id);
            }
        }

        if (cleaned > 0) logger.LogInformation("Removed the metadata from {Count} stored profile picture(s).", cleaned);
        return cleaned;
    }
}
