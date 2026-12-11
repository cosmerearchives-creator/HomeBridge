using System.ComponentModel;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32.SafeHandles;

namespace HomeBridge.Core;

// Pin every directory from the drive root down, without following reparse points.
// Omitting write/delete sharing prevents junction changes and ancestor renames for
// the whole operation. No backup privilege is enabled; the user's ACLs still apply.
internal sealed class ContainedPath : IDisposable
{
    private readonly List<SafeFileHandle> directories = [];
    public string Path { get; private set; } = "";
    private const uint OpenReparse = 0x00200000, BackupSemantics = 0x02000000, Overlapped = 0x40000000;

    public static string Relative(string root, string relative)
    {
        if (relative is null || relative.Length > 1024) throw new InvalidDataException("Invalid relative path.");
        var result = root;
        if (relative.Length != 0)
            foreach (var name in relative.Split('/')) result = SharePaths.Child(result, name);
        return result;
    }

    public static ContainedPath Directory(string root, string relative = "", bool create = false)
    {
        _ = Relative(root, relative); // Validate all components before any mutation.
        var guard = new ContainedPath();
        try
        {
            guard.PinAbsoluteDirectory(root);
            if (relative.Length != 0)
                foreach (var segment in relative.Split('/'))
                {
                    var child = System.IO.Path.Combine(guard.Path, segment);
                    guard.PinDirectory(child, create);
                }
            return guard;
        }
        catch { guard.Dispose(); throw; }
    }

    public static ContainedPath File(string root, string relative, bool createParents = false)
    {
        var target = Relative(root, relative);
        if (relative.Length == 0)
        {
            var full = LocalPath(target);
            var parent = System.IO.Path.GetDirectoryName(full) ?? throw new InvalidDataException("Select a file.");
            SharePaths.Child(parent, System.IO.Path.GetFileName(full));
            var guard = Directory(parent);
            guard.Path = full;
            return guard;
        }
        var split = relative.LastIndexOf('/');
        var result = Directory(root, split < 0 ? "" : relative[..split], createParents);
        result.Path = target;
        return result;
    }

    private static string LocalPath(string path)
    {
        if (!System.IO.Path.IsPathFullyQualified(path) || path.Length < 3 || path[1] != ':' || path[2] != '\\' ||
            new DriveInfo(System.IO.Path.GetPathRoot(path)!).DriveType != DriveType.Fixed)
            throw new InvalidDataException("Choose a folder or file on a local fixed drive.");
        return System.IO.Path.GetFullPath(path);
    }

    private void PinAbsoluteDirectory(string path)
    {
        var full = LocalPath(path);
        var root = System.IO.Path.GetPathRoot(full)!;
        PinDirectory(root, false);
        foreach (var segment in full[root.Length..].Split('\\', StringSplitOptions.RemoveEmptyEntries))
            PinDirectory(System.IO.Path.Combine(Path, segment), false);
    }

    private void PinDirectory(string path, bool create)
    {
        // The parent is already pinned before either creating or opening this child.
        if (create && !CreateDirectoryW(path, IntPtr.Zero))
        {
            var error = Marshal.GetLastWin32Error();
            if (error != 183) throw Error(error);
        }
        // FILE_LIST_DIRECTORY is essential: a metadata-only handle does not
        // participate in the sharing checks that prevent directory renames.
        var handle = Open(path, 0x81 /* LIST_DIRECTORY + READ_ATTRIBUTES */, 1 /* SHARE_READ */, 3, BackupSemantics | OpenReparse);
        try
        {
            var info = Inspect(handle);
            if ((info.Attributes & 0x400) != 0 || (info.Attributes & 0x10) == 0)
                throw new InvalidDataException("Links, junctions and non-directories cannot be used for transfers.");
            directories.Add(handle);
            Path = path;
        }
        catch { handle.Dispose(); throw; }
    }

    public FileStream OpenRead()
    {
        var handle = Open(Path, 0x80000000, 1, 3, OpenReparse | Overlapped);
        try
        {
            var info = Inspect(handle);
            if ((info.Attributes & (0x400 | 0x10)) != 0 || info.Links != 1)
                throw new InvalidDataException("Links, hard links and directories cannot be transferred as files.");
            return new FileStream(handle, FileAccess.Read, 65536, true);
        }
        catch { handle.Dispose(); throw; }
    }

