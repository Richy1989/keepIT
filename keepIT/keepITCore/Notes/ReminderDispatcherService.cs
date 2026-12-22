using keepITCore.Data;
using keepITCore.Notifications;
using keepITCore.SignalR;
using Microsoft.EntityFrameworkCore;

namespace keepITCore.Notes;

/// <summary>
/// Fires due <see cref="NoteReminder"/>s: every tick it scans for pending reminders whose time has
/// come, raises a <see cref="ReminderNotification"/> for the reminder's user, and pushes realtime so
/// their bell and note chips update live. One-time reminders are marked fired; recurring ones are
/// advanced to their next future occurrence (a long outage produces <em>one</em> catch-up
/// notification, not one per missed occurrence).
/// <para>Single-instance assumption: like the SignalR fan-out (see ARCHITECTURE.md's backplane
/// caveat), this does no cross-instance locking — running multiple API instances would double-fire.</para>
/// <para>Recurring reminders move on by <see cref="ReminderSchedule"/>: on the wall clock of the
/// zone they were set in, counted from the occurrence the user picked.</para>
/// </summary>
public sealed class ReminderDispatcherService : BackgroundService
{
    private static readonly TimeSpan TickInterval = TimeSpan.FromSeconds(30);

    private readonly IServiceScopeFactory _scopeFactory;
    private readonly IRealtimeNotifier _notifier;
    private readonly ILogger<ReminderDispatcherService> _logger;

    /// <summary>Injects the scope factory (for the scoped DbContext), the notifier, and a logger.</summary>
    /// <param name="scopeFactory">Creates a DI scope per tick — <see cref="AppDbContext"/> is scoped.</param>
    /// <param name="notifier">Pushes change signals to affected users' devices (singleton).</param>
    /// <param name="logger">Dispatcher diagnostics.</param>
    public ReminderDispatcherService(
        IServiceScopeFactory scopeFactory,
        IRealtimeNotifier notifier,
        ILogger<ReminderDispatcherService> logger)
    {
        _scopeFactory = scopeFactory;
        _notifier = notifier;
        _logger = logger;
    }

    /// <inheritdoc />
    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        // WaitForNextTickAsync before the first scan gives startup (incl. Database.Migrate, which
        // runs inline in Program.cs before the host starts) a free grace period.
        using var timer = new PeriodicTimer(TickInterval);
        while (await timer.WaitForNextTickAsync(stoppingToken))
        {
            try
            {
                await DispatchDueRemindersAsync(stoppingToken);
            }
            catch (OperationCanceledException) when (stoppingToken.IsCancellationRequested)
            {
                throw;
            }
            catch (Exception ex)
            {
                // A failed tick (e.g. DB briefly down) must never kill the loop — try again next tick.
                _logger.LogError(ex, "Reminder dispatch tick failed");
            }
        }
    }

    /// <summary>Scans for due reminders and fires them, isolating failures per reminder.</summary>
    /// <param name="ct">Host shutdown token.</param>
    public async Task DispatchDueRemindersAsync(CancellationToken ct)
    {
        using var scope = _scopeFactory.CreateScope();
        var db = scope.ServiceProvider.GetRequiredService<AppDbContext>();

        var now = DateTime.UtcNow;
        var due = await db.NoteReminders
            .Include(r => r.Note)
            .Where(r => r.FiredAtUtc == null && r.RemindAtUtc <= now)
            // Trashed-for-this-user notes don't nag; a still-pending reminder fires after restore.
            .Where(r => !db.NoteUserStates.Any(us =>
                us.NoteId == r.NoteId && us.UserId == r.UserId && us.IsTrashed))
            .OrderBy(r => r.RemindAtUtc)
            .Take(100)
            .ToListAsync(ct);

        if (due.Count == 0) return;

        var affectedUsers = new HashSet<Guid>();
        foreach (var reminder in due)
        {
            ReminderNotification? notification = null;
            try
            {
                notification = new ReminderNotification
                {
                    Id = Guid.NewGuid(),
                    OwnerId = reminder.UserId,
                    Type = NotificationType.Reminder,
                    NotificationText = NotificationText.Reminder(reminder.Note.Title),
                    Severity = "information",
                    IsActive = true,
                    CreatedAtUtc = now,
                    ReminderNoteId = reminder.NoteId,
                    ReminderNoteTitle = reminder.Note.Title,
                };
                db.Notifications.Add(notification);

                MoveOn(reminder, now);

                // Save per reminder so one poison row can't roll back the whole batch.
                await db.SaveChangesAsync(ct);
                affectedUsers.Add(reminder.UserId);
            }
            catch (OperationCanceledException) when (ct.IsCancellationRequested)
            {
                throw;
            }
            catch (Exception ex)
            {
                _logger.LogWarning(ex, "Failed to fire reminder for note {NoteId}, user {UserId}",
                    reminder.NoteId, reminder.UserId);
                // Forget this one only: it is tried again next tick. Clearing the whole tracker forgot
                // the reminders after it too, so they notified without being marked, and did so again.
                if (notification is not null) db.Entry(notification).State = EntityState.Detached;
                db.Entry(reminder).State = EntityState.Detached;
            }
        }

        // `notification` updates the bell; `notes` refreshes the chip (fired/advanced) on all devices.
        foreach (var userId in affectedUsers)
            await _notifier.NotifyAsync(userId, RealtimeResources.Notification, RealtimeResources.Notes);
    }

    /// <summary>
    /// What becomes of a reminder once it has gone off: a one-time reminder is marked fired, and a
    /// recurring one moves to its first occurrence after <paramref name="now"/>. Occurrences missed
    /// while the server was down are skipped, so a long outage brings one notification, not one per
    /// missed occurrence.
    /// </summary>
    /// <param name="reminder">The reminder that has just fired.</param>
    /// <param name="now">The time of this tick (UTC).</param>
    public static void MoveOn(NoteReminder reminder, DateTime now)
    {
        if (reminder.Recurrence == ReminderRecurrence.None)
        {
            reminder.FiredAtUtc = now;
            return;
        }

        reminder.RemindAtUtc = ReminderSchedule.NextAfter(
            reminder.FirstAtUtc,
            ReminderSchedule.ZoneOf(reminder.TimeZone),
            reminder.Recurrence,
            now);
    }
}
