using System.Buffers.Binary;
using System.Text;
using System.Text.Json;
using HomeBridge.Core;
using Xunit;

public sealed class ProtocolTests
{
    private static JsonDocument Vectors() => JsonDocument.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "homebridge-v1.json")));
    [Fact]
    public void MatchesAndroidPairingTranscript()
    {
        using var document = Vectors(); var v = document.RootElement.GetProperty("pairing");
        string Get(string key) => v.GetProperty(key).GetString()!;
        var client = Convert.FromHexString(Get("clientNonce")); var server = Convert.FromHexString(Get("serverNonce"));
        Assert.Equal(Get("clientCommitment"), PairingComparison.Commit(client));
        Assert.Equal(Get("serverCommitment"), PairingComparison.Commit(server));
        Assert.Equal(Get("code"), PairingComparison.Code(Get("serverPin"), Get("clientPin"), client, server));
    }
    [Fact]
    public async Task ReadsAndroidFramesWithUnicodeAnd64BitSizes()
    {
        using var document = Vectors();
        foreach (var vector in document.RootElement.GetProperty("frames").EnumerateArray())
        {
            var expected = vector.GetProperty("message");
            using var stream = new MemoryStream(Convert.FromBase64String(vector.GetProperty("base64").GetString()!));
            var actual = await Wire.Read<JsonElement>(stream, default);
            Assert.True(JsonElement.DeepEquals(expected, actual)); Assert.Equal(stream.Length, stream.Position);
            using var written = new MemoryStream(); await Wire.Write(written, actual, default); written.Position = 0;
            Assert.True(JsonElement.DeepEquals(expected, await Wire.Read<JsonElement>(written, default)));
        }
    }
    [Theory]
    [InlineData(0)] [InlineData(-1)] [InlineData(4097)] [InlineData(int.MaxValue)]
    public async Task InvalidFrameLengthsAreRejected(int length)
    {
        var prefix = new byte[4]; BinaryPrimitives.WriteInt32BigEndian(prefix, length);
        await Assert.ThrowsAsync<InvalidDataException>(() => Wire.Read<JsonElement>(new MemoryStream(prefix), default));
    }
    [Fact]
    public async Task TruncatedAndOversizeFramesAreRejected()
    {
        await Assert.ThrowsAsync<EndOfStreamException>(() => Wire.Read<Message>(new MemoryStream([0,0,0,3,123]), default));
        await Assert.ThrowsAsync<InvalidDataException>(() => Wire.Write(new MemoryStream(), new Message("ping", new string('x',4096)), default));
    }
}
