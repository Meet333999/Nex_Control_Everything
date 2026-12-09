namespace NexusRemote.Core;

public static class SafeUrlValidator
{
    public static bool TryValidateHttpUrl(string? rawUrl, out Uri? validatedUri, out string? error)
    {
        validatedUri = null;
        error = null;

        if (string.IsNullOrWhiteSpace(rawUrl))
        {
            error = "URL cannot be empty.";
            return false;
        }

        var trimmed = rawUrl.Trim();
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var uri))
        {
            error = "Malformed URL.";
            return false;
        }

        if (!string.Equals(uri.Scheme, Uri.UriSchemeHttp, StringComparison.OrdinalIgnoreCase) &&
            !string.Equals(uri.Scheme, Uri.UriSchemeHttps, StringComparison.OrdinalIgnoreCase))
        {
            error = $"Blocked unsafe URL scheme '{uri.Scheme}:'. Only http and https are allowed.";
            return false;
        }

        if (string.IsNullOrWhiteSpace(uri.Host))
        {
            error = "URL must contain a valid host.";
            return false;
        }

        validatedUri = uri;
        return true;
    }
}
