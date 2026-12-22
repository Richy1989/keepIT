using keepITCore.Notes;

namespace keepITCore.Tests;

/// <summary>Two people's edits of one text (<see cref="TextMerge"/>): nobody's words are lost.</summary>
public sealed class TextMergeTests
{
    [Theory]
    // Nothing happened meanwhile, or the same edit arrives twice.
    [InlineData("a\nb", "a\nB", "a\nb", "a\nB")]
    [InlineData("a", "b", "b", "b")]
    [InlineData("a", "a", "b", "b")]
    // Different lines: both changes.
    [InlineData("a\nb\nc", "A\nb\nc", "a\nb\nC", "A\nb\nC")]
    [InlineData("a\nb\nc", "a\nc", "a\nb\nc\nd", "a\nc\nd")]
    // One changes a line, the other adds one next to it.
    [InlineData("a", "a1", "a\nb", "a1\nb")]
    [InlineData("a", "a1", "b\na", "b\na1")]
    // The same line: both versions, what was there first.
    [InlineData("milk", "milk and eggs", "milk and bread", "milk and bread\nmilk and eggs")]
    [InlineData("x\nmilk\ny", "x\noat milk\ny", "x\nsoy milk\ny", "x\nsoy milk\noat milk\ny")]
    // Unless one of them holds the other whole.
    [InlineData("he", "hello", "hel", "hello")]
    // Both add at the same place, or into an empty note.
    [InlineData("a", "a\nmine", "a\ntheirs", "a\ntheirs\nmine")]
    [InlineData("", "mine", "theirs", "theirs\nmine")]
    // Cleared by one while the other writes: what was written stays.
    [InlineData("a", "", "a and b", "a and b")]
    [InlineData("a\nb", "", "a\nb", null)]
    public void Merges(string before, string mine, string current, string? expected) =>
        Assert.Equal(expected, TextMerge.Merge(before, mine, current));

    /// <summary>
    /// Two people typing in the same line, each saving as they go: every save starts from what that
    /// person last sent. Each line's versions must settle at two, not grow with every save.
    /// </summary>
    [Fact]
    public void Typing_in_the_same_line_at_once_does_not_pile_up_copies()
    {
        string? note = "hello";
        string a = "hello", b = "hello";
        foreach (var letter in "abcdef")
        {
            note = TextMerge.Merge(a, a + letter, note);
            a += letter;
            note = TextMerge.Merge(b, b + char.ToUpper(letter), note);
            b += char.ToUpper(letter);
        }
        Assert.Equal(["helloABCDEF", "helloabcdef"], note!.Split('\n').Order(StringComparer.Ordinal));
    }

    [Fact]
    public void Random_edits_keep_every_added_line_and_ignore_a_resend()
    {
        var random = new Random(20261222);
        for (var run = 0; run < 2000; run++)
        {
            var lines = Enumerable.Range(0, random.Next(0, 8)).Select(i => $"line {i}").ToList();
            string Edit(string who)
            {
                var copy = lines.ToList();
                for (var i = random.Next(1, 4); i > 0; i--)
                {
                    var at = random.Next(0, copy.Count + 1);
                    if (at < copy.Count && random.Next(3) == 0) copy.RemoveAt(at);
                    else copy.Insert(at, $"{who} {i}");
                }
                return string.Join('\n', copy);
            }

            var before = string.Join('\n', lines);
            string mine = Edit("mine"), theirs = Edit("theirs");
            var merged = TextMerge.Merge(before, mine, theirs);

            var result = (merged ?? "").Split('\n');
            foreach (var line in mine.Split('\n').Concat(theirs.Split('\n')).Where(l => l.StartsWith("mine") || l.StartsWith("theirs")))
                Assert.Contains(line, result);
            Assert.Equal(merged, TextMerge.Merge(mine, mine, merged));
        }
    }

    [Fact]
    public void A_note_of_nothing_but_line_breaks_is_merged_quickly()
    {
        var before = string.Concat(Enumerable.Range(0, 50_000).Select(i => i % 2 == 0 ? "a\n" : "b\n"))[..99_999];
        var watch = System.Diagnostics.Stopwatch.StartNew();
        TextMerge.Merge(before, before.Replace('a', 'c'), before.Replace('b', 'd'));
        Assert.True(watch.ElapsedMilliseconds < 2000, $"took {watch.ElapsedMilliseconds} ms");
    }
}
