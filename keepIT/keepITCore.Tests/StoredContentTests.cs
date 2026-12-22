using System.Net;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;
using keepITCore.Settings;
using keepITCore.Tests.TestHost;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Hosting;
using SixLabors.ImageSharp;
using SixLabors.ImageSharp.Metadata.Profiles.Exif;
using SixLabors.ImageSharp.PixelFormats;

namespace keepITCore.Tests;

/// <summary>What the server keeps of what it is sent: transparent pictures, a photo's GPS position,
/// characters a database can't hold, and two people's text.</summary>
public sealed class StoredContentTests
{
    private static MultipartFormDataContent Form(byte[] bytes, string name)
    {
        var file = new ByteArrayContent(bytes);
        file.Headers.ContentType = new MediaTypeHeaderValue("application/octet-stream");
        return new MultipartFormDataContent { { file, "file", name } };
    }

    private static async Task<JsonElement> CreateNoteAsync(HttpClient client, string? title, string? body)
    {
        var response = await client.PostAsJsonAsync("/api/notes", new { type = "Text", title, body });
        response.EnsureSuccessStatusCode();
        return await response.Content.ReadFromJsonAsync<JsonElement>();
    }

    /// <summary>A phone photo: a JPEG with a GPS position.</summary>
    private static byte[] PhotoWithGps()
    {
        using var photo = new Image<Rgba32>(40, 30);
        var exif = new ExifProfile();
        exif.SetValue(ExifTag.GPSLatitude, [new Rational(48), new Rational(12), new Rational(30)]);
        photo.Metadata.ExifProfile = exif;
        using var bytes = new MemoryStream();
        photo.SaveAsJpeg(bytes);
        return bytes.ToArray();
    }

