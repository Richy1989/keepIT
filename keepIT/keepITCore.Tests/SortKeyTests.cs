using System.Text.Json;
using keepITCore.Notes;

namespace keepITCore.Tests;

/// <summary>
/// The fractional keys of the custom note order (issue #66). <c>SortKeyCases.json</c> was made by
/// the reference implementation, the <c>fractional-indexing</c> npm package, and the web's and the
/// Android app's tests read it too: every client that places a note offline or optimistically has to
/// make the key the server would, or a note would jump when the server's answer arrives.
/// </summary>
public sealed class SortKeyTests
{
    public static TheoryData<string?, string?, string> Cases()
    {
        var path = Path.Combine(AppContext.BaseDirectory, "SortKeyCases.json");
        using var doc = JsonDocument.Parse(File.ReadAllText(path));
        var data = new TheoryData<string?, string?, string>();
        foreach (var c in doc.RootElement.GetProperty("cases").EnumerateArray())
            data.Add(c.GetProperty("a").GetString(), c.GetProperty("b").GetString(), c.GetProperty("key").GetString()!);
        return data;
    }

    [Theory]
    [MemberData(nameof(Cases))]
    public void Between_makes_the_reference_key(string? a, string? b, string expected)
    {
        var key = SortKeys.Between(a, b);

        Assert.Equal(expected, key);
        if (a is not null) Assert.True(string.CompareOrdinal(a, key) < 0, $"{a} < {key}");
        if (b is not null) Assert.True(string.CompareOrdinal(key, b) < 0, $"{key} < {b}");
    }

    [Fact]
    public void A_thousand_new_notes_on_top_keep_their_keys_short()
    {
        var keys = SortKeys.SequenceBefore(1000, "a0");

        Assert.Equal(keys.OrderBy(k => k, StringComparer.Ordinal), keys);
        Assert.True(string.CompareOrdinal(keys[^1], "a0") < 0);
        Assert.All(keys, k => Assert.True(k.Length <= 4, k));
    }

    [Theory]
    [InlineData("a1", "a0")] // out of order
    [InlineData("a0", "a0")]
    [InlineData("a10", null)] // trailing zero
    [InlineData("b", null)] // integer part too short
    [InlineData("a!", null)] // not a digit
    public void Malformed_or_unordered_bounds_are_refused(string a, string? b) =>
        Assert.Throws<ArgumentException>(() => SortKeys.Between(a, b));
}
