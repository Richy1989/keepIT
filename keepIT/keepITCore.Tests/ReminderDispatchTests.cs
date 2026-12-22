using System.Net.Http.Json;
using System.Text.Json;
using keepITCore.Data;
using keepITCore.Notes;
using keepITCore.Tests.TestHost;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Diagnostics;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Hosting;

namespace keepITCore.Tests;

/// <summary>The dispatcher when a reminder can't be saved: the others go off once, and it goes off later.</summary>
public sealed class ReminderDispatchTests
{
    /// <summary>Fails the first save that holds a reminder's notification, as a database hiccup would.</summary>
    private sealed class FailOnce : SaveChangesInterceptor
    {
        public bool Armed { get; set; }

        public override ValueTask<InterceptionResult<int>> SavingChangesAsync(
            DbContextEventData eventData, InterceptionResult<int> result, CancellationToken cancellationToken = default)
        {
            if (Armed && eventData.Context!.ChangeTracker.Entries<ReminderNotification>().Any())
            {
                Armed = false;
                throw new DbUpdateException("made to fail");
            }
            return base.SavingChangesAsync(eventData, result, cancellationToken);
        }
    }

    [Fact]
    public async Task One_failed_reminder_does_not_make_the_others_go_off_twice()
    {
        var failing = new FailOnce();
        await using var api = new KeepItApiFactory
        {
            ServiceOverrides = s => s.ConfigureDbContext<AppDbContext>(b => b.AddInterceptors(failing)),
        };
        var client = await api.CreateSignedInClientAsync();
        for (var i = 0; i < 4; i++)
        {
            var created = await client.PostAsJsonAsync("/api/notes", new { type = "Text", title = $"r{i}", body = "" });
            var id = (await created.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("id").GetGuid();
            (await client.PutAsJsonAsync($"/api/notes/{id}/reminder",
                new { remindAtUtc = DateTime.UtcNow.AddMinutes(-10 + i), recurrence = "None" })).EnsureSuccessStatusCode();
        }
        var dispatcher = api.Services.GetServices<IHostedService>().OfType<ReminderDispatcherService>().Single();
        async Task<string[]> TickAsync()
        {
            await dispatcher.DispatchDueRemindersAsync(CancellationToken.None);
            var inbox = await client.GetFromJsonAsync<JsonElement>("/api/notifications");
            return inbox.EnumerateArray().Select(n => n.GetProperty("reminderNoteTitle").GetString()!).Order().ToArray();
        }

        failing.Armed = true;
        Assert.Equal(["r1", "r2", "r3"], await TickAsync());
        Assert.Equal(["r0", "r1", "r2", "r3"], await TickAsync());
        Assert.Equal(["r0", "r1", "r2", "r3"], await TickAsync());
    }
}
