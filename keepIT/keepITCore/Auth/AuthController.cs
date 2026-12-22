using keepITCore.Auth.Dtos;
using keepITCore.Data;
using keepITCore.Infrastructure;
using keepITCore.Infrastructure.Email;
using keepITCore.Infrastructure.Security;
using keepITCore.Notes;
using keepITCore.SignalR;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Identity;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.RateLimiting;
using Microsoft.EntityFrameworkCore;
using Microsoft.Extensions.Options;

namespace keepITCore.Auth;

/// <summary>
/// Authentication endpoints: register, login, refresh, logout, and the current user (read and rename).
/// Issues a short-lived JWT access token (response body) and a rotating refresh token (httpOnly cookie).
/// </summary>
[ApiController]
[Route("api/auth")]
public class AuthController : ControllerBase
{
    /// <summary>
    /// How long a rotated refresh token remains acceptable after its replacement was issued.
    /// A token replayed within this window is almost always our own lost response — a page reload
    /// aborting an in-flight refresh, or two tabs racing on the shared cookie — not theft, so we
    /// rotate again instead of revoking the whole family. Outside the window, replay is treated as
    /// a stolen cookie (see <see cref="Refresh"/>).
    /// </summary>
    private static readonly TimeSpan RotationGraceWindow = TimeSpan.FromSeconds(60);

    private readonly UserManager<ApplicationUser> _userManager;
    private readonly ITokenService _tokenService;
    private readonly AppDbContext _db;
    private readonly RefreshCookieOptions _cookieOptions;
    private readonly IConfiguration _config;
    private readonly IEmailSender _emailSender;
    private readonly IRealtimeNotifier _notifier;
    private readonly ILogger<AuthController> _logger;

    /// <summary>Injects Identity's user manager, the token service, the DB context, cookie options, config, email, and realtime.</summary>
    /// <param name="userManager">Identity user store for create/find/password checks.</param>
    /// <param name="tokenService">Mints access tokens and opaque refresh tokens.</param>
    /// <param name="db">Database context, used here for refresh-token persistence.</param>
    /// <param name="cookieOptions">Refresh-cookie settings (name, secure flag, path).</param>
    /// <param name="config">App configuration, read for <c>App:AllowRegistration</c> and <c>App:PublicBaseUrl</c>.</param>
    /// <param name="emailSender">Delivers the password-reset link (SMTP, or the server log when unconfigured).</param>
    /// <param name="notifier">Tells the user's other devices when their account changed.</param>
    /// <param name="logger">Controller logger.</param>
    public AuthController(
        UserManager<ApplicationUser> userManager,
        ITokenService tokenService,
        AppDbContext db,
        IOptions<RefreshCookieOptions> cookieOptions,
        IConfiguration config,
        IEmailSender emailSender,
        IRealtimeNotifier notifier,
        ILogger<AuthController> logger)
    {
        _userManager = userManager;
        _tokenService = tokenService;
        _db = db;
        _cookieOptions = cookieOptions.Value;
        _config = config;
        _emailSender = emailSender;
        _notifier = notifier;
        _logger = logger;
    }

    /// <summary>
    /// Create an account. Returns an access token and sets the refresh cookie.
    /// <para>Sign-up can be switched off via <c>App:AllowRegistration=false</c> — the intended mode
    /// for a personal instance exposed to the internet: create your accounts first, then close the
    /// door. Existing users are unaffected; only new registrations are refused.</para>
    /// </summary>
    /// <param name="dto">The new account's email, password, and optional display name.</param>
    /// <returns>200 with the auth payload, 403 when registration is disabled, 409 if the email is
    /// taken, or 400 on validation errors.</returns>
    [HttpPost("register")]
    [AllowAnonymous]
    [EnableRateLimiting(RateLimitPolicies.Auth)]
    public async Task<ActionResult<AuthResponseDto>> Register(RegisterRequestDto dto)
    {
        if (!(_config.GetValue<bool?>("App:AllowRegistration") ?? true))
            return StatusCode(StatusCodes.Status403Forbidden,
                new { error = "Registration is disabled on this server." });

        if (await _userManager.FindByEmailAsync(dto.Email) is not null)
            return Conflict(new { error = "An account with this email already exists." });

        var user = new ApplicationUser
        {
            UserName = dto.Email,
            Email = dto.Email,
            DisplayName = NormalizeDisplayName(dto.DisplayName),
        };

        var result = await _userManager.CreateAsync(user, dto.Password);
        if (!result.Succeeded)
        {
            foreach (var e in result.Errors)
                ModelState.AddModelError(e.Code, e.Description);
            return ValidationProblem(ModelState);
        }

        if (_config.GetValue<bool?>(WelcomeNote.SettingKey) ?? true)
            await AddWelcomeNoteAsync(user.Id);

        return await IssueTokensAsync(user);
    }

