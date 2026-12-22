using System.Text.Json;
using System.Text.Json.Serialization;

namespace keepITCore.Infrastructure;

/// <summary>
/// Leaves NUL characters out of every string a client sends. PostgreSQL can't store one, so a note
/// with a NUL pasted into it failed with a 500 on every save, and an app that keeps retrying a
/// failed save never got past it. The character is invisible and means nothing in a note, so
/// dropping it loses nothing, where refusing the note would.
/// </summary>
public sealed class NulStrippingStringConverter : JsonConverter<string>
{
    public override string? Read(ref Utf8JsonReader reader, Type typeToConvert, JsonSerializerOptions options)
    {
        // As the built-in converter does: anything but a string is refused as a bad request.
        if (reader.TokenType != JsonTokenType.String) throw new JsonException();
        var text = reader.GetString();
        return text is not null && text.Contains('\0') ? text.Replace("\0", "") : text;
    }

    public override void Write(Utf8JsonWriter writer, string value, JsonSerializerOptions options) =>
        writer.WriteStringValue(value);

    // Strings are also dictionary keys (a validation problem's fields), which have their own methods.
    public override string ReadAsPropertyName(ref Utf8JsonReader reader, Type typeToConvert, JsonSerializerOptions options) =>
        reader.GetString()!;

    public override void WriteAsPropertyName(Utf8JsonWriter writer, string value, JsonSerializerOptions options) =>
        writer.WritePropertyName(value);
}
