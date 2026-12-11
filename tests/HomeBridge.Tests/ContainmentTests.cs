using System.Diagnostics;
using System.Runtime.InteropServices;
using HomeBridge.Core;
using Xunit;

public sealed class ContainmentTests
{
    private static string Folder(string root, string name) => Directory.CreateDirectory(Path.Combine(root, name)).FullName;
    internal static void Junction(string path, string target)
    {
        var start = new ProcessStartInfo("powershell.exe") { UseShellExecute = false, CreateNoWindow = true, RedirectStandardError = true };
        start.ArgumentList.Add("-NoProfile"); start.ArgumentList.Add("-NonInteractive"); start.ArgumentList.Add("-Command");
        start.ArgumentList.Add($"$ErrorActionPreference='Stop'; New-Item -ItemType Junction -Path '{path.Replace("'", "''")}' -Target '{target.Replace("'", "''")}' | Out-Null");
        using var process = Process.Start(start)!;
        var error = process.StandardError.ReadToEnd(); process.WaitForExit();
        Assert.True(process.ExitCode == 0, error);
    }

    [Theory]
    [InlineData("../outside/file")]
    [InlineData("valid/../../outside")]
    [InlineData("valid/C:secret")]
    [InlineData("valid//file")]
    [InlineData("valid/NUL.txt")]
    [InlineData("valid/alias.")]
    public void InvalidPathsCannotCreateEvenTheirValidPrefix(string relative)
    {
        using var scratch = new Scratch();
        Assert.Throws<InvalidDataException>(() => ContainedPath.File(scratch.Path, relative, true));
        Assert.Empty(Directory.GetFileSystemEntries(scratch.Path));
    }

    [Fact]
    public void JunctionsAtRootOrNestedComponentsAreRejectedBeforeWrites()
    {
        using var scratch = new Scratch();
        var shared = Folder(scratch.Path, "share"); var outside = Folder(scratch.Path, "outside");
        var link = Path.Combine(shared, "link"); Junction(link, outside);
        try
        {
            Assert.Throws<InvalidDataException>(() => ContainedPath.Directory(link));
            Assert.Throws<InvalidDataException>(() => ContainedPath.File(shared, "link/new/file", true));
            Assert.Throws<InvalidDataException>(() => ContainedPath.Directory(shared, "link/new", true));
            Assert.Empty(Directory.GetFileSystemEntries(outside));
        }
        finally { Directory.Delete(link); }
    }

    [Fact]
    public void JunctionAncestorAboveShareIsRejected()
    {
        using var scratch = new Scratch();
        var outside = Folder(scratch.Path, "outside"); Folder(outside, "share");
        var link = Path.Combine(scratch.Path, "link"); Junction(link, outside);
        try { Assert.Throws<InvalidDataException>(() => ContainedPath.Directory(Path.Combine(link, "share"))); }
        finally { Directory.Delete(link); }
    }

    [Fact]
    public void AncestorsCannotBeRenamedWhileAFileOperationIsActive()
    {
        using var scratch = new Scratch();
        var shared = Folder(scratch.Path, "share"); var nested = Folder(shared, "nested");
        using (var target = ContainedPath.File(shared, "nested/file", true))
        {
            Assert.ThrowsAny<IOException>(() => Directory.Move(nested, nested + "-moved"));
            Assert.ThrowsAny<IOException>(() => Directory.Move(shared, shared + "-moved"));
        }
        Directory.Move(nested, nested + "-moved"); // Handles really were released.
    }

    [Fact]
    public void HardLinkedSourceCannotExposeAnOutsideFile()
    {
        using var scratch = new Scratch();
        var shared = Folder(scratch.Path, "share");
        var outside = Path.Combine(scratch.Path, "private.txt"); File.WriteAllText(outside, "private");
        var link = Path.Combine(shared, "alias.txt");
        Assert.True(CreateHardLinkW(link, outside, IntPtr.Zero));
        using var location = ContainedPath.File(shared, "alias.txt");
        Assert.Throws<InvalidDataException>(() => location.OpenRead());
    }