    /// <summary>
    /// Gives a new account its <see cref="WelcomeNote"/>. The account exists by now, so a failure
    /// here is logged and the sign-up still succeeds: a missing welcome must never cost a user their
    /// account. No realtime push: a brand-new account has no device listening yet.
    /// </summary>
    private async Task AddWelcomeNoteAsync(Guid userId)
    {
        try
        {
            _db.Notes.Add(WelcomeNote.For(userId, DateTime.UtcNow));
            await _db.SaveChangesAsync();
        }
        catch (Exception ex)
        {
            _logger.LogWarning(ex, "Could not add the welcome note for a new account.");
            _db.ChangeTracker.Clear();
        }
    }

    /// <summary>
    /// Change the signed-in user's password. On success, revokes all of the user's existing refresh
    /// tokens (signing out other devices) and issues a fresh access token + refresh cookie so the
    /// current device stays signed in.
    /// </summary>
    /// <param name="dto">The current and new passwords. The caller is taken from the access token.</param>
    /// <returns>200 with a new auth payload, 401 if unauthenticated, or 400 if the current password
    /// is wrong or the new one fails the complexity rules.</returns>
    [HttpPost("changepassword")]
    [Authorize]
    [EnableRateLimiting(RateLimitPolicies.Auth)]
    public async Task<ActionResult<AuthResponseDto>> ChangePassword(ChangePasswordRequestDto dto)
    {
        var userId = User.GetUserId();
        if (userId is null)
            return Unauthorized();

        var applicationUser = await _userManager.FindByIdAsync(userId.Value.ToString());
        if (applicationUser is null)
            return Unauthorized();

        // Checked here first, so that a wrong one counts towards the lockout.
        switch (await _userManager.CheckPasswordCountedAsync(applicationUser, dto.CurrentPassword))
        {
            case PasswordCheckResult.LockedOut:
                ModelState.AddModelError(nameof(dto.CurrentPassword), PasswordCheck.LockedOutMessage);
                return ValidationProblem(ModelState);
            case PasswordCheckResult.Wrong:
                var mismatch = _userManager.ErrorDescriber.PasswordMismatch();
                ModelState.AddModelError(mismatch.Code, mismatch.Description);
                return ValidationProblem(ModelState);
        }
        await _userManager.ResetAccessFailedCountAsync(applicationUser);

        var result = await _userManager.ChangePasswordAsync(applicationUser, dto.CurrentPassword, dto.NewPassword);
        if (!result.Succeeded)
        {
            foreach (var e in result.Errors)
                ModelState.AddModelError(e.Code, e.Description);
            return ValidationProblem(ModelState);
        }

        // Invalidate every existing session: revoke all of the user's active refresh tokens. Then
        // IssueTokensAsync mints a new one for this device, so the caller stays signed in.
        var now = DateTime.UtcNow;
        await _db.RefreshTokens
            .Where(rt => rt.UserId == applicationUser.Id && rt.RevokedAtUtc == null)
            .ExecuteUpdateAsync(s => s.SetProperty(rt => rt.RevokedAtUtc, now));

        return await IssueTokensAsync(applicationUser);
    }

