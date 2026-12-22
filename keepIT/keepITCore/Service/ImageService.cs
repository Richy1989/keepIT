using keepITCore.Infrastructure;
using Microsoft.Extensions.Options;
using SixLabors.ImageSharp;
using SixLabors.ImageSharp.Formats;
using SixLabors.ImageSharp.Formats.Gif;
using SixLabors.ImageSharp.Formats.Jpeg;
using SixLabors.ImageSharp.Formats.Png;
using SixLabors.ImageSharp.Processing;

namespace keepITCore.Service
{
    /// <summary>
    /// Stores uploaded images on disk under a caller-supplied directory. Defense in depth for
    /// uploads: the client's filename is never used (a fresh GUID name is generated) and the file's
    /// <em>content</em> must carry a known image signature — an extension check alone would let a
    /// renamed script or HTML file onto the disk. Like a note's images, a picture is re-encoded to
    /// drop its metadata: a phone photo carries the GPS position it was taken at.
    /// </summary>
    public class ImageService(IOptions<MediaOptions> options)
    {
        private const int JpegQuality = 88;

        /// <summary>First frame only: it is a face, not an animation (a GIF is kept as uploaded).</summary>
        private static readonly DecoderOptions Decoding = new() { MaxFrames = 1 };

        /// <summary>
        /// Validates the file's magic bytes and, if it's a real image, writes it without its
        /// metadata to <paramref name="uploadDir"/> under a generated name.
        /// </summary>
        /// <param name="file">The uploaded file.</param>
        /// <param name="uploadDir">The absolute directory to write into (must already exist).</param>
        /// <param name="ct">Cancellation token.</param>
        /// <returns>The generated filename, or null when the content is not a recognized image.</returns>
        public async Task<string?> Upload(IFormFile file, string uploadDir, CancellationToken ct)
        {
            await using (var probe = file.OpenReadStream())
            {
                if (!await LooksLikeImageAsync(probe, ct))
                    return null;
            }

            using var upload = new MemoryStream();
            await file.CopyToAsync(upload, ct);
            if (await StripAsync(upload, ct) is not { } stripped) return null;
            await using var content = stripped.Content;

            // Don't trust the client filename — generate our own, extension included.
            var fileName = $"{Guid.NewGuid():N}{stripped.Extension}";
            await using var stream = File.Create(Path.Combine(uploadDir, fileName));
            await content.CopyToAsync(stream, ct);

            return fileName;
        }

        /// <summary>
        /// Whether an exception from decoding means the bytes are no usable picture. ImageSharp has
        /// exceptions for that, but a cut-off JPEG makes its decoder throw a NullReferenceException.
        /// The bytes are in memory by then, so nothing else can be behind one, and a 500 would have
        /// the app try the same broken file for ever.
        /// </summary>
        public static bool IsUnreadable(Exception ex) =>
            ex is ImageFormatException or NotSupportedException or NullReferenceException
                or IndexOutOfRangeException or ArgumentException or OverflowException;

        /// <summary>
        /// Removes the metadata from a stored picture, in place. The format stays, since the file's
        /// extension names it, and so does the name, which the account points at.
        /// </summary>
        /// <param name="path">The stored picture.</param>
        /// <param name="ct">Cancellation token.</param>
        /// <returns>Whether it was rewritten; false when it is gone, clean already or unreadable.</returns>
        public async Task<bool> StripStoredAsync(string path, CancellationToken ct)
        {
            if (!File.Exists(path)) return false;
            using var stored = new MemoryStream(await File.ReadAllBytesAsync(path, ct));
            try
            {
                var info = await Image.IdentifyAsync(Decoding, stored, ct);
                if (info.Metadata.ExifProfile is null && info.Metadata.XmpProfile is null
                    && info.Metadata.IptcProfile is null)
                    return false;
            }
            catch (Exception ex) when (IsUnreadable(ex))
            {
                return false;
            }

            if (await StripAsync(stored, ct) is not { } stripped) return false;
            await using var content = stripped.Content;

            // Aside and moved into place: a reader never sees half a picture.
            var tmp = $"{path}.{Guid.NewGuid():N}.tmp";
            try
            {
                await using (var file = File.Create(tmp)) await content.CopyToAsync(file, ct);
                File.Move(tmp, path, overwrite: true);
            }
            catch
            {
                File.Delete(tmp);
                throw;
            }
            return true;
        }

