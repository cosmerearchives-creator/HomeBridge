using System.Security.Authentication;

namespace HomeBridge.Core;

public sealed record OfferedFile(string Name, long Size);
internal sealed record OfferHeader(int Count);
internal sealed record OfferResult(string Status);

public sealed partial class NetworkAgent
{
    private readonly SemaphoreSlim _receivePrompt = new(1, 1);
    public Func<TrustedPeer, IReadOnlyList<OfferedFile>, CancellationToken, Task<string?>>? ChooseReceiveFolder { get; set; }
    public Action<string>? ReceiveStatus { get; set; }

    internal async Task ReceiveOffer(string pin, Stream stream, CancellationToken ct)
    {
        TrustedPeer? peer;
        lock (settings) peer = settings.Peers.FirstOrDefault(p => p.Fingerprint == pin);
        if (peer is null) return;
        var choose = ChooseReceiveFolder;
        if (choose == null || !_receivePrompt.Wait(0))
        {
            await Wire.Write(stream, new OfferResult("busy"), ct);
            return;
        }

        var files = new List<OfferedFile>();
        string? folder;
        try
        {
            using var metadata = CancellationTokenSource.CreateLinkedTokenSource(ct);
            metadata.CancelAfter(TimeSpan.FromSeconds(20));
            await Wire.Write(stream, new OfferResult("ready"), metadata.Token);
            var header = await Wire.Read<OfferHeader>(stream, metadata.Token);
            if (header.Count is < 1 or > MaxEntries) throw new InvalidDataException("Invalid file count.");
            var names = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            for (int i = 0; i < header.Count; i++)
            {
                var item = await Wire.Read<OfferedFile>(stream, metadata.Token);
                SharePaths.Child("", item.Name);
                if (item.Size is < 0 or > MaxFileSize || !names.Add(item.Name)
                    || item.Name.Any(c => char.IsControl(c) || char.GetUnicodeCategory(c) == System.Globalization.UnicodeCategory.Format))
                {
                    await Wire.Write(stream, new OfferResult("invalid"), ct);
                    return;
                }
                files.Add(item);
            }
            if (!IsTrusted(pin)) return;
            using var consent = CancellationTokenSource.CreateLinkedTokenSource(ct);
            consent.CancelAfter(TimeSpan.FromMinutes(2));
            try { folder = await choose(peer, files.AsReadOnly(), consent.Token).WaitAsync(consent.Token); }
            catch (OperationCanceledException) when (!ct.IsCancellationRequested) { folder = null; }
            if (consent.IsCancellationRequested) folder = null;
        }
        finally { _receivePrompt.Release(); }

        if (folder == null || !IsTrusted(pin))
        {
            await Wire.Write(stream, new OfferResult("declined"), ct);
            return;
        }

        int saved = 0;
        try
        {
            using var directory = ContainedPath.Directory(folder);
            var relative = Path.GetRelativePath(store.DirectoryPath, directory.Path);
            if (relative == "." || (!Path.IsPathRooted(relative) && relative != ".." && !relative.StartsWith(@"..\", StringComparison.Ordinal)))
                throw new InvalidDataException("Choose a folder outside HomeBridge settings.");
            var paths = files.Select(f => SharePaths.Child(directory.Path, f.Name)).ToArray();
            if (paths.Any(Path.Exists))
            {
                await Wire.Write(stream, new OfferResult("duplicate"), ct);
                ReceiveStatus?.Invoke("A file already exists. Retry and choose a different folder.");
                return;
            }
            if (!IsTrusted(pin)) throw new AuthenticationException();
            await Wire.Write(stream, new OfferResult("accepted"), ct);
            foreach (var file in files)
            {
                ReceiveStatus?.Invoke($"Receiving {saved + 1} of {files.Count} from {peer.Name}…");
                await SharePaths.ReceiveNew(stream, paths[saved], file.Size, () => IsTrusted(pin), null, ct);
                saved++;
                await Wire.Write(stream, new OfferResult("saved"), ct);
            }
            ReceiveStatus?.Invoke($"Received {saved} from {peer.Name} in {directory.Path}");
        }
        catch
        {
            ReceiveStatus?.Invoke($"Transfer stopped. Saved {saved} of {files.Count} from {peer.Name}.");
            throw;
        }
    }
}