    /// <summary>
    /// Request a password-reset link. <b>Always returns 204</b>, whether or not an account exists
    /// for the address — the response must not reveal which emails are registered (same
    /// non-enumeration stance as login's generic 401). When the account exists, a single-use,
    /// time-limited reset token is generated and the link is delivered via <see cref="IEmailSender"/>
    /// — SMTP when configured, otherwise the server log (self-hosted operators own the logs).
    /// <para>An emailed link is built only from <c>App:PublicBaseUrl</c>; with SMTP configured and
    /// no public URL set, no email is sent at all (see <see cref="ResetLinkBaseUrl"/>).</para>
    /// </summary>
    /// <param name="dto">The account email to send the reset link to.</param>
    /// <returns>204 No Content, always (or 400 on validation errors).</returns>
    [HttpPost("forgot-password")]
    [AllowAnonymous]
    [EnableRateLimiting(RateLimitPolicies.Auth)]
    public async Task<IActionResult> ForgotPassword(ForgotPasswordRequestDto dto, [FromServices] BackgroundEmail background)
    {
        var user = await _userManager.FindByEmailAsync(dto.Email);
        if (user is not null)
        {
            var baseUrl = ResetLinkBaseUrl();
            if (baseUrl is null)
            {
                // Fail closed: no email beats a link to wherever the requester pointed. Still 204,
                // so the missing config doesn't become a way to tell registered emails apart.
                _logger.LogError(
                    "A password reset was requested but no email was sent: SMTP is configured and " +
                    "{Key} is not, and reset links are never built from the incoming request. Set " +
                    "App__PublicBaseUrl to the address you open keepIT at, e.g. https://notes.example.com, " +
                    "then restart.",
                    PublicBaseUrl.ConfigKey);
                return NoContent();
            }

            var token = await _userManager.GeneratePasswordResetTokenAsync(user);
            var link = $"{baseUrl}/reset-password" +
                       $"?email={Uri.EscapeDataString(user.Email!)}&token={Uri.EscapeDataString(token)}";

            // Sent once this is answered: waiting for the mail server took long enough to tell a
            // registered email from an unknown one. A failure is in the log for the operator.
            background.Send(
                user.Email!,
                "Reset your keepIT password",
                "Someone (hopefully you) requested a password reset for your keepIT account.\n\n" +
                $"Open this link to choose a new password:\n{link}\n\n" +
                "The link is valid for 2 hours and can be used once. If you didn't request " +
                "this, you can safely ignore this email — your password is unchanged.");
        }

        return NoContent();
    }

    /// <summary>
    /// Complete a password reset with the token from the emailed link. On success, clears any
    /// lockout and revokes <b>all</b> of the user's refresh tokens (the reset was triggered because
    /// the account may be compromised or the password lost — every existing session must die). The
    /// user signs in again with the new password; no tokens are issued here.
    /// <para>Two-factor authentication stays on: the link proves control of the mailbox, which is
    /// one factor, so whoever holds it still needs the authenticator to sign in.</para>
    /// </summary>
    /// <param name="dto">The email + reset token from the link, and the new password.</param>
    /// <returns>204 on success, 400 with a generic error for an invalid/expired token (no account
    /// enumeration), or 400 with details when the new password fails the complexity rules.</returns>
    [HttpPost("reset-password")]
    [AllowAnonymous]
    [EnableRateLimiting(RateLimitPolicies.Auth)]
    public async Task<IActionResult> ResetPassword(ResetPasswordRequestDto dto)
    {
        // Unknown email gets the same generic error as a bad token: the link as a whole is invalid.
        var user = await _userManager.FindByEmailAsync(dto.Email);
        if (user is null)
            return BadRequest(new { error = "This reset link is invalid or has expired." });

        var result = await _userManager.ResetPasswordAsync(user, dto.Token, dto.NewPassword);
        if (!result.Succeeded)
        {
            // A bad/expired/reused token stays generic; password-rule failures are surfaced so the
            // user can actually fix them (they've already proven control of the email at this point).
            if (result.Errors.All(e => e.Code == nameof(IdentityErrorDescriber.InvalidToken)))
                return BadRequest(new { error = "This reset link is invalid or has expired." });

            foreach (var e in result.Errors)
                ModelState.AddModelError(e.Code, e.Description);
            return ValidationProblem(ModelState);
        }

        // Fresh start: a successful reset proves control of the email, so clear any lockout state
        // (an attacker may have caused it by guessing) …
        await _userManager.ResetAccessFailedCountAsync(user);
        await _userManager.SetLockoutEndDateAsync(user, null);

        // … and sign out every device, mirroring ChangePassword.
        var now = DateTime.UtcNow;
        await _db.RefreshTokens
            .Where(rt => rt.UserId == user.Id && rt.RevokedAtUtc == null)
            .ExecuteUpdateAsync(s => s.SetProperty(rt => rt.RevokedAtUtc, now));

        return NoContent();
    }

