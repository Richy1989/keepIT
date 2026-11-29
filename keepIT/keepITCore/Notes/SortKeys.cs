namespace keepITCore.Notes;

/// <summary>
/// Fractional order keys for a user's custom note order (<see cref="Data.NoteUserState.SortKey"/>):
/// strings that sort <em>ordinally</em>, where a key between any two others can always be made, so
/// moving a note rewrites that one note's key and nothing else. That is what lets a move be one
/// small per-user write, which the Android outbox can queue and replay without fighting another
/// device's moves.
/// <para>A port of David Greenspan's algorithm ("Implementing Fractional Indexing", the
/// <c>fractional-indexing</c> npm package, CC0), base 62. A key is an integer part — a head letter
/// that says how many digits follow (<c>a</c>–<c>z</c> for 1–26, <c>A</c>–<c>Z</c> for the
/// negatives) — then an optional fraction with no trailing <c>0</c>. Putting a note first or last
/// steps the integer (<c>a0</c>, <c>Zz</c>, <c>Zy</c>…), so the keys made for new notes stay a few
/// characters long however many there are; only repeated drops into the same gap lengthen one,
/// about a character per six.</para>
/// <para>The web (<c>web/src/features/notes/sortKeys.ts</c>) and the Android app
/// (<c>data/SortKeys.kt</c>) carry the same algorithm to place a note while offline or before the
/// server answers; <c>SortKeyCases.json</c> holds all three to the same answers.</para>
/// <para>Compare keys with <see cref="StringComparer.Ordinal"/>, never a culture's collation (which
/// puts <c>a0</c> before <c>Zz</c>) and never a database's <c>ORDER BY</c>: Postgres sorts text by
/// its locale. Ordering happens in memory, which at personal-note scale costs nothing.</para>
/// </summary>
public static class SortKeys
{
    /// <summary>The digits, in ordinal order.</summary>
    public const string Digits = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";

    /// <summary>The lowest integer part, which has no key below it (and is not itself a valid key).</summary>
    private static readonly string SmallestInteger = "A" + new string(Digits[0], 26);

    /// <summary>
    /// A key strictly between <paramref name="a"/> and <paramref name="b"/>: null for
    /// <paramref name="a"/> means "before everything", null for <paramref name="b"/> "after everything".
    /// </summary>
    /// <exception cref="ArgumentException">A key is malformed, or <paramref name="a"/> ≥ <paramref name="b"/>.</exception>
    public static string Between(string? a, string? b)
    {
        if (a is not null) Validate(a);
        if (b is not null) Validate(b);
        if (a is not null && b is not null && string.CompareOrdinal(a, b) >= 0)
            throw new ArgumentException($"{a} >= {b}");

        if (a is null)
        {
            if (b is null) return "a" + Digits[0];

            var ib = IntegerPart(b);
            var fb = b[ib.Length..];
            if (ib == SmallestInteger) return ib + Midpoint("", fb);
            if (string.CompareOrdinal(ib, b) < 0) return ib;
            return Decrement(ib) ?? throw new ArgumentException("No key fits before " + b);
        }

        if (b is null)
        {
            var ia = IntegerPart(a);
            var fa = a[ia.Length..];
            return Increment(ia) ?? ia + Midpoint(fa, null);
        }

        {
            var ia = IntegerPart(a);
            var fa = a[ia.Length..];
            var ib = IntegerPart(b);
            var fb = b[ib.Length..];
            if (ia == ib) return ia + Midpoint(fa, fb);

            var next = Increment(ia) ?? throw new ArgumentException("No key fits after " + a);
            return string.CompareOrdinal(next, b) < 0 ? next : ia + Midpoint(fa, null);
        }
    }

    /// <summary>
    /// <paramref name="count"/> ascending keys, all after <paramref name="after"/> (null: from the
    /// start). Each steps the integer part, so they stay short.
    /// </summary>
    public static List<string> Sequence(int count, string? after = null)
    {
        var keys = new List<string>(count);
        var previous = after;
        for (var i = 0; i < count; i++)
        {
            previous = Between(previous, null);
            keys.Add(previous);
        }
        return keys;
    }

