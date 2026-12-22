using System.Net;
using System.Net.Http.Json;
using System.Text.Json;
using keepITCore.Data;
using keepITCore.Infrastructure.Security;
using keepITCore.Tests.TestHost;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.DependencyInjection;

namespace keepITCore.Tests;

/// <summary>What stops guessing at an account from inside a session, and what a password change ends.</summary>
public sealed class AccountProtectionTests
{
    private const string Password = "Test-password-1";

    private static async Task<HttpClient> SignInAsync(KeepItApiFactory api, string email, string password = Password)
    {
        var client = api.CreateClient();
        var login = await client.PostAsJsonAsync("/api/auth/login", new { email, password });
        login.EnsureSuccessStatusCode();
        var token = (await login.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("accessToken").GetString();
        client.DefaultRequestHeaders.Authorization = new("Bearer", token);
        return client;
    }

    [Theory]
    [InlineData("changepassword")]
    [InlineData("delete-account")]
    [InlineData("two-factor/setup")]
    public async Task Wrong_passwords_inside_a_session_lock_the_account(string endpoint)
    {
        await using var api = new KeepItApiFactory();
        var email = await api.RegisterUserAsync();
        using var client = await SignInAsync(api, email);
        Task<HttpResponseMessage> TryAsync(string password) => client.PostAsJsonAsync("/api/auth/" + endpoint,
            new { password, currentPassword = password, newPassword = "New-password-2" });

        for (var i = 0; i < 5; i++)
            Assert.Equal(HttpStatusCode.BadRequest, (await TryAsync($"wrong-{i}")).StatusCode);

        // Even the right one now, and with an answer that says why.
        var locked = await TryAsync(Password);
        Assert.Equal(HttpStatusCode.BadRequest, locked.StatusCode);
        Assert.Contains("Too many wrong attempts", await locked.Content.ReadAsStringAsync());
    }

    [Fact]
    public async Task Wrong_codes_when_turning_two_factor_off_lock_the_account()
    {
        await using var api = new KeepItApiFactory();
        var email = await api.RegisterUserAsync();
        using var client = await SignInAsync(api, email);
        using var scope = api.Services.CreateScope();
        var db = scope.ServiceProvider.GetRequiredService<AppDbContext>();
        await db.Users.ExecuteUpdateAsync(s => s.SetProperty(u => u.TwoFactorEnabled, true));

        for (var i = 0; i < 5; i++)
            await client.PostAsJsonAsync("/api/auth/two-factor/disable", new { password = Password, code = $"00000{i}" });

        // The right password in between must not have started the count again.
        Assert.NotNull((await db.Users.AsNoTracking().SingleAsync()).LockoutEnd);
    }

    [Fact]
    public async Task A_password_change_ends_other_devices_access_at_once()
    {
        await using var api = new KeepItApiFactory();
        var email = await api.RegisterUserAsync();
        using var here = await SignInAsync(api, email);
        using var elsewhere = await SignInAsync(api, email);
        Assert.Equal(HttpStatusCode.OK, (await elsewhere.GetAsync("/api/notes")).StatusCode);

        var changed = await here.PostAsJsonAsync("/api/auth/changepassword",
            new { currentPassword = Password, newPassword = "New-password-2" });
        changed.EnsureSuccessStatusCode();

        Assert.Equal(HttpStatusCode.Unauthorized, (await elsewhere.GetAsync("/api/notes")).StatusCode);
        Assert.Equal(HttpStatusCode.Unauthorized, (await elsewhere.PostAsync("/api/auth/refresh", null)).StatusCode);
        // The device that changed it goes on with what it was given.
        var token = (await changed.Content.ReadFromJsonAsync<JsonElement>()).GetProperty("accessToken").GetString();
        here.DefaultRequestHeaders.Authorization = new("Bearer", token);
        Assert.Equal(HttpStatusCode.OK, (await here.GetAsync("/api/notes")).StatusCode);
    }

    /// <summary>
    /// A sign-in for an email nobody has takes as long as one with a wrong password. The two are
    /// compared by their medians, and generously: without the wait it was twenty times quicker.
    /// </summary>
    [Fact]
    public async Task An_unknown_email_is_refused_no_sooner_than_a_known_one()
    {
        await using var api = new KeepItApiFactory();
        var email = await api.RegisterUserAsync();
        using var client = api.CreateClient();
        async Task<double> TimeAsync(string who)
        {
            var watch = System.Diagnostics.Stopwatch.StartNew();
            await client.PostAsJsonAsync("/api/auth/login", new { email = who, password = "Wrong-password-1" });
            return watch.Elapsed.TotalMilliseconds;
        }
        await TimeAsync("warm-up@example.com");
        var known = new List<double>();
        var unknown = new List<double>();
        for (var i = 0; i < 3; i++)
        {
            known.Add(await TimeAsync(email));
            unknown.Add(await TimeAsync($"nobody-{i}@example.com"));
        }

        Assert.True(unknown.Order().ElementAt(1) > known.Order().ElementAt(1) / 3,
            $"known {string.Join(", ", known)} ms; unknown {string.Join(", ", unknown)} ms");
    }

    [Theory]
    [InlineData("203.0.113.7", "203.0.113.7")]
    [InlineData("::ffff:203.0.113.7", "203.0.113.7")]
    [InlineData("2001:db8:1:2:aaaa:bbbb:cccc:dddd", "2001:db8:1:2::/64")]
    [InlineData("2001:db8:1:2::1", "2001:db8:1:2::/64")]
    [InlineData("2001:db8:1:3::1", "2001:db8:1:3::/64")]
    [InlineData("::1", "::1")]
    public void One_ipv6_network_is_one_client(string address, string expected) =>
        Assert.Equal(expected, SecurityServiceExtensions.ClientKey(IPAddress.Parse(address)));
}