    /// <summary>
    /// Exchange credentials for an access token + refresh cookie. Failed attempts count toward the
    /// per-account lockout (see <c>AddAppIdentity</c>); a locked account gets the same generic 401 as
    /// bad credentials so the response never reveals whether an email exists or is locked.
    /// <para><b>Two-factor:</b> for an account with an authenticator app set up, the right password
    /// alone is answered with a 401 whose <see cref="LoginFailureDto.TwoFactorRequired"/> is set; the
    /// client asks for the code and sends the whole sign-in again with it. Nothing is held between
    /// the two attempts. Only the right password reveals that the account uses two-factor, and a
    /// wrong code counts toward the lockout like a wrong password, which is what stops anyone
    /// guessing codes.</para>
    /// </summary>
    /// <param name="dto">The login email and password, and the second factor when the account has one.</param>
    /// <returns>200 with the auth payload, or 401 if the credentials are invalid, the account is
    /// locked, or a code is needed or wrong.</returns>
    [HttpPost("login")]
    [AllowAnonymous]
    [EnableRateLimiting(RateLimitPolicies.Auth)]
    [ProducesResponseType<AuthResponseDto>(StatusCodes.Status200OK)]
    [ProducesResponseType<LoginFailureDto>(StatusCodes.Status401Unauthorized)]
    public async Task<ActionResult<AuthResponseDto>> Login(LoginRequestDto dto, [FromServices] TwoFactorService twoFactor)
    {
        var user = await _userManager.FindByEmailAsync(dto.Email);
        if (user is null || await _userManager.IsLockedOutAsync(user))
        {
            // As long as a real check takes, or the time would say what the answer doesn't.
            _userManager.SpendPasswordCheck(dto.Password);
            return Unauthorized(new LoginFailureDto { Error = "Invalid email or password." });
        }

        if (!await _userManager.CheckPasswordAsync(user, dto.Password))
        {
            // Count the failure; Identity trips the lockout automatically at the configured max.
            await _userManager.AccessFailedAsync(user);
            return Unauthorized(new LoginFailureDto { Error = "Invalid email or password." });
        }

        if (user.TwoFactorEnabled)
        {
            // The first attempt, with the password only: not a failure, just the next step.
            if (string.IsNullOrWhiteSpace(dto.TwoFactorCode))
                return Unauthorized(new LoginFailureDto
                {
                    Error = "Enter the code from your authenticator app.",
                    TwoFactorRequired = true,
                });

            var factor = await twoFactor.CheckSecondFactorAsync(user, dto.TwoFactorCode);
            if (factor == SecondFactor.None)
            {
                await _userManager.AccessFailedAsync(user);
                return Unauthorized(new LoginFailureDto
                {
                    Error = "That code didn't work. Enter the one your app shows now, or a recovery code.",
                    TwoFactorRequired = true,
                });
            }

            // One recovery code fewer: devices showing the count refresh it.
            if (factor == SecondFactor.RecoveryCode)
                await _notifier.NotifyAsync(user.Id, RealtimeResources.Account);
        }

        // Successful sign-in clears the failure counter.
        await _userManager.ResetAccessFailedCountAsync(user);

        return await IssueTokensAsync(user);
    }

