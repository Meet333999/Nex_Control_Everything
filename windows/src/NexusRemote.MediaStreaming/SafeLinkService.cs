using System.Diagnostics;
using NexusRemote.Core;
using NexusRemote.Settings;

namespace NexusRemote.MediaStreaming;

public sealed record LinkReceiveResult(bool Accepted, bool Opened, string Message);

public sealed class SafeLinkService
{
    private readonly NexusDatabase _db;

    public event Action<LinkHistoryRecord>? LinkReceived;

    public SafeLinkService(NexusDatabase db)
    {
        _db = db;
    }

    public LinkReceiveResult HandleIncomingLink(string rawUrl, string? title, string senderDeviceName, bool openImmediately)
    {
        if (!SafeUrlValidator.TryValidateHttpUrl(rawUrl, out var uri, out var error) || uri is null)
        {
            _db.AddLinkHistory(rawUrl ?? string.Empty, title, senderDeviceName, opened: false, blocked: true);
            return new LinkReceiveResult(false, false, error ?? "Unsafe URL blocked.");
        }

        var opened = false;
        if (openImmediately)
        {
            opened = TryOpenInDefaultBrowser(uri.AbsoluteUri);
        }

        _db.AddLinkHistory(uri.AbsoluteUri, title, senderDeviceName, opened, blocked: false);
        LinkReceived?.Invoke(new LinkHistoryRecord(0, uri.AbsoluteUri, title, senderDeviceName, DateTimeOffset.UtcNow, opened, false));

        return new LinkReceiveResult(true, opened, opened ? "Opened in default browser." : "Saved to link history.");
    }

    public static bool TryOpenInDefaultBrowser(string safeHttpUrl)
    {
        if (!SafeUrlValidator.TryValidateHttpUrl(safeHttpUrl, out var uri, out _) || uri is null)
            return false;

        try
        {
            Process.Start(new ProcessStartInfo(uri.AbsoluteUri) { UseShellExecute = true });
            return true;
        }
        catch
        {
            return false;
        }
    }
}