    /// <summary><paramref name="count"/> ascending keys, all before <paramref name="before"/> (null: an empty order).</summary>
    public static List<string> SequenceBefore(int count, string? before)
    {
        var keys = new string[count];
        var next = before;
        for (var i = count - 1; i >= 0; i--)
        {
            next = Between(null, next);
            keys[i] = next;
        }
        return keys.ToList();
    }

    /// <summary>True when <paramref name="key"/> is a well-formed key.</summary>
    public static bool IsValid(string? key)
    {
        if (key is null) return false;
        try
        {
            Validate(key);
            return true;
        }
        catch (ArgumentException)
        {
            return false;
        }
    }

    /// <summary>The fraction strictly between <paramref name="a"/> and <paramref name="b"/> (null: no upper bound).</summary>
    private static string Midpoint(string a, string? b)
    {
        var zero = Digits[0];
        if (b is not null && string.CompareOrdinal(a, b) >= 0) throw new ArgumentException($"{a} >= {b}");
        if (a.EndsWith(zero) || (b is not null && b.EndsWith(zero))) throw new ArgumentException("Trailing zero");

        if (b is not null)
        {
            // The common prefix, reading a short a as padded with zeros.
            var n = 0;
            while (n < b.Length && (n < a.Length ? a[n] : zero) == b[n]) n++;
            if (n > 0) return b[..n] + Midpoint(n < a.Length ? a[n..] : "", b[n..]);
        }

        var digitA = a.Length > 0 ? Digits.IndexOf(a[0]) : 0;
        var digitB = b is not null ? Digits.IndexOf(b[0]) : Digits.Length;
        if (digitB - digitA > 1)
            return Digits[(digitA + digitB + 1) / 2].ToString();

        if (b is not null && b.Length > 1) return b[..1];
        return Digits[digitA] + Midpoint(a.Length > 0 ? a[1..] : "", null);
    }

    private static void Validate(string key)
    {
        if (key.Length == 0) throw new ArgumentException("Empty key");
        foreach (var c in key)
            if (Digits.IndexOf(c) < 0) throw new ArgumentException("Invalid character in key: " + key);
        if (key == SmallestInteger) throw new ArgumentException("Invalid key: " + key);

        var integer = IntegerPart(key);
        if (key[integer.Length..].EndsWith(Digits[0])) throw new ArgumentException("Trailing zero: " + key);
    }

    private static int IntegerLength(char head) => head switch
    {
        >= 'a' and <= 'z' => head - 'a' + 2,
        >= 'A' and <= 'Z' => 'Z' - head + 2,
        _ => throw new ArgumentException("Invalid key head: " + head),
    };

    private static string IntegerPart(string key)
    {
        var length = IntegerLength(key[0]);
        if (length > key.Length) throw new ArgumentException("Invalid key: " + key);
        return key[..length];
    }

    /// <summary>The next integer part, or null past the largest.</summary>
    private static string? Increment(string integer)
    {
        var head = integer[0];
        var digits = integer[1..].ToList();
        var carry = true;
        for (var i = digits.Count - 1; carry && i >= 0; i--)
        {
            var d = Digits.IndexOf(digits[i]) + 1;
            if (d == Digits.Length) digits[i] = Digits[0];
            else
            {
                digits[i] = Digits[d];
                carry = false;
            }
        }

        if (!carry) return head + new string(digits.ToArray());
        if (head == 'Z') return "a" + Digits[0];
        if (head == 'z') return null;

        var next = (char)(head + 1);
        if (next > 'a') digits.Add(Digits[0]);
        else digits.RemoveAt(digits.Count - 1);
        return next + new string(digits.ToArray());
    }

    /// <summary>The previous integer part, or null below the smallest.</summary>
    private static string? Decrement(string integer)
    {
        var head = integer[0];
        var digits = integer[1..].ToList();
        var borrow = true;
        for (var i = digits.Count - 1; borrow && i >= 0; i--)
        {
            var d = Digits.IndexOf(digits[i]) - 1;
            if (d == -1) digits[i] = Digits[^1];
            else
            {
                digits[i] = Digits[d];
                borrow = false;
            }
        }

        if (!borrow) return head + new string(digits.ToArray());
        if (head == 'a') return "Z" + Digits[^1];
        if (head == 'A') return null;

        var previous = (char)(head - 1);
        if (previous < 'Z') digits.Add(Digits[^1]);
        else digits.RemoveAt(digits.Count - 1);
        return previous + new string(digits.ToArray());
    }
}