    /// <summary>
    /// Rotate the refresh cookie and mint a fresh access token. No access token required.
    /// <para><b>Reuse detection:</b> presenting a rotated token whose replacement is already in use
    /// is the signature of a stolen cookie being replayed (the legitimate client holds the newer
    /// token). When that happens every active session for the user is revoked, so both the attacker
    /// and the real user must sign in again — cutting off whoever only holds the copied token.</para>
    /// <para><b>Lost rotation:</b> a rotated token whose replacement was never used belongs to a
    /// client that never received the rotation response. It is served a fresh sibling, and the token
    /// is re-pointed at that sibling, so it is judged by the token its client really holds the next
    /// time it comes back. A token revoked with no replacement (sign-out, a password change or reset,
    /// or every session ended) is refused on its own, without touching the user's other sessions.</para>
    /// <para><b>Rotation grace:</b> a replay within <see cref="RotationGraceWindow"/> of the
    /// rotation is exempt — that's the browser losing the rotation response (a reload aborting the
    /// in-flight refresh, or two tabs racing on the shared cookie), not an attacker who sat on a
    /// stolen cookie. Those callers get a fresh sibling token instead of a family-wide revoke.</para>
    /// </summary>
    /// <returns>200 with a new auth payload, or 401 if the refresh cookie is missing/expired/revoked.</returns>
    [HttpPost("refresh")]
    [AllowAnonymous]
    public async Task<ActionResult<AuthResponseDto>> Refresh()
    {
        if (!Request.Cookies.TryGetValue(_cookieOptions.Name, out var rawToken) || string.IsNullOrEmpty(rawToken))
            return Unauthorized(new { error = "No refresh token." });

        var hash = _tokenService.HashRefreshToken(rawToken);
        var stored = await _db.RefreshTokens
            .Include(rt => rt.User)
            .FirstOrDefaultAsync(rt => rt.TokenHash == hash);

        if (stored is null)
        {
            ClearRefreshCookie();
            return Unauthorized(new { error = "Invalid or expired refresh token." });
        }

        // Set below when this caller is a client that never received its rotation response.
        var rotationLost = false;

        if (!stored.IsActive)
        {
            // Expired is simply expired, whatever else is true of the row.
            if (stored.IsExpired)
            {
                ClearRefreshCookie();
                return Unauthorized(new { error = "Invalid or expired refresh token." });
            }

            // What separates a replay from an accident is the replacement this token points at.
            var replacement = stored.ReplacedByTokenHash is null
                ? null
                : await _db.RefreshTokens.FirstOrDefaultAsync(rt => rt.TokenHash == stored.ReplacedByTokenHash);

            // No replacement recorded at all: the session was ended rather than rotated — by
            // Logout, a password change or reset, or the replay response below ending every
            // session. A client retrying a queued request with the dead cookie is not an attack,
            // and must not take every other device down with it. The log names every cause: which
            // one it was is not recorded, and a line blaming logout for sessions a replay ended
            // would mislead exactly the investigation that warning exists for.
            if (replacement is null)
            {
                _logger.LogInformation(
                    "Refresh token for user {UserId} was presented after its session was ended "
                    + "(sign-out, a password change or reset, or every session ended after a replay); "
                    + "rejecting this session only.",
                    stored.UserId);
                ClearRefreshCookie();
                return Unauthorized(new { error = "Invalid or expired refresh token." });
            }

            // The replacement was issued but has never been used. Nobody holds it — the client that
            // asked for it never got the response (a dropped connection, a killed process), which
            // is why it is still presenting the old token. There is no second holder to cut off.
            rotationLost = replacement.IsActive;

            // Rotated moments ago? That's our own lost response too, even if the replacement has
            // since been used: a reload aborting an in-flight refresh, or two tabs racing on the
            // shared cookie.
            var withinGrace = DateTime.UtcNow - stored.RevokedAtUtc!.Value <= RotationGraceWindow;

            if (!rotationLost && !withinGrace)
            {
                // The replacement is in active circulation and the token it replaced came back
                // anyway. That is the signature of a copied cookie: kill every session.
                var now = DateTime.UtcNow;
                var endedSessions = await _db.RefreshTokens
                    .Where(rt => rt.UserId == stored.UserId && rt.RevokedAtUtc == null)
                    .ExecuteUpdateAsync(s => s.SetProperty(rt => rt.RevokedAtUtc, now));

                // Otherwise this is silent: every session on every device has just ended and
                // nobody can say why afterwards. It is the one place here that ends sessions the
                // user did not ask to end, so it is a warning, with enough to tell a replay from
                // a client bug when it recurs.
                _logger.LogWarning(
                    "Refresh token replay for user {UserId}: presented token was revoked {TokenAge} ago "
                    + "and its replacement is already in use; {EndedSessions} active session(s) ended.",
                    stored.UserId,
                    now - stored.RevokedAtUtc.Value,
                    endedSessions);

                ClearRefreshCookie();
                return Unauthorized(new { error = "Invalid or expired refresh token." });
            }

            // Not theft: fall through and rotate again. Logged because a client that keeps landing
            // here is losing rotation responses, and that pattern is invisible one occurrence at a
            // time.
            _logger.LogInformation(
                "Refresh token for user {UserId} replayed {TokenAge} after rotation "
                + "(replacement used: {ReplacementUsed}); issuing a sibling rather than treating it "
                + "as a replay.",
                stored.UserId,
                DateTime.UtcNow - stored.RevokedAtUtc.Value,
                !rotationLost);
        }

        // Rotate: revoke the presented token and issue a new one in its place. In the grace case
        // the token is already revoked and keeps pointing at its first successor; the new sibling
        // simply coexists (it expires like any other token if it goes unused).
        var (raw, newHash, expiresAt) = _tokenService.CreateRefreshToken();
        if (stored.IsActive)
        {
            stored.RevokedAtUtc = DateTime.UtcNow;
            stored.ReplacedByTokenHash = newHash;
        }
        else if (rotationLost)
        {
            // The first successor reached nobody and never will be used, so judged by it this
            // token would pass as a lost response on every replay: a copy of it would mint sessions
            // until it expired, unnoticed. Point it at what its client is given now instead. If it
            // comes back once that is in use, it is a copy like any other; if this response is lost
            // too, the sibling is unused and the client is served again. The first successor is left
            // active, as before: revoking it would lock out a client that did receive it.
            stored.ReplacedByTokenHash = newHash;
        }

        _db.RefreshTokens.Add(new RefreshToken
        {
            Id = Guid.NewGuid(),
            UserId = stored.UserId,
            TokenHash = newHash,
            ExpiresAtUtc = expiresAt,
        });
        await _db.SaveChangesAsync();

        // Housekeeping: drop this user's expired rows. Revoked-but-unexpired rows are kept on
        // purpose — they're what makes the replay detection above possible.
        await _db.RefreshTokens
            .Where(rt => rt.UserId == stored.UserId && rt.ExpiresAtUtc < DateTime.UtcNow)
            .ExecuteDeleteAsync();

        SetRefreshCookie(raw, expiresAt);

        var (accessToken, accessExpires) = _tokenService.CreateAccessToken(stored.User);
        return Ok(BuildResponse(stored.User, accessToken, accessExpires));
    }

