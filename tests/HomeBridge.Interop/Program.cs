using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography.X509Certificates;
using HomeBridge.Core;

if (args.Length != 2) throw new ArgumentException("Usage: HomeBridge.Interop <java executable> <classpath file>");
var address = Dns.GetHostAddresses(Dns.GetHostName()).FirstOrDefault(a => a.AddressFamily == AddressFamily.InterNetwork &&
    !IPAddress.IsLoopback(a) && LanAddress.IsLocal(a) && a.GetAddressBytes()[0] != 169)
    ?? throw new InvalidOperationException("A private IPv4 interface is required for the unchanged Android LAN-only policy.");
var root = Path.Combine(Path.GetTempPath(), "HomeBridgeInterop", Guid.NewGuid().ToString("N"));
Directory.CreateDirectory(root);
try
{
    var shared = Directory.CreateDirectory(Path.Combine(root, "shared")).FullName;
    var readOnly = Directory.CreateDirectory(Path.Combine(root, "readonly")).FullName;
    var bytes = Enumerable.Range(0, 131077).Select(i => (byte)(i * 31)).ToArray();
    File.WriteAllBytes(Path.Combine(shared, "unicode-雪.bin"), bytes);
    File.WriteAllText(Path.Combine(root, "private.txt"), "private");
    var store = new StateStore(Path.Combine(root, "host-state"));
    using var identity = Identity.Load(store);
    var clientStore = new StateStore(Path.Combine(root, "client-state"));
    using var clientIdentity = Identity.Load(clientStore);
    var pfx = Path.Combine(clientStore.DirectoryPath, "temporary-test-identity.pfx");
    File.WriteAllBytes(pfx, clientIdentity.Export(X509ContentType.Pfx));
    var settings = new UserSettings { DeviceName = "Interop host", Shares = [new(Guid.NewGuid(), shared, true), new(Guid.NewGuid(), readOnly, false)] };
    var code = Path.Combine(root, "code"); var revoke = Path.Combine(root, "revoke"); var ack = Path.Combine(root, "ack");
    await using var agent = new NetworkAgent(store, settings, identity);
    agent.ConfirmNearbyPairing = (prompt, ct) => { File.WriteAllText(code, prompt.Code); return Task.FromResult(true); };
    agent.Start(); agent.OpenNearbyPairing();
    var start = new ProcessStartInfo(args[0]) { UseShellExecute = false, CreateNoWindow = true, RedirectStandardOutput = true, RedirectStandardError = true };
    foreach (var argument in new[] { "-cp", File.ReadAllText(args[1]).Trim(), "com.cosmerearchives.homebridge.InteropProbe", address.ToString(), Identity.Fingerprint(identity), pfx, code, revoke, ack })
        start.ArgumentList.Add(argument);
    using var process = Process.Start(start)!;
    var stdout = process.StandardOutput.ReadToEndAsync(); var stderr = process.StandardError.ReadToEndAsync();
    using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(60));
    try
    {
        while (!process.HasExited)
        {
            if (File.Exists(revoke) && !File.Exists(ack))
            {
                lock (settings) { settings.Peers.Clear(); store.Save(settings); }
                File.WriteAllText(ack, "revoked");
            }
            await Task.Delay(25, timeout.Token);
        }
    }
    catch { if (!process.HasExited) process.Kill(entireProcessTree: true); await process.WaitForExitAsync(); throw; }
    Console.Write(await stdout); Console.Error.Write(await stderr);
    if (process.ExitCode != 0) throw new InvalidOperationException($"Java client failed with exit code {process.ExitCode}");
    if (!File.ReadAllBytes(Path.Combine(shared, "android-upload.bin")).SequenceEqual(bytes)) throw new IOException("Upload content mismatch.");
    if (new FileInfo(Path.Combine(shared, "empty.bin")).Length != 0 || Directory.GetFileSystemEntries(readOnly).Length != 0)
        throw new IOException("Empty-file or read-only assertion failed.");
    if (Directory.GetFiles(shared, ".homebridge-*.partial").Length != 0) throw new IOException("Staging files remained.");
    Console.WriteLine("PASS: Windows verified Android upload bytes, protected destinations and staging cleanup.");
}
finally
{
    // Only this generated test directory under the configured TEMP is eligible.
    var expectedParent = Path.GetFullPath(Path.Combine(Path.GetTempPath(), "HomeBridgeInterop")) + Path.DirectorySeparatorChar;
    if (!Path.GetFullPath(root).StartsWith(expectedParent, StringComparison.OrdinalIgnoreCase)) throw new IOException("Unsafe cleanup path.");
    Directory.Delete(root, recursive: true);
}
