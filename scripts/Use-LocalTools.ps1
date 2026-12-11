param([string]$AndroidSdk = $env:ANDROID_HOME, [string]$JavaHome = $env:JAVA_HOME)
$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path $PSScriptRoot -Parent
$toolRoot = Join-Path $repoRoot '.tools'
if (-not $AndroidSdk) { $AndroidSdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not $JavaHome) { throw 'Set JAVA_HOME to an installed JDK 17 on reliable storage.' }
foreach ($path in @($repoRoot, $AndroidSdk, $JavaHome)) {
    if (-not [IO.Path]::IsPathFullyQualified($path) -or $path -match '^G:') { throw 'Use absolute paths on reliable storage; G: is excluded.' }
    $item = Get-Item -LiteralPath $path
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Use a physical directory instead of a filesystem link: $path" }
}
if (-not (Test-Path "$toolRoot\dotnet\dotnet.exe") -or -not (Test-Path "$toolRoot\gradle-8.9\bin\gradle.bat")) {
    throw 'Run scripts/Setup-LocalTools.ps1 first.'
}
$env:PATH = "$toolRoot\dotnet;$toolRoot\gradle-8.9\bin;" + ((($env:PATH -split ';') | Where-Object { $_ -notmatch '^\s*G:' }) -join ';')
$env:DOTNET_ROOT = "$toolRoot\dotnet"
$env:DOTNET_CLI_HOME = "$toolRoot\dotnet-home"
$env:DOTNET_CLI_TELEMETRY_OPTOUT = '1'
$env:DOTNET_SKIP_FIRST_TIME_EXPERIENCE = '1'
$env:NUGET_PACKAGES = "$toolRoot\nuget"
$env:GRADLE_USER_HOME = "$toolRoot\gradle-home"
$env:JAVA_HOME = $JavaHome
$env:ANDROID_HOME = $AndroidSdk
$env:ANDROID_SDK_ROOT = $AndroidSdk
$env:TEMP = "$toolRoot\temp"
$env:TMP = $env:TEMP
New-Item -ItemType Directory -Path $env:TEMP,"$repoRoot\.reports" -Force | Out-Null
