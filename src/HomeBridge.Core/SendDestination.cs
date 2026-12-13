namespace HomeBridge.Core;

public sealed record SendDestination(TrustedPeer Peer, SharedEntry Folder)
{
    public string Label => $"{Peer.Name} ({Peer.Address})  →  {Folder.Name}";

    public static IEnumerable<SendDestination> FromRoots(TrustedPeer peer, IEnumerable<SharedEntry> roots) =>
        roots.Where(root => root is { Folder: true, Upload: true } && root.Share != Guid.Empty)
            .OrderBy(root => root.Name, StringComparer.OrdinalIgnoreCase)
            .Select(root => new SendDestination(peer, root));
}