        /// <summary>
        /// The picture upright and without metadata, in the format it came in: a PNG or WebP keeps its
        /// transparency. A GIF is returned as it is: re-encoding would lose its animation, and it has
        /// no place for a camera's metadata.
        /// </summary>
        /// <param name="picture">The picture, seekable.</param>
        /// <param name="ct">Cancellation token.</param>
        /// <returns>The bytes from their start and the extension for them; null when it can't be read or is too large.</returns>
        private async Task<(MemoryStream Content, string Extension)?> StripAsync(MemoryStream picture, CancellationToken ct)
        {
            try
            {
                picture.Position = 0;
                var info = await Image.IdentifyAsync(Decoding, picture, ct);
                if ((long)info.Width * info.Height > options.Value.MaxImagePixels) return null;

                var result = new MemoryStream();
                picture.Position = 0;
                if (info.Metadata.DecodedImageFormat is GifFormat)
                {
                    await picture.CopyToAsync(result, ct);
                    result.Position = 0;
                    return (result, ".gif");
                }

                using var image = await Image.LoadAsync(Decoding, picture, ct);
                image.Mutate(x => x.AutoOrient());
                image.Metadata.ExifProfile = null;
                image.Metadata.XmpProfile = null;
                image.Metadata.IptcProfile = null;

                string extension;
                switch (info.Metadata.DecodedImageFormat?.Name)
                {
                    case "PNG":
                        image.Metadata.GetPngMetadata().TextData.Clear();
                        await image.SaveAsPngAsync(result, new PngEncoder(), ct);
                        extension = ".png";
                        break;
                    case "WEBP":
                        await image.SaveAsWebpAsync(result, ct);
                        extension = ".webp";
                        break;
                    default:
                        await image.SaveAsJpegAsync(result, new JpegEncoder { Quality = JpegQuality }, ct);
                        extension = ".jpg";
                        break;
                }
                result.Position = 0;
                return (result, extension);
            }
            catch (Exception ex) when (IsUnreadable(ex))
            {
                return null;
            }
        }

        /// <summary>
        /// True when the stream starts with a JPEG, PNG, GIF, or WebP signature — the formats the
        /// profile-image endpoint accepts. Shared with <see cref="NoteMediaProcessor"/> so note
        /// attachments are validated against the same signature table.
        /// </summary>
        internal static async Task<bool> LooksLikeImageAsync(Stream stream, CancellationToken ct)
        {
            var header = new byte[12];
            var read = await stream.ReadAtLeastAsync(header, header.Length, throwOnEndOfStream: false, ct);

            // JPEG: FF D8 FF
            if (read >= 3 && header[0] == 0xFF && header[1] == 0xD8 && header[2] == 0xFF)
                return true;
            // PNG: 89 'P' 'N' 'G' 0D 0A 1A 0A
            if (read >= 8 && header[0] == 0x89 && header[1] == 'P' && header[2] == 'N' && header[3] == 'G'
                && header[4] == 0x0D && header[5] == 0x0A && header[6] == 0x1A && header[7] == 0x0A)
                return true;
            // GIF: "GIF87a" / "GIF89a"
            if (read >= 6 && header[0] == 'G' && header[1] == 'I' && header[2] == 'F'
                && header[3] == '8' && (header[4] == '7' || header[4] == '9') && header[5] == 'a')
                return true;
            // WebP: "RIFF" <size> "WEBP"
            if (read >= 12 && header[0] == 'R' && header[1] == 'I' && header[2] == 'F' && header[3] == 'F'
                && header[8] == 'W' && header[9] == 'E' && header[10] == 'B' && header[11] == 'P')
                return true;

            return false;
        }
    }
}
