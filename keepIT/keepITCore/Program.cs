using keepITCore.Auth;
using keepITCore.Data;
using keepITCore.Infrastructure;
using keepITCore.Infrastructure.Email;
using keepITCore.Infrastructure.Security;
using keepITCore.Service;
using keepITCore.SignalR;
using Microsoft.AspNetCore.DataProtection;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.SignalR;
using Microsoft.EntityFrameworkCore;
using Microsoft.EntityFrameworkCore.Diagnostics;
using Scalar.AspNetCore;
using Serilog;
using System.Text.Json.Serialization;

var builder = WebApplication.CreateBuilder(args);

// ---- Logging (Serilog: clean colored console, levels from the "Serilog" config section) ----
builder.AddSerilogLogging();

// ---- Options ----
builder.Services.Configure<JwtOptions>(builder.Configuration.GetSection(JwtOptions.SectionName));
builder.Services.Configure<RefreshCookieOptions>(builder.Configuration.GetSection(RefreshCookieOptions.SectionName));
builder.Services.Configure<MediaOptions>(builder.Configuration.GetSection(MediaOptions.SectionName));

var jwtOptions = builder.Configuration.GetSection(JwtOptions.SectionName).Get<JwtOptions>() ?? 
    throw new InvalidOperationException("JWT: jwt options could not cteated. Config mighe be missing.");

if (string.IsNullOrWhiteSpace(jwtOptions.Key) || jwtOptions.Key.Length < 32)
{
    throw new InvalidOperationException(
        "Jwt:Key must be a random secret of at least 32 characters. Set Jwt__Key via the environment.");
}

// Emailed links (password reset) are built only from App:PublicBaseUrl, never from the request. A
// malformed value is refused here, like a bad Jwt:Key, rather than on the first reset request.
var publicBaseUrl = PublicBaseUrl.Read(builder.Configuration);
var emailOptions = builder.Configuration.GetSection(EmailOptions.SectionName).Get<EmailOptions>() ?? new EmailOptions();
var emailDelivered = emailOptions.IsConfigured;

// ---- Common data folder + database provider selection ----
var dataRoot = FolderManagement.EnsureDataRoot(builder.Configuration, builder.Environment);
var postgresConnection = DatabaseSetup.ResolvePostgresConnectionString(builder.Configuration);

builder.Services.AddDbContext<AppDbContext>(options =>
{
    if (postgresConnection is not null)
    {
        options.UseNpgsql(postgresConnection);
    }
    else
    {
        // We use Microsoft.EntityFrameworkCore.Sqlite.Core (no native bundle) plus the patched
        // SourceGear.sqlite3 native binary, to avoid the vulnerable SQLitePCLRaw.lib.e_sqlite3.
        // Without an auto-initializing bundle we must register the provider ourselves.
        SQLitePCL.raw.SetProvider(new SQLitePCL.SQLite3Provider_e_sqlite3());
        options.UseSqlite(DatabaseSetup.SqliteConnectionString(dataRoot));
    }

    // Reads that load several of a note's collections split them into a query each (see
    // ReadSnapshot). A new one that forgets fails in development and the tests, where it is seen;
    // the warning means nothing to an operator.
    options.ConfigureWarnings(w => _ = builder.Environment.IsDevelopment()
        ? w.Throw(RelationalEventId.MultipleCollectionIncludeWarning)
        : w.Ignore(RelationalEventId.MultipleCollectionIncludeWarning));
});

// Keep Data Protection keys inside the common data folder too (cookie/token protection).
builder.Services.AddDataProtection()
    .PersistKeysToFileSystem(new DirectoryInfo(Path.Combine(dataRoot, "keys")));

// /api/health: the database and the data folder, for Docker's HEALTHCHECK and uptime monitors.
builder.Services.AddKeepItHealthChecks(dataRoot);

// ---- Authentication (who the caller is): Identity for users/passwords, JWT bearer for requests ----
builder.Services.AddAppIdentity();
builder.Services.AddJwtBearerAuthentication(jwtOptions);

// ---- Edge protection: trust the proxy's forwarded headers, then throttle abusive callers ----
builder.Services.AddProxyForwardedHeaders(builder.Configuration);
builder.Services.AddKeepItRateLimiting(builder.Configuration);