    public static FileStream CreateStaging(string path)
    {
        // A synchronous disk handle also makes the native rename's completion
        // synchronous. FileStream.WriteAsync still streams without buffering the file.
        var handle = Open(path, 0x40000000 | 0x10000 /* WRITE + DELETE */, 0, 1 /* CREATE_NEW */, OpenReparse);
        try { return new FileStream(handle, FileAccess.Write, 65536, false); }
        catch { handle.Dispose(); throw; }
    }

    public void Commit(SafeFileHandle handle)
    {
        // Rename the still-open staging file by handle. It cannot be substituted,
        // and ReplaceIfExists remains false even if a destination appears mid-transfer.
        var name = Encoding.Unicode.GetBytes(System.IO.Path.GetFileName(Path));
        var rootOffset = IntPtr.Size == 8 ? 8 : 4;
        var lengthOffset = rootOffset + IntPtr.Size;
        var nameOffset = lengthOffset + 4;
        var buffer = new byte[nameOffset + name.Length + 2];
        BitConverter.GetBytes(name.Length).CopyTo(buffer, lengthOffset);
        name.CopyTo(buffer, nameOffset);
        // A simple native rename (relative leaf, null RootDirectory) stays in the
        // staging file's existing directory without reopening a path by name.
        var status = NtSetInformationFile(handle, out _, buffer, (uint)buffer.Length, 10 /* FileRenameInformation */);
        if (status < 0) throw Error((int)RtlNtStatusToDosError(status));
    }

    public static void Discard(SafeFileHandle handle)
    {
        // Delete the exact staging object, never a path that another process can replace.
        if (!SetFileInformationByHandle(handle, 4 /* FileDispositionInfo */, [1], 1))
            throw Error(Marshal.GetLastWin32Error());
    }

    private static SafeFileHandle Open(string path, uint access, uint share, uint disposition, uint flags)
    {
        var handle = CreateFileW(path, access, share, IntPtr.Zero, disposition, flags, IntPtr.Zero);
        if (!handle.IsInvalid) return handle;
        var error = Marshal.GetLastWin32Error();
        handle.Dispose();
        throw Error(error);
    }

    private static FileInformation Inspect(SafeFileHandle handle)
    {
        if (!GetFileInformationByHandle(handle, out var info)) throw Error(Marshal.GetLastWin32Error());
        return info;
    }

    private static IOException Error(int code) => new(new Win32Exception(code).Message, unchecked((int)(0x80070000u | (uint)code)));
    public void Dispose()
    {
        for (var i = directories.Count - 1; i >= 0; i--) directories[i].Dispose();
        directories.Clear();
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct FileInformation
    {
        public uint Attributes;
        public System.Runtime.InteropServices.ComTypes.FILETIME Creation, Access, Write;
        public uint Volume, SizeHigh, SizeLow, Links, IndexHigh, IndexLow;
    }
    [StructLayout(LayoutKind.Sequential)]
    private struct IoStatusBlock { public IntPtr Status; public UIntPtr Information; }
    [DllImport("ntdll.dll")]
    private static extern int NtSetInformationFile(SafeFileHandle handle, out IoStatusBlock status, byte[] information, uint length, int informationClass);
    [DllImport("ntdll.dll")]
    private static extern uint RtlNtStatusToDosError(int status);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true, ExactSpelling = true)]
    private static extern SafeFileHandle CreateFileW(string name, uint access, uint share, IntPtr security, uint creation, uint flags, IntPtr template);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode, SetLastError = true, ExactSpelling = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool CreateDirectoryW(string path, IntPtr security);
    [DllImport("kernel32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool GetFileInformationByHandle(SafeFileHandle handle, out FileInformation information);
    [DllImport("kernel32.dll", SetLastError = true)]
    [return: MarshalAs(UnmanagedType.Bool)]
    private static extern bool SetFileInformationByHandle(SafeFileHandle handle, int informationClass, byte[] information, uint size);
}
