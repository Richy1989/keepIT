using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;
using keepITCore.Data;
using keepITCore.SignalR;
using keepITCore.Tests.TestHost;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.DependencyInjection;

namespace keepITCore.Tests;

/// <summary>
/// The custom note order (issue #66): the <c>noteOrder</c> setting, <c>PUT api/notes/{id}/position</c>
/// and <c>NoteDto.sortKey</c>. The order is per user — collaborators on a shared note each arrange
/// their own grid — and a move names neighbours, so one queued offline still means "next to that note".
/// <para>Each test stands up its own host: sign-in is rate limited per host, and the import test
/// needs the import limiter to itself.</para>
/// </summary>
public sealed class NoteOrderTests
{
    private readonly CapturingRealtimeNotifier _realtime = new();

    private KeepItApiFactory NewApi() => new() { ServiceOverrides = s => s.AddSingleton<IRealtimeNotifier>(_realtime) };

    [Fact]
    public async Task The_order_starts_as_latest_first_and_an_update_without_it_keeps_it()
    {
        using var api = NewApi();
        var client = await api.CreateSignedInClientAsync();

        Assert.Equal("updated", (await SettingsAsync(client)).GetProperty("noteOrder").GetString());

        await SetOrderAsync(client, "custom");
        // An app from before the setting sends theme and accent alone.
        (await client.PutAsJsonAsync("/api/settings", new { theme = "dim", globalAccentColor = "forest" })).EnsureSuccessStatusCode();

        Assert.Equal("custom", (await SettingsAsync(client)).GetProperty("noteOrder").GetString());
    }

    [Fact]
    public async Task An_unknown_order_is_refused()
    {
        using var api = NewApi();
        var client = await api.CreateSignedInClientAsync();

        var response = await client.PutAsJsonAsync("/api/settings", new { theme = "dark", globalAccentColor = "forest", noteOrder = "alphabetical" });

        Assert.Equal(HttpStatusCode.BadRequest, response.StatusCode);
    }

    [Fact]
    public async Task New_notes_go_on_top_and_a_move_puts_a_note_between_its_neighbours()
    {
        using var api = NewApi();
        var client = await api.CreateSignedInClientAsync();
        var a = await CreateAsync(client, "A");
        var b = await CreateAsync(client, "B");
        var c = await CreateAsync(client, "C");
        await SetOrderAsync(client, "custom");

        Assert.Equal(new[] { c, b, a }, await GridAsync(client));

        // A dropped between C and B.
        var moved = await MoveAsync(client, a, after: c, before: b);
        Assert.Equal(new[] { c, a, b }, await GridAsync(client));

        // B dropped first: no note before it.
        await MoveAsync(client, b, after: null, before: c);
        Assert.Equal(new[] { b, c, a }, await GridAsync(client));

        // Arranging a note isn't editing it.
        var notes = await NotesAsync(client);
        Assert.Equal(moved.GetProperty("updatedAtUtc").GetString(), notes.Single(n => Id(n) == a).GetProperty("updatedAtUtc").GetString());
    }

    [Fact]
    public async Task Latest_first_ignores_the_custom_order()
    {
        using var api = NewApi();
        var client = await api.CreateSignedInClientAsync();
        var a = await CreateAsync(client, "A");
        var b = await CreateAsync(client, "B");
        await MoveAsync(client, a, after: null, before: b);
        await SetOrderAsync(client, "custom");
        Assert.Equal(new[] { a, b }, await GridAsync(client));

        await SetOrderAsync(client, "updated");

        Assert.Equal(new[] { b, a }, await GridAsync(client));
    }

    [Fact]
    public async Task Pinned_notes_stay_on_top_of_the_custom_order()
    {
        using var api = NewApi();
        var client = await api.CreateSignedInClientAsync();
        var a = await CreateAsync(client, "A");
        var b = await CreateAsync(client, "B");
        await SetOrderAsync(client, "custom");
        (await client.PatchAsJsonAsync($"/api/notes/{a}/state", new { isPinned = true })).EnsureSuccessStatusCode();

        Assert.Equal(new[] { a, b }, await GridAsync(client));
    }

    [Fact]
    public async Task Notes_from_before_custom_order_are_placed_newest_first_when_it_is_turned_on()
    {
        using var api = NewApi();
        var client = await api.CreateSignedInClientAsync();
        var a = await CreateAsync(client, "A");
        var b = await CreateAsync(client, "B");
        var c = await CreateAsync(client, "C");
        // As a database from before the order existed has them.
        await WithDbAsync(api, db => db.NoteUserStates.ExecuteUpdateAsync(s => s.SetProperty(us => us.SortKey, (string?)null)));
        // A was edited last, so latest first shows it on top.
        (await client.PutAsJsonAsync($"/api/notes/{a}", new { type = "Text", title = "A, edited" })).EnsureSuccessStatusCode();

        await SetOrderAsync(client, "custom");

        Assert.Equal(new[] { a, c, b }, await GridAsync(client));
        Assert.All(await NotesAsync(client), n => Assert.NotNull(n.GetProperty("sortKey").GetString()));
    }

    [Fact]
    public async Task A_move_whose_neighbours_are_gone_leaves_the_note_where_it_was()
    {
        using var api = NewApi();
        var client = await api.CreateSignedInClientAsync();
        var a = await CreateAsync(client, "A");
        var b = await CreateAsync(client, "B");
        await SetOrderAsync(client, "custom");

        await MoveAsync(client, a, after: Guid.NewGuid().ToString(), before: Guid.NewGuid().ToString());

        Assert.Equal(new[] { b, a }, await GridAsync(client));
    }