    /// <summary>Revoke the current refresh token and clear the cookie.</summary>
    /// <returns>204 No Content. Idempotent — succeeds even without a valid cookie.</returns>
    [HttpPost("logout")]
    [AllowAnonymous]
    public async Task<IActionResult> Logout()
    {
        if (Request.Cookies.TryGetValue(_cookieOptions.Name, out var rawToken) && !string.IsNullOrEmpty(rawToken))
        {
            var hash = _tokenService.HashRefreshToken(rawToken);
            var stored = await _db.RefreshTokens.FirstOrDefaultAsync(rt => rt.TokenHash == hash);
            if (stored is not null && stored.RevokedAtUtc is null)
            {
                stored.RevokedAtUtc = DateTime.UtcNow;
                await _db.SaveChangesAsync();
            }
        }

        ClearRefreshCookie();
        return NoContent();
    }

    /// <summary>
    /// Deletes the signed-in user's account and everything it owns: their notes with every photo
    /// and recording, their lists, settings, inbox, profile picture and sign-in sessions. From notes
    /// shared with them they are removed, and the owners keep those notes. The password is asked for
    /// again, so neither a device left signed in nor a stolen access token can do this alone. See
    /// <see cref="AccountDeletionService"/> for what goes and who is told.
    /// </summary>
    /// <param name="dto">The account's current password.</param>
    /// <param name="deletion">The service that does the work.</param>
    /// <returns>204 with the refresh cookie cleared, 400 if the password is wrong, or 401 if
    /// unauthenticated.</returns>
    [HttpPost("delete-account")]
    [Authorize]
    [EnableRateLimiting(RateLimitPolicies.Auth)]
    public async Task<IActionResult> DeleteAccount(DeleteAccountRequestDto dto, [FromServices] AccountDeletionService deletion)
    {
        var userId = User.GetUserId();
        if (userId is null)
            return Unauthorized();

        var user = await _userManager.FindByIdAsync(userId.Value.ToString());
        if (user is null)
            return Unauthorized();

        var check = await _userManager.CheckPasswordCountedAsync(user, dto.Password);
        if (check != PasswordCheckResult.Right)
        {
            ModelState.AddModelError(nameof(dto.Password),
                check == PasswordCheckResult.LockedOut ? PasswordCheck.LockedOutMessage : "That password isn't right.");
            return ValidationProblem(ModelState);
        }

        if (!await deletion.DeleteAsync(user, HttpContext.RequestAborted))
            return Problem("The account could not be deleted. Nothing was changed.");

        ClearRefreshCookie();
        return NoContent();
    }