    [Theory]
    [InlineData("")]
    [InlineData("?size=thumb")]
    [InlineData("?size=preview")]
    public async Task A_transparent_background_becomes_white_not_black(string size)
    {
        await using var api = new KeepItApiFactory();
        var client = await api.CreateSignedInClientAsync();
        var note = (await CreateNoteAsync(client, "logo", "")).GetProperty("id").GetGuid();
        // A black square on nothing, large enough to have a preview of its own.
        using var logo = new Image<Rgba32>(1500, 1500);
        logo.ProcessPixelRows(rows =>
        {
            for (var y = 500; y < 1000; y++) rows.GetRowSpan(y)[500..1000].Fill(new Rgba32(0, 0, 0, 255));
        });
        using var png = new MemoryStream();
        logo.SaveAsPng(png);

        var upload = await client.PostAsync($"/api/notes/{note}/media", Form(png.ToArray(), "logo.png"));
        var id = (await upload.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("id").GetGuid();
        using var stored = Image.Load<Rgba32>(await client.GetByteArrayAsync($"/api/notes/{note}/media/{id}{size}"));

        Assert.True(stored[2, 2].R > 250, $"the corner is {stored[2, 2]}");
        Assert.True(stored[stored.Width / 2, stored.Height / 2].R < 5);
    }

    [Fact]
    public async Task A_profile_picture_loses_its_gps_position_and_keeps_its_transparency()
    {
        await using var api = new KeepItApiFactory();
        var client = await api.CreateSignedInClientAsync();
        var me = (await client.GetFromJsonAsync<JsonElement>("/api/auth/me")).GetProperty("id").GetGuid();

        (await client.PostAsync("/api/settings/uploadProfileImage", Form(PhotoWithGps(), "me.jpg"))).EnsureSuccessStatusCode();
        using (var stored = Image.Load(await client.GetByteArrayAsync($"/api/settings/getProfileImage/{me}")))
            Assert.Null(stored.Metadata.ExifProfile);

        using var round = new Image<Rgba32>(20, 20);
        using var png = new MemoryStream();
        round.SaveAsPng(png);
        (await client.PostAsync("/api/settings/uploadProfileImage", Form(png.ToArray(), "me.png"))).EnsureSuccessStatusCode();
        using (var stored = Image.Load<Rgba32>(await client.GetByteArrayAsync($"/api/settings/getProfileImage/{me}")))
            Assert.Equal(0, stored[0, 0].A);

        // Named as an image, but not one that can be read.
        var broken = PhotoWithGps()[..20];
        var note = (await CreateNoteAsync(client, "n", "")).GetProperty("id").GetGuid();
        Assert.Equal(HttpStatusCode.BadRequest,
            (await client.PostAsync($"/api/notes/{note}/media", Form(broken, "me.jpg"))).StatusCode);
        Assert.Equal(HttpStatusCode.BadRequest,
            (await client.PostAsync("/api/settings/uploadProfileImage", Form(broken, "me.jpg"))).StatusCode);
    }

    [Fact]
    public async Task Profile_pictures_stored_before_are_cleaned_once()
    {
        await using var api = new KeepItApiFactory();
        var client = await api.CreateSignedInClientAsync();
        (await client.PostAsync("/api/settings/uploadProfileImage", Form(PhotoWithGps(), "me.jpg"))).EnsureSuccessStatusCode();
        var path = Directory.EnumerateFiles(api.DataRoot, "*.jpg", SearchOption.AllDirectories).Single();
        await File.WriteAllBytesAsync(path, PhotoWithGps()); // as 1.11 stored it
        var cleanup = api.Services.GetServices<IHostedService>().OfType<ProfileImageCleanupService>().Single();

        Assert.Equal(1, await cleanup.CleanAsync(CancellationToken.None));
        Assert.Equal(0, await cleanup.CleanAsync(CancellationToken.None));

        using var stored = Image.Load(await File.ReadAllBytesAsync(path));
        Assert.Null(stored.Metadata.ExifProfile);
        Assert.Equal((40, 30), (stored.Width, stored.Height));
    }

    [Fact]
    public async Task A_nul_character_is_left_out_instead_of_failing_the_save()
    {
        await using var api = new KeepItApiFactory();
        var client = await api.CreateSignedInClientAsync();

        var note = await CreateNoteAsync(client, "a\0b", "x\0");

        Assert.Equal("ab", note.GetProperty("title").GetString());
        Assert.Equal("x", note.GetProperty("body").GetString());
    }

    [Fact]
    public async Task Two_edits_of_one_text_are_merged_when_they_say_what_they_started_from()
    {
        await using var api = new KeepItApiFactory();
        var client = await api.CreateSignedInClientAsync();
        var id = (await CreateNoteAsync(client, "t", "one\ntwo\nthree")).GetProperty("id").GetGuid();
        async Task<string?> SaveAsync(string body, string? bodyBase)
        {
            var response = await client.PutAsJsonAsync($"/api/notes/{id}",
                new { type = "Text", title = "t", body, bodyBase, fields = new[] { "Body" } });
            response.EnsureSuccessStatusCode();
            return (await response.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("body").GetString();
        }

        await SaveAsync("ONE\ntwo\nthree", "one\ntwo\nthree");
        Assert.Equal("ONE\ntwo\nTHREE", await SaveAsync("one\ntwo\nTHREE", "one\ntwo\nthree"));
        // A client that doesn't say replaces the text, as it always did.
        Assert.Equal("new", await SaveAsync("new", null));
    }

    [Fact]
    public async Task Many_saves_at_once_lose_nobodys_line()
    {
        await using var api = new KeepItApiFactory();
        var client = await api.CreateSignedInClientAsync();
        var id = (await CreateNoteAsync(client, "t", "start")).GetProperty("id").GetGuid();

        await Task.WhenAll(Enumerable.Range(0, 12).Select(async i =>
            (await client.PutAsJsonAsync($"/api/notes/{id}",
                new { type = "Text", body = $"start\nline {i}.", bodyBase = "start", fields = new[] { "Body" } })).EnsureSuccessStatusCode()));

        var body = (await client.GetFromJsonAsync<JsonElement>($"/api/notes/{id}")).GetProperty("body").GetString()!;
        Assert.Equal(13, body.Split('\n').Distinct().Count());
    }
}
