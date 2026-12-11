param([switch]$SkipInterop)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\Use-LocalTools.ps1"
Push-Location $repoRoot
try {
    & "$env:DOTNET_ROOT\dotnet.exe" build HomeBridge.slnx -c Release
    if ($LASTEXITCODE -ne 0) { throw 'Windows build failed.' }
    & "$env:DOTNET_ROOT\dotnet.exe" test tests\HomeBridge.Tests\HomeBridge.Tests.csproj -c Release --no-build --logger 'trx;LogFileName=stage1.trx' --results-directory .reports
    if ($LASTEXITCODE -ne 0) { throw 'Windows tests failed.' }
    & "$toolRoot\gradle-8.9\bin\gradle.bat" --no-daemon -p android :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:writeInteropClasspath
    if ($LASTEXITCODE -ne 0) { throw 'Android build, tests or lint failed.' }
    if (-not $SkipInterop) {
        & "$env:DOTNET_ROOT\dotnet.exe" run --project tests\HomeBridge.Interop\HomeBridge.Interop.csproj -c Release -- "$env:JAVA_HOME\bin\java.exe" "$repoRoot\.reports\interop-classpath.txt"
        if ($LASTEXITCODE -ne 0) { throw 'Java/.NET interoperability failed.' }
    }
} finally { Pop-Location }