    /// <summary>The current user. Requires a valid access token.</summary>
    /// <returns>200 with the user, or 401 if the token is missing/invalid or the user no longer exists.</returns>
    [HttpGet("me")]
    [Authorize]
    public async Task<ActionResult<UserDto>> Me()
    {
        var userId = User.GetUserId();
        if (userId is null)
            return Unauthorized();

        var user = await _userManager.FindByIdAsync(userId.Value.ToString());
        if (user is null)
            return Unauthorized();

        return Ok(ToUserDto(user));
    }

    /// <summary>
    /// Change the signed-in user's display name, or remove it with null or blank text (the clients
    /// then show the email, as for an account registered without one). The name is only ever shown
    /// to its owner — shares and invites identify people by email — so this pushes
    /// <see cref="RealtimeResources.Account"/> to the caller's own devices alone.
    /// <para>No new token: the access token's <c>name</c> claim keeps the old name until its next
    /// refresh, which is harmless since nothing reads it — the clients take the user from this
    /// response and from <see cref="Me"/>.</para>
    /// </summary>
    /// <param name="dto">The new display name. The caller is taken from the access token.</param>
    /// <returns>200 with the updated user, 401 if unauthenticated, or 400 on validation errors.</returns>
    [HttpPut("me")]
    [Authorize]
    public async Task<ActionResult<UserDto>> UpdateMe(UpdateProfileRequestDto dto)
    {
        var userId = User.GetUserId();
        if (userId is null)
            return Unauthorized();

        var user = await _userManager.FindByIdAsync(userId.Value.ToString());
        if (user is null)
            return Unauthorized();

        var displayName = NormalizeDisplayName(dto.DisplayName);
        if (user.DisplayName == displayName)
            return Ok(ToUserDto(user));

        user.DisplayName = displayName;
        var result = await _userManager.UpdateAsync(user);
        if (!result.Succeeded)
        {
            foreach (var e in result.Errors)
                ModelState.AddModelError(e.Code, e.Description);
            return ValidationProblem(ModelState);
        }

        await _notifier.NotifyAsync(user.Id, RealtimeResources.Account);
        return Ok(ToUserDto(user));
    }

    // ---- helpers ----

    /// <summary>
    /// A display name as stored: trimmed, and null rather than empty, so "no name" has one
    /// representation and the clients' fallback to the email always applies.
    /// </summary>
    /// <param name="displayName">The name as the client sent it.</param>
    /// <returns>The trimmed name, or null when nothing is left.</returns>
    private static string? NormalizeDisplayName(string? displayName) =>
        string.IsNullOrWhiteSpace(displayName) ? null : displayName.Trim();

    /// <summary>
    /// The base URL for a password-reset link, or null when there is no trustworthy one.
    /// <para>A link that is emailed comes only from <c>App:PublicBaseUrl</c>. Forgot-password is
    /// anonymous and the request's <c>Origin</c> and <c>Host</c> are the requester's to choose, so a
    /// link built from them would let anyone send a victim a genuine reset email pointing at their
    /// own site, and collect the token when it is clicked (password-reset poisoning).</para>
    /// <para>Without SMTP the "email" is only written to the server log, where the operator is the
    /// one reading it, so the request's own address is fine there: the <c>Origin</c> first (dev:
    /// Vite on :5173 posts to the API on :5025), else its scheme and host.</para>
    /// </summary>
    private string? ResetLinkBaseUrl()
    {
        // Validated at startup: a malformed value never gets this far.
        var configured = PublicBaseUrl.Read(_config);
        if (configured is not null) return configured;

        if (_emailSender.DeliversToRecipient) return null;

        var origin = Request.Headers.Origin.ToString();
        if (!string.IsNullOrWhiteSpace(origin) && origin != "null")
            return origin.TrimEnd('/');

        return $"{Request.Scheme}://{Request.Host}";
    }

