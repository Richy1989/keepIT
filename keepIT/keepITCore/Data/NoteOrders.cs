namespace keepITCore.Data;

/// <summary>The values of <see cref="UserSettings.NoteOrder"/>. Never rename one: the column holds it.</summary>
public static class NoteOrders
{
    /// <summary>Most recently edited first (pinned notes still on top). The default.</summary>
    public const string Updated = "updated";

    /// <summary>The user's own arrangement, by <see cref="NoteUserState.SortKey"/>.</summary>
    public const string Custom = "custom";

    /// <summary>Every accepted value.</summary>
    public static readonly IReadOnlySet<string> All = new HashSet<string>(StringComparer.Ordinal) { Updated, Custom };
}
