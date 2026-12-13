using HomeBridge.Core;
using Xunit;

public class SendDestinationTests
{
    [Fact]
    public void OnlyOffersWritableFoldersWithAValidShareId()
    {
        var peer = new TrustedPeer("pin", "Office", "192.168.1.50");
        var inbox = new SharedEntry("Inbox", true, Share: Guid.NewGuid(), Upload: true);
        var result = SendDestination.FromRoots(peer, [
            inbox with { Folder = false },
            inbox with { Upload = false },
            inbox with { Share = Guid.Empty },
            inbox
        ]);
        var target = Assert.Single(result);
        Assert.Same(peer, target.Peer);
        Assert.Equal(inbox.Share, target.Folder.Share);
        Assert.Contains(peer.Address!, target.Label);
    }
}