    /// <summary>
    /// Issues a new refresh token (persisted) and access token for the user, sets the refresh
    /// cookie, and returns the auth payload. Shared by register and login.
    /// </summary>
    /// <param name="user">The authenticated user to issue tokens for.</param>
    /// <returns>200 with the access token and user details.</returns>
    private async Task<ActionResult<AuthResponseDto>> IssueTokensAsync(ApplicationUser user)
    {
        var (raw, hash, refreshExpires) = _tokenService.CreateRefreshToken();
        _db.RefreshTokens.Add(new RefreshToken
        {
            Id = Guid.NewGuid(),
            UserId = user.Id,
            TokenHash = hash,
            ExpiresAtUtc = refreshExpires,
        });
        await _db.SaveChangesAsync();

        SetRefreshCookie(raw, refreshExpires);

        var (accessToken, accessExpires) = _tokenService.CreateAccessToken(user);
        return Ok(BuildResponse(user, accessToken, accessExpires));
    }

    /// <summary>Assembles the response DTO from a user and a freshly minted access token.</summary>
    /// <param name="user">The authenticated user.</param>
    /// <param name="accessToken">The signed JWT access token.</param>
    /// <param name="accessExpires">The access token's UTC expiry.</param>
    /// <returns>The auth payload returned to the client.</returns>
    private static AuthResponseDto BuildResponse(ApplicationUser user, string accessToken, DateTime accessExpires) =>
        new()
        {
            AccessToken = accessToken,
            AccessTokenExpiresAtUtc = accessExpires,
            User = ToUserDto(user),
        };

    /// <summary>Projects an <see cref="ApplicationUser"/> to the client-safe <see cref="UserDto"/>.</summary>
    /// <param name="user">The user entity.</param>
    /// <returns>A DTO with only the non-secret fields.</returns>
    private static UserDto ToUserDto(ApplicationUser user) =>
        new()
        {
            Id = user.Id,
            Email = user.Email!,
            DisplayName = user.DisplayName,
        };

    /// <summary>
    /// Whether the refresh cookie is marked Secure: always for a request that came over HTTPS
    /// (directly, or per the TLS proxy's <c>X-Forwarded-Proto</c>), and for plain http too when
    /// <see cref="RefreshCookieOptions.Secure"/> is set. An instance used over http on a LAN keeps
    /// working, and the same instance behind a TLS proxy protects its cookie without anyone
    /// remembering to change the setting; no browser needs a non-Secure cookie over HTTPS.
    /// </summary>
    private bool CookieIsSecure => _cookieOptions.Secure || Request.IsHttps;

    /// <summary>Writes the refresh token to the httpOnly cookie (SameSite/Path from options).</summary>
    /// <param name="rawToken">The opaque refresh token value to store in the cookie.</param>
    /// <param name="expiresAtUtc">The cookie's expiry, matching the refresh token's lifetime.</param>
    private void SetRefreshCookie(string rawToken, DateTime expiresAtUtc) =>
        Response.Cookies.Append(_cookieOptions.Name, rawToken, new CookieOptions
        {
            HttpOnly = true,
            Secure = CookieIsSecure,
            SameSite = SameSiteMode.Strict,
            Path = _cookieOptions.Path,
            Expires = expiresAtUtc,
        });

    /// <summary>Deletes the refresh cookie, using matching options so the browser actually removes it.</summary>
    private void ClearRefreshCookie() =>
        Response.Cookies.Delete(_cookieOptions.Name, new CookieOptions
        {
            HttpOnly = true,
            Secure = CookieIsSecure,
            SameSite = SameSiteMode.Strict,
            Path = _cookieOptions.Path,
        });
}
