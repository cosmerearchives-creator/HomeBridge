$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path $PSScriptRoot -Parent
if ($repoRoot -match '^G:') { throw 'G: is excluded from development.' }
$toolRoot = Join-Path $repoRoot '.tools'
New-Item -ItemType Directory -Path $toolRoot -Force | Out-Null
$sdkVersion = '10.0.405'
$metadata = Invoke-RestMethod 'https://builds.dotnet.microsoft.com/dotnet/release-metadata/10.0/releases.json'
$sdk = $metadata.releases.sdks | Where-Object version -eq $sdkVersion | Select-Object -First 1
if (-not $sdk) { throw "SDK $sdkVersion is missing from official metadata." }
$archive = $sdk.files | Where-Object { $_.rid -eq 'win-x64' -and $_.name -like '*.zip' } | Select-Object -First 1
if (-not $archive -or $archive.url -notlike 'https://builds.dotnet.microsoft.com/*') { throw 'Unexpected SDK metadata.' }
if (-not (Test-Path "$toolRoot\dotnet\sdk\$sdkVersion")) {
    $sdkZip = Join-Path $toolRoot 'dotnet-sdk.zip'
    Invoke-WebRequest $archive.url -OutFile $sdkZip
    if ((Get-FileHash $sdkZip -Algorithm SHA512).Hash -ne $archive.hash) { throw 'SDK checksum mismatch.' }
    Expand-Archive -LiteralPath $sdkZip -DestinationPath "$toolRoot\dotnet" -Force
}
if (-not (Test-Path "$toolRoot\gradle-8.9\bin\gradle.bat")) {
    $gradleZip = Join-Path $toolRoot 'gradle-8.9-bin.zip'
    Invoke-WebRequest 'https://services.gradle.org/distributions/gradle-8.9-bin.zip' -OutFile $gradleZip
    $checksum = (Invoke-RestMethod 'https://services.gradle.org/distributions/gradle-8.9-bin.zip.sha256').Trim()
    if ((Get-FileHash $gradleZip -Algorithm SHA256).Hash -ne $checksum) { throw 'Gradle checksum mismatch.' }
    Expand-Archive -LiteralPath $gradleZip -DestinationPath $toolRoot -Force
}
Write-Output "Ready: .NET SDK $sdkVersion and Gradle 8.9 in $toolRoot"