    [Fact]
    public async Task A_note_nobody_shared_with_the_caller_cannot_be_moved()
    {
        using var api = NewApi();
        var owner = await api.CreateSignedInClientAsync();
        var stranger = await api.CreateSignedInClientAsync();
        var note = await CreateAsync(owner, "Mine");

        var response = await stranger.PutAsJsonAsync($"/api/notes/{note}/position", new { afterNoteId = (string?)null, beforeNoteId = (string?)null });

        Assert.Equal(HttpStatusCode.NotFound, response.StatusCode);
    }

    [Fact]
    public async Task Each_person_on_a_shared_note_arranges_their_own_grid_and_only_their_devices_hear_of_it()
    {
        using var api = NewApi();
        var (anna, annaId) = await SignInAsync(api);
        var (ben, benId) = await SignInAsync(api);
        var shared = await CreateAsync(anna, "Trip");
        var annas = await CreateAsync(anna, "Anna's own");
        var bens = await CreateAsync(ben, "Ben's own");
        await ShareAsync(anna, shared, ben);
        await SetOrderAsync(anna, "custom");
        await SetOrderAsync(ben, "custom");
        // An accepted note arrives on top, like one the user made.
        Assert.Equal(new[] { shared, bens }, await GridAsync(ben));

        _realtime.Pushes.Clear();
        await MoveAsync(ben, shared, after: bens, before: null);

        Assert.Equal(new[] { bens, shared }, await GridAsync(ben));
        Assert.Equal(new[] { annas, shared }, await GridAsync(anna));
        Assert.Contains(_realtime.Pushes, p => p.UserId == benId && p.Resources.Contains(RealtimeResources.Notes));
        Assert.DoesNotContain(_realtime.Pushes, p => p.UserId == annaId);
    }

    [Fact]
    public async Task Imported_notes_arrive_on_top_in_the_order_they_had()
    {
        using var api = NewApi();
        var client = await api.CreateSignedInClientAsync();
        var a = await CreateAsync(client, "A");
        var b = await CreateAsync(client, "B");
        var c = await CreateAsync(client, "C");
        await SetOrderAsync(client, "custom");
        await MoveAsync(client, a, after: null, before: c); // A, C, B
        var archive = await (await client.GetAsync("/api/export")).Content.ReadAsByteArrayAsync();

        using var form = new MultipartFormDataContent();
        var file = new ByteArrayContent(archive);
        file.Headers.ContentType = new MediaTypeHeaderValue("application/zip");
        form.Add(file, "file", "keepit-export.zip");
        (await client.PostAsync("/api/import", form)).EnsureSuccessStatusCode();

        var titles = (await NotesAsync(client)).Select(n => n.GetProperty("title").GetString()).ToList();
        Assert.Equal(new[] { "A", "C", "B", "A", "C", "B" }, titles);
        Assert.Equal(new[] { a, c, b }, (await GridAsync(client)).Skip(3));
    }

    private static async Task<JsonElement> SettingsAsync(HttpClient client) =>
        await client.GetFromJsonAsync<JsonElement>("/api/settings");

    private static async Task SetOrderAsync(HttpClient client, string order) =>
        (await client.PutAsJsonAsync("/api/settings", new { theme = "dark", globalAccentColor = "forest", noteOrder = order }))
            .EnsureSuccessStatusCode();

    private static async Task<string> CreateAsync(HttpClient client, string title) =>
        Id(await (await client.PostAsJsonAsync("/api/notes", new { type = "Text", title })).Content.ReadFromJsonAsync<JsonElement>());

    private static async Task<JsonElement> MoveAsync(HttpClient client, string id, string? after, string? before)
    {
        var response = await client.PutAsJsonAsync($"/api/notes/{id}/position", new { afterNoteId = after, beforeNoteId = before });
        response.EnsureSuccessStatusCode();
        return await response.Content.ReadFromJsonAsync<JsonElement>();
    }

    private static async Task<List<JsonElement>> NotesAsync(HttpClient client) =>
        (await client.GetFromJsonAsync<JsonElement>("/api/notes")).EnumerateArray().ToList();

    private static async Task<string[]> GridAsync(HttpClient client) =>
        (await NotesAsync(client)).Select(Id).ToArray();

    private static string Id(JsonElement note) => note.GetProperty("id").GetString()!;

    private static async Task WithDbAsync(KeepItApiFactory api, Func<AppDbContext, Task> work)
    {
        using var scope = api.Services.CreateScope();
        await work(scope.ServiceProvider.GetRequiredService<AppDbContext>());
    }

    private static async Task<(HttpClient Client, Guid Id)> SignInAsync(KeepItApiFactory api)
    {
        var client = await api.CreateSignedInClientAsync();
        var me = await client.GetFromJsonAsync<JsonElement>("/api/auth/me");
        return (client, Guid.Parse(me.GetProperty("id").GetString()!));
    }

    private static async Task ShareAsync(HttpClient owner, string note, HttpClient invitee)
    {
        var email = (await invitee.GetFromJsonAsync<JsonElement>("/api/auth/me")).GetProperty("email").GetString();
        (await owner.PostAsJsonAsync($"/api/notes/{note}/shares", new { email, role = "Editor" })).EnsureSuccessStatusCode();
        var invite = (await invitee.GetFromJsonAsync<JsonElement>("/api/notifications"))
            .EnumerateArray()
            .Single(n => n.TryGetProperty("sharedNoteId", out var id) && id.GetString() == note);
        (await invitee.PostAsJsonAsync($"/api/notifications/{invite.GetProperty("id").GetString()}/respond", new { accept = true }))
            .EnsureSuccessStatusCode();
    }
}
