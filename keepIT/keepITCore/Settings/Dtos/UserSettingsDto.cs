namespace keepITCore.Settings.Dtos
{
    /// <summary>The caller's UI settings. Also used as the request body for updates (Id is ignored).</summary>
    public class UserSettingsDto
    {
        /// <summary>Settings row id. Server-assigned; ignored on update.</summary>
        public Guid? Id { get; set; }

        /// <summary>Global UI accent color key (e.g. "forest").</summary>
        public string GlobalAccentColor { get; set; } = "forest";

        /// <summary>UI theme preference: "light", "dim", "dark", or "system".</summary>
        public string Theme { get; set; } = "dark";

        /// <summary>
        /// How the caller's notes are ordered, on all their devices: <c>"updated"</c> (most recently
        /// edited first) or <c>"custom"</c> (by <c>NoteDto.sortKey</c>, arranged by dragging). Always
        /// set in a response. In an update, null leaves it as it is: apps from before the setting
        /// existed send theme and accent alone, and must not switch a user's order back.
        /// </summary>
        public string? NoteOrder { get; set; }
    }
}
