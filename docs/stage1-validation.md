# Stage 1 — local builds, protocol compatibility and filesystem containment

Validated December 11, 2026 on Stormfather, from `F:\Homebridge`, based on `main` commit `eef8672fdec29d132efd1c6a561510d7c23b65ce`. At the time of local validation, changes were uncommitted and publication was deferred. No installer execution, firewall changes or changes to personal HomeBridge trust/settings were performed during local validation. The completed Stage 1 changes were subsequently approved for publication; Stage 2 remains deferred.

## Build tools

- .NET SDK **10.0.405** and Gradle **8.9** are installed under `.tools/`. Downloads were checked against the official SHA-512 (.NET) and SHA-256 (Gradle) metadata before extraction.
- JDK **17.0.21** and Android SDK **35** / build tools **35.0.0** are on C:.
- NuGet, Gradle, .NET CLI state and test temporary files use `.tools/`; logs use `.reports/`. These directories and private-key formats are Git-ignored.
- Local scripts exclude G: from PATH and reject G: as a configured tools/project location. No G: development/build/dependency/storage paths were used.
- Existing automatic updater, installer packaging, release versioning and separate Windows/APK publication are retained. Android's workflow path filter also covers the new shared protocol fixtures.

## Automated results

| Check | Result | Local evidence |
| --- | --- | --- |
| Unchanged Windows baseline | Build clean; 42 tests passed | `.reports/baseline-windows-build.log`, `.reports/baseline.trx` |
| Unchanged Android baseline | Tests and APK build passed | `.reports/baseline-android.log` |
| Final Windows solution | Build succeeded; 0 warnings, 0 errors | `.reports/final-windows-build.log` |
| Final Windows tests | **66 passed, 0 failed, 0 skipped** | `.reports/stage1.trx`, `.reports/final-windows-tests.log` |
| Final Android tests | **7 passed, 0 failed, 0 skipped** | `android/app/build/test-results/testDebugUnitTest/` |
| Android APK | Debug APK built successfully | `android/app/build/outputs/apk/debug/app-debug.apk` |
| Android lint | **0 errors, 17 warnings** | `android/app/build/reports/lint-results-debug.html` |
| Live Java/.NET interoperability | Passed | `.reports/interop.log` |

The lint warnings concern target/API/tool versions, the certificate-pinning trust manager, backup configuration, missing application icon and text localization. A non-fatal Android SDK metadata-version warning is also emitted. No warnings were suppressed to obtain a pass.

## Filesystem changes

`ContainedPath` holds non-following directory handles from the drive root through the operation's parent directory. Handles include directory-list access and deny write/delete sharing, preventing ancestor renames and write handles used to replace reparse points while the operation is active. Each new directory is created only after its parent is pinned. Reads inspect the opened file handle and reject reparse points, directories and multiply linked files.

Uploads/downloads use exclusive staging-file handles. Commit performs a non-replacing, same-directory rename of the still-open file; failed/cancelled transfers delete that exact file by handle. A synchronous staging disk handle ensures the native commit has completed before its status buffer is released. Streaming remains bounded to 64 KiB buffers. Local destination names reject alternate data streams and reserved names as well as traversal.

Coverage includes invalid paths with valid prefixes, junctions at/above/below a share, a share replaced after authorization, authenticated requests through junctions, hard links, blocked ancestor renames, blocked reparse-write handles, preserved filesystem ACL denial, staging replacement attempts, destinations appearing during transfer, alternate data streams, cancellation, revocation and cleanup. Existing updater, pairing and transfer tests still pass.

Implementation references: [CreateFile flags and sharing](https://learn.microsoft.com/en-us/windows/win32/api/fileapi/nf-fileapi-createfilew), [native file information operations](https://learn.microsoft.com/en-us/windows-hardware/drivers/ddi/ntifs/nf-ntifs-ntsetinformationfile). No filesystem bypass privileges are enabled.

## Android–Windows protocol coverage

Both test suites consume `tests/protocol/homebridge-v1.json`: independently generated pairing commitments/comparison code, big-endian framing, exact field names, Unicode, GUIDs and 64-bit sizes. Malformed lengths, truncated/oversized frames and malformed Android pairing nonces are tested.

The live harness runs the actual Android `PairedDrive` client on a Java 17 JVM against the actual .NET `NetworkAgent` on Stormfather's private IPv4 interface. A package-local key-manager seam supplies a temporary software identity; the app's normal constructor continues using AndroidKeyStore. No trust-all TLS callback or LAN-address bypass was introduced.

It verifies mutual TLS, initially untrusted access refusal, matching pairing codes, share browsing, Unicode filenames, byte-for-byte transfers in both directions across multiple buffers, empty files, duplicate refusal, read-only client refusal, traversal refusal, retained server trust across new client instances, certificate mismatch and server-side revocation. Windows independently checks uploaded bytes, untouched read-only storage and staging cleanup. Temporary test identities are stored in ACL-protected test directories and removed at completion.

## Repeat locally

From a PowerShell session with JAVA_HOME pointing to JDK 17 and ANDROID_HOME pointing to the Android SDK on reliable storage:

```powershell
cd F:\Homebridge
.\scripts\Setup-LocalTools.ps1
.\scripts\Test-Local.ps1
```

The interop test requires a private IPv4 interface and free TCP/UDP port 45871; close the normal HomeBridge app first if it owns that port. `-SkipInterop` explicitly omits only that live harness. Build commands do not publish releases or install applications.

## Limits and device testing

ADB reported **no connected physical Android device or emulator**. These results do not establish AndroidKeyStore provider behavior, SAF picker behavior, Activity/background lifecycle, Wi-Fi discovery, firewall traversal between separate devices or physical-device transfer performance. No GUI or installer smoke test was run in this stage.

Directory pinning deliberately fails closed when required access/sharing rights are unavailable and can temporarily prevent local directory renames during transfers. Multiply linked source files are intentionally refused. Administrator/kernel-level interference is outside these protections. Existing 10 GiB limits, missing resume/content hashes/queues and unfinished explorer operations remain later-stage work; the multi-buffer interop test is not a multi-gigabyte stress test.