// ---- CORS (frontend is a separate origin; cookies require AllowCredentials + explicit origins) ----
var corsOrigins = builder.Configuration.GetSection("Cors:AllowedOrigins").Get<string[]>() ?? [];
builder.Services.AddCors(options =>
    options.AddPolicy("frontend", policy => policy
        .WithOrigins(corsOrigins)
        .AllowAnyHeader()
        .AllowAnyMethod()
        .AllowCredentials()));

// ---- Outbound email (password-reset links): SMTP when configured, else logged ----
builder.Services.AddAppEmail(builder.Configuration);

// ---- App services ----
builder.Services.AddScoped<ITokenService, TokenService>();
// Central "own OR shared" note authorization + realtime recipient resolution (used by note endpoints).
builder.Services.AddScoped<keepITCore.Notes.NoteAccessService>();
builder.Services.AddScoped<keepITCore.Notes.NoteContentWriter>();
builder.Services.AddScoped<keepITCore.Notes.NoteOrderService>();
builder.Services.AddScoped<keepITCore.Notes.NoteMediaReader>();
builder.Services.AddScoped<keepITCore.Notes.PublicLinkService>();
builder.Services.AddScoped<AccountDeletionService>();
builder.Services.AddScoped<TwoFactorService>();
builder.Services
    .AddControllers()
     .ConfigureApiBehaviorOptions(options =>
     {
         options.InvalidModelStateResponseFactory = context =>
         {
             var firstError = context.ModelState
                 .Where(kv => kv.Value?.Errors.Count > 0)
                 .SelectMany(kv => kv.Value!.Errors.Select(e => e.ErrorMessage))
                 .FirstOrDefault();

             var problem = new ValidationProblemDetails(context.ModelState)
             {
                 Title = "Validation failed",
                 Detail = firstError ?? "Please check your input and try again.",
             };
             return new BadRequestObjectResult(problem) { ContentTypes = { "application/problem+json" } };
         };
     })
    // Serialize enums (e.g. NoteType) as strings so the generated TS client gets a union of names.
    .AddJsonOptions(o =>
    {
        o.JsonSerializerOptions.Converters.Add(new JsonStringEnumConverter());
        o.JsonSerializerOptions.Converters.Add(new NulStrippingStringConverter());
    });
builder.Services.AddOpenApi(options =>
{
    options.AddDocumentTransformer<BearerSecuritySchemeTransformer>();
    // Emit clean number schemas (drop .NET's lenient integer-or-string union) for the TS client.
    options.AddSchemaTransformer<NumericSchemaTransformer>();
    // Mark non-nullable properties required, so the generated client can actually enforce the
    // contract instead of typing every field as optional.
    options.AddSchemaTransformer<RequiredPropertiesSchemaTransformer>();
});

//Adding a service which helps in creating images
builder.Services.AddScoped<ImageService>();

// Note image attachments: bytes on disk behind a port, so S3/MinIO can replace it without
// touching a caller. Stateless, so a singleton.
builder.Services.AddSingleton<IMediaStorage, DiskMediaStorage>();
// Validates uploads, strips EXIF (phone photos carry GPS) and builds the grid thumbnail.
builder.Services.AddScoped<NoteMediaProcessor>();
// How much more a user may store.
builder.Services.AddScoped<MediaQuota>();

//Add the SignalR Service
builder.Services.AddSignalR();
// Route Clients.User(...) by the JWT "sub" claim (our tokens don't emit NameIdentifier).
builder.Services.AddSingleton<IUserIdProvider, SubUserIdProvider>();
// Lets controllers push change signals to a user's other devices after a mutation.
builder.Services.AddSingleton<IRealtimeNotifier, RealtimeNotifier>();
// Fires due note reminders (creates the notification + realtime push).
builder.Services.AddHostedService<keepITCore.Notes.ReminderDispatcherService>();
// Daily safety net: removes media folders whose note is gone (bytes are written before the row).
builder.Services.AddHostedService<keepITCore.Notes.MediaOrphanSweepService>();
// Once per start: takes the metadata out of profile pictures stored before uploads were cleaned.
builder.Services.AddHostedService<keepITCore.Settings.ProfileImageCleanupService>();

var app = builder.Build();

// ---- Database init: Postgres uses migrations; SQLite is created from the model ----
using (var scope = app.Services.CreateScope())
{
    var db = scope.ServiceProvider.GetRequiredService<AppDbContext>();
    if (db.Database.IsNpgsql())
    {
        db.Database.Migrate();
    }
    else
    {
        // EnsureCreated builds the schema for a *new* file and does nothing at all to an existing
        // one, so an instance created before a schema change never gains the new tables and the
        // first query touching one fails with "no such table". Reconcile picks up that slack.
        db.Database.EnsureCreated();
        SqliteSchemaReconciler.Reconcile(db, app.Logger);
    }
}

