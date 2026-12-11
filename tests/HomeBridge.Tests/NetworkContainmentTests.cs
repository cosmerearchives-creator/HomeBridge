using HomeBridge.Core;
using Xunit;

[Collection("Network")]
public sealed class NetworkContainmentTests
{
    [Fact]
    public async Task AuthenticatedPeerCannotReadOrWriteThroughJunctionOrReplacedShare()
    {
        using var scratch = new Scratch();
        var shared = Directory.CreateDirectory(Path.Combine(scratch.Path, "share")).FullName;
        var outside = Directory.CreateDirectory(Path.Combine(scratch.Path, "outside")).FullName;
        File.WriteAllText(Path.Combine(outside, "private.txt"), "private");
        var source = Path.Combine(scratch.Path, "upload.txt"); File.WriteAllText(source, "upload");
        var link = Path.Combine(shared, "escape"); ContainmentTests.Junction(link, outside);
        var hostStore = new StateStore(Path.Combine(scratch.Path, "host"));
        var clientStore = new StateStore(Path.Combine(scratch.Path, "client"));
        using var hostIdentity = Identity.Load(hostStore); using var clientIdentity = Identity.Load(clientStore);
        var share = new SharedLocation(Guid.NewGuid(), shared, true);
        var peer = new TrustedPeer(Identity.Fingerprint(hostIdentity), "Host", "127.0.0.1");
        var settings = new UserSettings { Shares = [share], Peers = [new(Identity.Fingerprint(clientIdentity), "Client")] };
        await using var host = new NetworkAgent(hostStore, settings, hostIdentity);
        await using var client = new NetworkAgent(clientStore, new UserSettings { Peers = [peer] }, clientIdentity);
        host.Start(); using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(20)); var ct = deadline.Token;
        try
        {
            Assert.Empty(await client.Browse(peer, share.Id, "", ct));
            await Assert.ThrowsAnyAsync<IOException>(() => client.Browse(peer, share.Id, "escape", ct));
            await Assert.ThrowsAnyAsync<IOException>(() => client.Download(peer, share.Id, "escape/private.txt", Path.Combine(scratch.Path, "received"), null, ct));
            await Assert.ThrowsAnyAsync<IOException>(() => client.Upload(peer, share.Id, "escape/new/file", source, null, ct));
            await Assert.ThrowsAnyAsync<IOException>(() => client.CreateUploadFolder(peer, share.Id, "escape/new", ct));
            Assert.Single(Directory.GetFileSystemEntries(outside));
            Assert.False(File.Exists(Path.Combine(scratch.Path, "received")));
            Directory.Delete(link);
            Directory.Move(shared, shared + "-original");
            ContainmentTests.Junction(shared, outside);
            try
            {
                await Assert.ThrowsAnyAsync<IOException>(() => client.Browse(peer, share.Id, "", ct));
                await Assert.ThrowsAnyAsync<IOException>(() => client.Upload(peer, share.Id, "new/file", source, null, ct));
                Assert.Single(Directory.GetFileSystemEntries(outside));
            }
            finally { Directory.Delete(shared); }
        }
        finally { if (Directory.Exists(link)) Directory.Delete(link); }
    }
}
