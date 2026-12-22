using System.IO.Compression;
using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;
using keepITCore.Data;
using keepITCore.Notes;
using keepITCore.Service;
using keepITCore.Tests.TestHost;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Hosting;

namespace keepITCore.Tests;

/// <summary>What bounds the disk: the total per user, the free space kept, what an archive may unpack
/// to, and the sweep that must not take the files of an import still running.</summary>
public sealed class StorageLimitTests
{
    private static MultipartFormDataContent Form(byte[] bytes, string name)
    {
        var file = new ByteArrayContent(bytes);
        file.Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream");
        return new MultipartFormDataContent { { file, "file", name } };
    }

    private static async Task<Guid> CreateNoteAsync(HttpClient client)
    {
        var response = await client.PostAsJsonAsync("/api/notes", new { type = "Text", title = "n", body = "" });
        response.EnsureSuccessStatusCode();
        return (await response.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("id").GetGuid();
    }

    /// <summary>A GIF of <paramref name="size"/> bytes: stored as uploaded, so its size is what is counted.</summary>
    private static byte[] Gif(int size)
    {
        var bytes = new byte[size];
        TestImages.Gif(4, 4).CopyTo(bytes, 0);
        return bytes;
    }

    private static long BytesOnDisk(KeepItApiFactory api) =>
        Directory.EnumerateFiles(Path.Combine(api.DataRoot, "users"), "*", SearchOption.AllDirectories)
            .Sum(p => new FileInfo(p).Length);

    /// <summary>An archive with one 1 MB image that <paramref name="uses"/> notes each name as theirs.</summary>
    private static byte[] Archive(int uses, int entries = 1)
    {
        using var buffer = new MemoryStream();
        using (var zip = new ZipArchive(buffer, ZipArchiveMode.Create, leaveOpen: true))
        {
            var note = Guid.NewGuid();
            var media = Enumerable.Range(0, entries).Select(_ => Guid.NewGuid()).ToArray();
            using (var manifest = zip.CreateEntry("keepit-export.json").Open())
                JsonSerializer.Serialize(manifest, new
                {
                    schemaVersion = 1,
                    lists = Array.Empty<object>(),
                    notes = Enumerable.Range(0, uses).Select(_ => new
                    {
                        id = note, type = "Text", title = "t",
                        media = media.Select((id, order) => new { id, order }),
                    }),
                });
            foreach (var id in media)
                using (var entry = zip.CreateEntry($"media/{note}/{id}.gif").Open())
                    entry.Write(Gif(1024 * 1024));
        }
        return buffer.ToArray();
    }

    [Fact]
    public async Task A_user_over_their_total_can_add_nothing_and_can_again_after_deleting()
    {
        await using var api = new KeepItApiFactory { Settings = { ["App:Media:MaxBytesPerUser"] = "250000" } };
        var client = await api.CreateSignedInClientAsync();
        var note = await CreateNoteAsync(client);

        var first = await client.PostAsync($"/api/notes/{note}/media", Form(Gif(200_000), "a.gif"));
        Assert.Equal(HttpStatusCode.Created, first.StatusCode);
        var refused = await client.PostAsync($"/api/notes/{note}/media", Form(Gif(100_000), "b.gif"));
        Assert.Equal(HttpStatusCode.RequestEntityTooLarge, refused.StatusCode);
        Assert.Equal(MediaQuota.FullMessage, await refused.Content.ReadAsStringAsync());

        // Another user's space is their own.
        var other = await api.CreateSignedInClientAsync();
        var theirs = await CreateNoteAsync(other);
        Assert.Equal(HttpStatusCode.Created,
            (await other.PostAsync($"/api/notes/{theirs}/media", Form(Gif(100_000), "c.gif"))).StatusCode);

        var id = (await first.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("id").GetGuid();
        (await client.DeleteAsync($"/api/notes/{note}/media/{id}")).EnsureSuccessStatusCode();
        Assert.Equal(HttpStatusCode.Created,
            (await client.PostAsync($"/api/notes/{note}/media", Form(Gif(100_000), "b.gif"))).StatusCode);
    }

    [Fact]
    public async Task Nothing_is_stored_when_the_disk_would_fill_up()
    {
        await using var api = new KeepItApiFactory { Settings = { ["App:Media:MinFreeDiskBytes"] = long.MaxValue.ToString() } };
        var client = await api.CreateSignedInClientAsync();
        var note = await CreateNoteAsync(client);

        var refused = await client.PostAsync($"/api/notes/{note}/media", Form(TestImages.Png(20, 20), "a.png"));

        Assert.Equal(HttpStatusCode.RequestEntityTooLarge, refused.StatusCode);
    }

    [Fact]
    public async Task An_archive_naming_one_image_many_times_stores_it_once()
    {
        await using var api = new KeepItApiFactory();
        var client = await api.CreateSignedInClientAsync();

        var response = await client.PostAsync("/api/import", Form(Archive(uses: 50), "e.zip"));

        response.EnsureSuccessStatusCode();
        var result = await response.Content.ReadFromJsonAsync<JsonElement>();
        Assert.Equal(50, result.GetProperty("notesImported").GetInt32());
        Assert.Equal(1, result.GetProperty("attachmentsImported").GetInt32());
        Assert.True(BytesOnDisk(api) < 2 * 1024 * 1024);
    }

    [Fact]
    public async Task An_import_stops_storing_images_at_the_total_and_keeps_the_notes()
    {
        await using var api = new KeepItApiFactory { Settings = { ["App:Media:MaxBytesPerUser"] = "3500000" } };
        var client = await api.CreateSignedInClientAsync();

        var response = await client.PostAsync("/api/import", Form(Archive(uses: 1, entries: 8), "e.zip"));

        response.EnsureSuccessStatusCode();
        var result = await response.Content.ReadFromJsonAsync<JsonElement>();
        Assert.Equal(1, result.GetProperty("notesImported").GetInt32());
        Assert.Equal(3, result.GetProperty("attachmentsImported").GetInt32());
        Assert.Equal(5, result.GetProperty("attachmentsSkipped").GetInt32());
        Assert.Single(result.GetProperty("warnings").EnumerateArray());
    }

    [Fact]
    public async Task A_manifest_of_millions_of_empty_objects_is_refused()
    {
        await using var api = new KeepItApiFactory();
        var client = await api.CreateSignedInClientAsync();
        using var buffer = new MemoryStream();
        using (var zip = new ZipArchive(buffer, ZipArchiveMode.Create, leaveOpen: true))
        using (var manifest = new StreamWriter(zip.CreateEntry("keepit-export.json").Open()))
        {
            manifest.Write("{\"schemaVersion\":1,\"notes\":[{}");
            for (var i = 0; i < 1_100_000; i++) manifest.Write(",{}");
            manifest.Write("]}");
        }

        var response = await client.PostAsync("/api/import", Form(buffer.ToArray(), "e.zip"));

        Assert.Equal(HttpStatusCode.BadRequest, response.StatusCode);
        Assert.Equal(0, (await client.GetFromJsonAsync<JsonElement>("/api/notes")).GetArrayLength());
    }

    [Fact]
    public async Task The_sweep_leaves_a_fresh_folder_without_a_note_and_takes_an_old_one()
    {
        await using var api = new KeepItApiFactory();
        var client = await api.CreateSignedInClientAsync();
        var kept = await CreateNoteAsync(client);
        (await client.PostAsync($"/api/notes/{kept}/media", Form(TestImages.Png(20, 20), "a.png"))).EnsureSuccessStatusCode();
        var folders = Directory.GetParent(Directory.EnumerateDirectories(api.DataRoot, kept.ToString(), SearchOption.AllDirectories).Single())!;
        // What an import still running has written: images, and no note in the database yet.
        var running = folders.CreateSubdirectory(Guid.NewGuid().ToString());
        File.WriteAllText(Path.Combine(running.FullName, "a.jpg"), "x");
        var orphan = folders.CreateSubdirectory(Guid.NewGuid().ToString());
        File.WriteAllText(Path.Combine(orphan.FullName, "a.jpg"), "x");
        var old = DateTime.UtcNow - MediaOrphanSweepService.MinAge - TimeSpan.FromHours(1);
        Directory.SetLastWriteTimeUtc(orphan.FullName, old);
        Directory.SetLastWriteTimeUtc(Path.Combine(folders.FullName, kept.ToString()), old);

        await api.Services.GetServices<IHostedService>().OfType<MediaOrphanSweepService>().Single()
            .SweepAsync(CancellationToken.None);

        Assert.True(Directory.Exists(running.FullName));
        Assert.False(Directory.Exists(orphan.FullName));
        Assert.True(Directory.Exists(Path.Combine(folders.FullName, kept.ToString())));
    }
}