// An operator command instead of the server: `disable-two-factor <email>`, for someone who lost
// both their authenticator and their recovery codes. After the database init, so it works on an
// instance that has never started, and before anything is served.
if (args is [DisableTwoFactorCommand.Name, var twoFactorEmail])
{
    Environment.ExitCode = await DisableTwoFactorCommand.RunAsync(app.Services, twoFactorEmail, Console.Out);
    return;
}

// The first line of the log says what is running, on what. The host's own start-up lines ("Now
// listening on", "Press Ctrl+C to shut down", …) are silenced in appsettings.json: in a container
// they name a loopback port behind nginx that nobody can open, and a key press that isn't there.
var databaseName = postgresConnection is not null ? "PostgreSQL" : "SQLite";
app.Logger.LogInformation(
    "keepIT {Version} starting · {Database} · data in {DataRoot}", AppVersion.Current, databaseName, dataRoot);
app.Lifetime.ApplicationStarted.Register(() =>
{
    if (app.Environment.IsDevelopment())
        app.Logger.LogInformation("keepIT is ready on {Urls}", string.Join(", ", app.Urls));
    else
        app.Logger.LogInformation("keepIT is ready");
});
app.Lifetime.ApplicationStopping.Register(() => app.Logger.LogInformation("keepIT is shutting down"));

// Not fatal, so an upgraded instance keeps serving notes; but until it is set, password-reset
// emails are withheld rather than built from request headers (see AuthController.ForgotPassword).
if (emailDelivered && publicBaseUrl is null)
{
    app.Logger.LogWarning(
        "Password-reset emails are switched off: SMTP is configured (Email__SmtpHost) but " +
        "App__PublicBaseUrl is not set. keepIT builds reset links only from that address, never from " +
        "the incoming request, so a forged request can't aim a genuine reset email at another site. " +
        "Set App__PublicBaseUrl to the address you open keepIT at, e.g. https://notes.example.com " +
        "(Unraid: the \"Public Base URL\" field; Docker: -e App__PublicBaseUrl=...), then restart. " +
        "The Settings page shows this too, under Email.");
}

// An explicit opt-out of encryption stays loud: it is only safe for a relay on a trusted network.
if (emailDelivered && emailOptions.UseStartTls && emailOptions.AllowUnencrypted)
{
    app.Logger.LogWarning(
        "SMTP may send without encryption (Email__AllowUnencrypted=true): if the server doesn't " +
        "offer STARTTLS, password-reset links and the SMTP password travel in plain text. Use this " +
        "only for a trusted relay on your own network.");
}

if (app.Environment.IsDevelopment())
{
    app.MapOpenApi();                  // OpenAPI document at /openapi/v1.json
    app.MapScalarApiReference();       // interactive API UI at /scalar/v1
}

// No UseHttpsRedirection here on purpose: TLS terminates at the reverse proxy (Traefik/nginx), so
// the API always sees plain HTTP. With no HTTPS port configured the middleware would no-op anyway —
// and if one were ever configured it would redirect-loop behind the proxy (the redirect check runs
// before forwarded headers restore the original scheme). Enforce HTTPS at the proxy instead.

app.UseForwardedHeaders();
// One line per request, laid out by ConsoleLogFormatter. The path only, never the query string,
// which can carry a token (the hub's access_token). After forwarded headers, so the client IP is real.
// A healthy answer to Docker's health check, every 30 seconds, is left out.
app.UseSerilogRequestLogging(options => options.GetLevel = HealthEndpoint.RequestLogLevel);
app.UseCors("frontend");
// Authentication before the rate limiter: a signed-in caller is counted per account, not per address
// (see AddKeepItRateLimiting). A token that fails its signature check costs no database work and
// leaves the request on the per-address budget.
app.UseAuthentication();
app.UseRateLimiter();
app.UseAuthorization();
app.MapControllers();
app.MapHealthChecks(HealthEndpoint.Path);

// Mapped under /api so the existing reverse-proxy + WebSocket-upgrade rules (vite dev proxy and
// nginx) route it without extra config. The browser's SignalR client connects to /api/realtime.
app.MapHub<RealTimeHub>("/api/realtime");

app.Run();
