using System.IdentityModel.Tokens.Jwt;
using System.Text;
using keepITCore.Data;
using Microsoft.AspNetCore.Authentication.JwtBearer;
using Microsoft.AspNetCore.Identity;
using Microsoft.EntityFrameworkCore;
using Microsoft.IdentityModel.Tokens;

namespace keepITCore.Auth;

/// <summary>
/// Registers the authentication stack — establishing <em>who the caller is</em>: ASP.NET Core
/// Identity for user/password management, and JWT bearer validation for incoming requests. Kept out
/// of Program.cs so the startup file stays a readable outline; this is a different concern from the
/// edge abuse-protection in <c>SecurityServiceExtensions</c>.
/// </summary>
public static class AuthenticationServiceExtensions
{
    /// <summary>
    /// Adds Identity Core for user and password management. No cookie sign-in is configured — the
    /// app is JWT-only — so this registers just the user store, roles, and token providers.
    /// </summary>
    public static IServiceCollection AddAppIdentity(this IServiceCollection services)
    {
        services
            .AddIdentityCore<ApplicationUser>(options =>
            {
                options.User.RequireUniqueEmail = true;
                options.Password.RequiredLength = 8;

                // Per-account lockout: the per-IP rate limit alone doesn't stop a distributed
                // password-guessing run against one account. Five failures locks the account for
                // 15 minutes; AuthController counts failures via AccessFailedAsync on bad passwords.
                options.Lockout.AllowedForNewUsers = true;
                options.Lockout.MaxFailedAccessAttempts = 5;
                options.Lockout.DefaultLockoutTimeSpan = TimeSpan.FromMinutes(15);
            })
            .AddRoles<IdentityRole<Guid>>()
            .AddEntityFrameworkStores<AppDbContext>()
            .AddDefaultTokenProviders();

        // Password-reset (and other data-protection) tokens default to a 1-day lifespan; a reset
        // link sitting in an inbox is an account-takeover key, so cap it at 2 hours. Tokens are
        // also single-use: a successful reset rolls the security stamp, voiding older tokens.
        services.Configure<DataProtectionTokenProviderOptions>(options =>
            options.TokenLifespan = TimeSpan.FromHours(2));

        return services;
    }

    /// <summary>
    /// Configures JWT bearer authentication and authorization. Validates the issuer, audience,
    /// signing key, and lifetime, and keeps the raw <c>sub</c> claim (no inbound claim remapping) so
    /// it can be read back as the user id.
    /// </summary>
    /// <param name="services">The service collection.</param>
    /// <param name="jwtOptions">The bound JWT options (issuer, audience, signing key).</param>
    public static IServiceCollection AddJwtBearerAuthentication(this IServiceCollection services, JwtOptions jwtOptions)
    {
        JwtSecurityTokenHandler.DefaultMapInboundClaims = false; // keep "sub" instead of remapping it

        services
            .AddAuthentication(JwtBearerDefaults.AuthenticationScheme)
            .AddJwtBearer(options =>
            {
                options.MapInboundClaims = false;
                options.TokenValidationParameters = new TokenValidationParameters
                {
                    ValidateIssuer = true,
                    ValidIssuer = jwtOptions.Issuer,
                    ValidateAudience = true,
                    ValidAudience = jwtOptions.Audience,
                    ValidateIssuerSigningKey = true,
                    IssuerSigningKey = new SymmetricSecurityKey(Encoding.UTF8.GetBytes(jwtOptions.Key)),
                    ValidateLifetime = true,
                    ClockSkew = TimeSpan.FromSeconds(30),
                    NameClaimType = JwtRegisteredClaimNames.Sub,
                };

                // Browser WebSockets can't send an Authorization header, so the SignalR client
                // passes the access token as ?access_token=... on the hub URL. Lift it onto the
                // request here, scoped to the hub path so normal HTTP endpoints stay header-only.
                options.Events = new JwtBearerEvents
                {
                    OnMessageReceived = context =>
                    {
                        var accessToken = context.Request.Query["access_token"];
                        var path = context.HttpContext.Request.Path;
                        if (!string.IsNullOrEmpty(accessToken) &&
                            path.StartsWithSegments("/api/realtime"))
                        {
                            context.Token = accessToken;
                        }
                        return Task.CompletedTask;
                    },

                    // A token is signed for a user, not checked against one, so it would outlive the
                    // account it names: after the account is deleted, another device's token kept
                    // reading an empty account and failed every write on a foreign key, until it
                    // expired. Refusing it as unauthenticated instead is what makes that device ask
                    // for a refresh, be told no, and sign out. One primary-key lookup per request
                    // (per connection for the hub), which the database answers from its index. The
                    // same lookup refuses a token from before a password change: the device it is on
                    // asks for a refresh, and gets one only if its session was kept. A token without
                    // the mark is from before the server's update and is let live out its minutes.
                    OnTokenValidated = async context =>
                    {
                        var sub = context.Principal?.FindFirst(JwtRegisteredClaimNames.Sub)?.Value;
                        var db = context.HttpContext.RequestServices.GetRequiredService<AppDbContext>();
                        var account = Guid.TryParse(sub, out var userId)
                            ? await db.Users.Where(u => u.Id == userId)
                                .Select(u => new { u.PasswordHash })
                                .FirstOrDefaultAsync(context.HttpContext.RequestAborted)
                            : null;
                        if (account is null)
                        {
                            context.Fail("The account this token was issued for no longer exists.");
                            return;
                        }

                        var mark = context.Principal?.FindFirst(TokenService.PasswordMarkClaim)?.Value;
                        var tokens = context.HttpContext.RequestServices.GetRequiredService<ITokenService>();
                        if (mark is not null && mark != tokens.PasswordMark(account.PasswordHash))
                            context.Fail("The password was changed after this token was issued.");
                    },
                };
            });

        services.AddAuthorization();

        return services;
    }
}