    [Fact]
    public async Task StagingAndAncestorsStayPinnedUntilCommit()
    {
        using var scratch = new Scratch();
        var shared = Folder(scratch.Path, "share");
        var target = Path.Combine(shared, "result.bin");
        var payload = new byte[131077]; new Random(7).NextBytes(payload);
        var progress = new ImmediateProgress(_ => {
            Assert.ThrowsAny<IOException>(() => Directory.Move(shared, shared + "-moved"));
            var staging = Assert.Single(Directory.GetFiles(shared, ".homebridge-*.partial"));
            Assert.ThrowsAny<IOException>(() => File.Delete(staging));
        });
        await SharePaths.ReceiveNew(new MemoryStream(payload), target, payload.Length, () => true, progress, default);
        Assert.Equal(payload, File.ReadAllBytes(target));
        Assert.Single(Directory.GetFiles(shared));
    }

    [Fact]
    public async Task DestinationAppearingDuringTransferIsNeverReplaced()
    {
        using var scratch = new Scratch(); var target = Path.Combine(scratch.Path, "result");
        await Assert.ThrowsAnyAsync<IOException>(() => SharePaths.ReceiveNew(new MemoryStream([1]), target, 1,
            () => true, new ImmediateProgress(_ => File.WriteAllText(target, "keep")), default));
        Assert.Equal("keep", File.ReadAllText(target)); Assert.Single(Directory.GetFiles(scratch.Path));
    }

    [Fact]
    public async Task CancellationAndRevocationRemoveOnlyStaging()
    {
        using var scratch = new Scratch(); var target = Path.Combine(scratch.Path, "result");
        using var cancellation = new CancellationTokenSource();
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => SharePaths.ReceiveNew(new MemoryStream(new byte[100000]), target,
            100000, () => true, new ImmediateProgress(_ => cancellation.Cancel()), cancellation.Token));
        Assert.Empty(Directory.GetFiles(scratch.Path));
        bool allowed = true;
        await Assert.ThrowsAsync<System.Security.Authentication.AuthenticationException>(() => SharePaths.ReceiveNew(
            new MemoryStream([1]), target, 1, () => allowed, new ImmediateProgress(_ => allowed = false), default));
        Assert.Empty(Directory.GetFiles(scratch.Path));
    }

    private sealed class ImmediateProgress(Action<long> report) : IProgress<long> { public void Report(long value) => report(value); }

    [Fact]
    public async Task LocalDestinationCannotNameAnAlternateDataStream()
    {
        using var scratch = new Scratch();
        var original = Path.Combine(scratch.Path, "keep.txt"); File.WriteAllText(original, "keep");
        await Assert.ThrowsAsync<InvalidDataException>(() => SharePaths.ReceiveNew(new MemoryStream([1]), original + ":stream", 1,
            () => true, null, default));
        Assert.Equal("keep", File.ReadAllText(original)); Assert.Single(Directory.GetFiles(scratch.Path));
    }

    [Fact]
    public void PinnedDirectoriesRejectWriteHandlesNeededToChangeReparsePoints()
    {
        using var scratch = new Scratch();
        using var pinned = ContainedPath.Directory(scratch.Path);
        using var writer = CreateFileW(scratch.Path, 0x40000000, 7, IntPtr.Zero, 3, 0x02200000, IntPtr.Zero);
        Assert.True(writer.IsInvalid);
        Assert.Equal(32, Marshal.GetLastWin32Error()); // ERROR_SHARING_VIOLATION
    }

    [Fact]
    public void FilesystemReadDenialIsRespected()
    {
        using var scratch = new Scratch(); var path = Path.Combine(scratch.Path, "denied.txt"); File.WriteAllText(path, "private");
        var file = new FileInfo(path);
        var previous = System.IO.FileSystemAclExtensions.GetAccessControl(file);
        var denied = System.IO.FileSystemAclExtensions.GetAccessControl(file);
        denied.AddAccessRule(new System.Security.AccessControl.FileSystemAccessRule(
            System.Security.Principal.WindowsIdentity.GetCurrent().User!, System.Security.AccessControl.FileSystemRights.ReadData,
            System.Security.AccessControl.AccessControlType.Deny));
        try
        {
            System.IO.FileSystemAclExtensions.SetAccessControl(file, denied);
            using var location = ContainedPath.File(path, "");
            var error = Assert.ThrowsAny<IOException>(() => location.OpenRead());
            Assert.Equal(unchecked((int)0x80070005), error.HResult);
        }
        finally { System.IO.FileSystemAclExtensions.SetAccessControl(file, previous); }
    }

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern Microsoft.Win32.SafeHandles.SafeFileHandle CreateFileW(string path, uint access, uint share, IntPtr security, uint disposition, uint flags, IntPtr template);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CreateHardLinkW(string file, string existing, IntPtr security);
}
