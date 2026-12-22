namespace keepITCore.Notes;

/// <summary>
/// Merges two edits of the same text, line by line: what <see cref="ChecklistMerge"/> is for a
/// checklist. An edit that says what text it started from (<c>UpdateNoteDto.BodyBase</c>) is applied
/// to the note as it is now, so two people writing in different parts of a note both keep their
/// words. Where both changed the same lines, both versions stay, one after the other: a line too many
/// is easily deleted, and a paragraph silently replaced is gone.
/// </summary>
public static class TextMerge
{
    /// <summary>
    /// The largest comparison made line by line, in line pairs. Past it the differing middle counts as
    /// one change, so a note of nothing but line breaks can't keep the server busy.
    /// </summary>
    private const int MaxCells = 4_000_000;

    /// <summary>One change to the base: its lines <c>[Start, End)</c> became <paramref name="Lines"/>.</summary>
    private readonly record struct Hunk(int Start, int End, string[] Lines);

    /// <summary>Applies the change from <paramref name="before"/> to <paramref name="mine"/> to <paramref name="current"/>.</summary>
    /// <param name="before">The text the edit started from.</param>
    /// <param name="mine">The text the edit made of it.</param>
    /// <param name="current">The text as it is now.</param>
    /// <returns>The merged text; null when it is empty.</returns>
    public static string? Merge(string? before, string? mine, string? current)
    {
        before ??= "";
        mine ??= "";
        current ??= "";
        if (current == before || current == mine) return NullIfEmpty(mine);
        if (mine == before) return NullIfEmpty(current);

        var baseLines = Lines(before);
        var theirs = Diff(baseLines, Lines(current));
        var ours = Diff(baseLines, Lines(mine));

        var merged = new List<string>();
        int at = 0, t = 0, o = 0;
        while (t < theirs.Count || o < ours.Count)
        {
            // The next change on either side, and every change that overlaps it or another in the
            // group: together they are one region of the base that both sides may have rewritten.
            var start = Math.Min(t < theirs.Count ? theirs[t].Start : int.MaxValue, o < ours.Count ? ours[o].Start : int.MaxValue);
            var takeTheirs = t < theirs.Count && theirs[t].Start == start
                && (o >= ours.Count || Before(theirs[t], ours[o]) || Overlap(theirs[t], ours[o]) || ours[o].Start > start);
            var end = takeTheirs ? theirs[t].End : ours[o].End;
            int tEnd = takeTheirs ? t + 1 : t, oEnd = takeTheirs ? o : o + 1;
            for (var grew = true; grew;)
            {
                grew = false;
                var region = new Hunk(start, end, []);
                if (tEnd < theirs.Count && Overlap(region, theirs[tEnd])) { end = Math.Max(end, theirs[tEnd++].End); grew = true; }
                else if (oEnd < ours.Count && Overlap(region, ours[oEnd])) { end = Math.Max(end, ours[oEnd++].End); grew = true; }
            }

            merged.AddRange(baseLines[at..start]);
            if (tEnd == t) merged.AddRange(Apply(baseLines, start, end, ours, o, oEnd));
            else if (oEnd == o) merged.AddRange(Apply(baseLines, start, end, theirs, t, tEnd));
            else AddBoth(merged, Apply(baseLines, start, end, theirs, t, tEnd), Apply(baseLines, start, end, ours, o, oEnd));

            at = end;
            t = tEnd;
            o = oEnd;
        }
        merged.AddRange(baseLines[at..]);
        return NullIfEmpty(string.Join('\n', merged));
    }

    /// <summary>
    /// Whether two changes touch the same lines. Lines inserted next to a changed line don't: both
    /// changes stand. Two insertions at one point do.
    /// </summary>
    private static bool Overlap(Hunk a, Hunk b)
    {
        if (a.Start == a.End && b.Start == b.End) return a.Start == b.Start;
        return a.Start < b.End && b.Start < a.End;
    }

    /// <summary>Whether <paramref name="a"/> goes first: at the same line, an insertion precedes a change of the line.</summary>
    private static bool Before(Hunk a, Hunk b) => a.Start < b.Start || (a.Start == b.Start && a.End < b.End);

    /// <summary>The base's lines <c>[start, end)</c> with one side's changes to them made.</summary>
    private static List<string> Apply(string[] baseLines, int start, int end, List<Hunk> hunks, int from, int to)
    {
        var result = new List<string>();
        var at = start;
        for (var i = from; i < to; i++)
        {
            result.AddRange(baseLines[at..hunks[i].Start]);
            result.AddRange(hunks[i].Lines);
            at = hunks[i].End;
        }
        result.AddRange(baseLines[at..end]);
        return result;
    }

    /// <summary>Adds both versions of a region, writing the lines they begin and end with only once.</summary>
    /// <remarks>When one version holds the other whole, it is the only one needed.</remarks>
    private static void AddBoth(List<string> merged, List<string> theirs, List<string> ours)
    {
        string theirText = string.Join('\n', theirs), ourText = string.Join('\n', ours);
        if (ourText.Contains(theirText, StringComparison.Ordinal)) { merged.AddRange(ours); return; }
        if (theirText.Contains(ourText, StringComparison.Ordinal)) { merged.AddRange(theirs); return; }

        var shorter = Math.Min(theirs.Count, ours.Count);
        var head = 0;
        while (head < shorter && theirs[head] == ours[head]) head++;
        var tail = 0;
        while (tail < shorter - head && theirs[^(tail + 1)] == ours[^(tail + 1)]) tail++;

        merged.AddRange(theirs.Take(theirs.Count - tail));
        merged.AddRange(ours.Skip(head));
    }

    /// <summary>The changes that turn <paramref name="from"/> into <paramref name="to"/>, in order.</summary>
    private static List<Hunk> Diff(string[] from, string[] to)
    {
        var head = 0;
        while (head < from.Length && head < to.Length && from[head] == to[head]) head++;
        var tail = 0;
        while (tail < from.Length - head && tail < to.Length - head && from[^(tail + 1)] == to[^(tail + 1)]) tail++;

        int n = from.Length - head - tail, m = to.Length - head - tail;
        if (n == 0 && m == 0) return [];
        if (n == 0 || m == 0 || (long)n * m > MaxCells)
            return [new Hunk(head, head + n, to[head..(head + m)])];

        // The longest run of common lines, from the end, so the walk below goes forward.
        var common = new int[n + 1, m + 1];
        for (var i = n - 1; i >= 0; i--)
            for (var j = m - 1; j >= 0; j--)
                common[i, j] = from[head + i] == to[head + j]
                    ? common[i + 1, j + 1] + 1
                    : Math.Max(common[i + 1, j], common[i, j + 1]);

        var hunks = new List<Hunk>();
        int a = 0, b = 0, startA = 0, startB = 0;
        void Close()
        {
            if (a > startA || b > startB)
                hunks.Add(new Hunk(head + startA, head + a, to[(head + startB)..(head + b)]));
        }
        while (a < n && b < m)
        {
            if (from[head + a] == to[head + b])
            {
                Close();
                startA = ++a;
                startB = ++b;
            }
            else if (common[a + 1, b] >= common[a, b + 1]) a++;
            else b++;
        }
        a = n;
        b = m;
        Close();
        return hunks;
    }

    /// <summary>The text's lines; none for an empty text, so writing into an empty note is an insertion.</summary>
    private static string[] Lines(string text) => text.Length == 0 ? [] : text.Split('\n');

    private static string? NullIfEmpty(string text) => text.Length == 0 ? null : text;
}
