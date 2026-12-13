using HomeBridge.Core;
using Xunit;

public sealed class IncomingTransferTests
{
    private sealed class Exchange : MemoryStream
    {
        public MemoryStream Replies { get; } = new();
        public Exchange(byte[] bytes) : base(bytes) { }
        public override ValueTask WriteAsync(ReadOnlyMemory<byte> buffer, CancellationToken ct = default)
            => Replies.WriteAsync(buffer, ct);
    }

    [Theory]
    [InlineData(false, false, false)]
    [InlineData(true, false, false)]
    [InlineData(true, true, false)]
    [InlineData(true, true, true)]
    public async Task OnlyConfirmedPairedBatchesReachTheChosenFolder(bool paired, bool accept, bool duplicate)
    {
        using var state = new Scratch();
        using var inbox = new Scratch();
        var store = new StateStore(state.Path);
        var settings = new UserSettings();
        if (paired) settings.Peers.Add(new("pin", "Android A15"));
        using var identity = Identity.Load(store);
        await using var host = new NetworkAgent(store, settings, identity);
        var target = Path.Combine(inbox.Path, "test.txt");
        if (duplicate) File.WriteAllText(target, "original");
        bool asked = false;
        host.ChooseReceiveFolder = (peer, files, _) =>
        {
            Assert.Equal("Android A15", peer.Name);
            Assert.Equal(2, files.Count);
            Assert.Equal("test.txt", files[0].Name);
            asked = true;
            return Task.FromResult(accept ? inbox.Path : null);
        };
        using var input = new MemoryStream();
        await Wire.Write(input, new OfferHeader(2), default);
        await Wire.Write(input, new OfferedFile("test.txt", 3), default);
        await Wire.Write(input, new OfferedFile("empty.txt", 0), default);
        var before = input.Length;
        input.Write("new"u8);
        using var exchange = new Exchange(input.ToArray());
        await host.ReceiveOffer("pin", exchange, default);
        Assert.Empty(settings.Shares);
        Assert.Equal(paired, asked);
        var saved = paired && accept && !duplicate;
        Assert.Equal(saved, File.Exists(Path.Combine(inbox.Path, "empty.txt")));
        Assert.Equal(duplicate || saved, File.Exists(target));
        if (duplicate || saved) Assert.Equal(duplicate ? "original" : "new", File.ReadAllText(target));
        if (!saved) Assert.True(exchange.Position <= before);
        if (!paired) { Assert.Equal(0, exchange.Replies.Length); return; }
        exchange.Replies.Position = 0;
        async Task<string> Status() => (await Wire.Read<OfferResult>(exchange.Replies, default)).Status;
        Assert.Equal("ready", await Status());
        Assert.Equal(duplicate ? "duplicate" : accept ? "accepted" : "declined", await Status());
        if (saved) { Assert.Equal("saved", await Status()); Assert.Equal("saved", await Status()); }
    }
}
