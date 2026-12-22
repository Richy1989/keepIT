using keepITCore.Data;
using Microsoft.AspNetCore.Identity;

namespace keepITCore.Auth;

/// <summary>What <see cref="PasswordCheck.CheckPasswordCountedAsync"/> found.</summary>
public enum PasswordCheckResult
{
    Right,
    Wrong,

    /// <summary>Not looked at: too many wrong passwords or codes in a row.</summary>
    LockedOut,
}

/// <summary>
/// Password checks that count towards the account's lockout. Sign-in always counted; the places that
/// ask a signed-in user for the password again (two-factor settings, changing the password, deleting
/// the account) did not, so whoever held a session could go on guessing there.
/// </summary>
public static class PasswordCheck
{
    /// <summary>What a locked-out caller is told. They are signed in, so it hides nothing.</summary>
    public const string LockedOutMessage = "Too many wrong attempts. Try again in 15 minutes.";

    /// <summary>
    /// Checks the password, counting a wrong one. The count is cleared by the caller once everything
    /// it asks for was right: clearing it here would let a right password reset the wrong codes.
    /// </summary>
    public static async Task<PasswordCheckResult> CheckPasswordCountedAsync(
        this UserManager<ApplicationUser> users, ApplicationUser user, string password)
    {
        if (await users.IsLockedOutAsync(user)) return PasswordCheckResult.LockedOut;
        if (await users.CheckPasswordAsync(user, password)) return PasswordCheckResult.Right;
        await users.AccessFailedAsync(user);
        return PasswordCheckResult.Wrong;
    }

    /// <summary>A hash of nobody's password, made once with the same settings as everyone's.</summary>
    private static string? _nobodysHash;

    /// <summary>
    /// Takes as long as checking a real password, for a sign-in that has none to check (no such
    /// account, or a locked one). Otherwise the quick answer tells which emails have an account.
    /// </summary>
    public static void SpendPasswordCheck(this UserManager<ApplicationUser> users, string password)
    {
        var nobody = new ApplicationUser();
        var hash = _nobodysHash ??= users.PasswordHasher.HashPassword(nobody, Guid.NewGuid().ToString());
        users.PasswordHasher.VerifyHashedPassword(nobody, hash, password);
    }
}
