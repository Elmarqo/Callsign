# Builds the jar and the Windows installer; the version comes only from <version> in pom.xml.
# Run: pwsh -File build-installer.ps1   (result: target\dist\Callsign-Setup-<version>.exe and a zip of it)
#      pwsh -File build-installer.ps1 -Portable   (for testing: target\dist\Callsign\Callsign.exe, no install)
#      pwsh -File build-installer.ps1 -Version 1.0.2   (test release for the updater, pom.xml unchanged:
#      installer and latest.json in dev-updates\; set update.source=<project>/dev-updates in config.properties)
# Needs WiX Toolset 3.14 (jpackage in JDK 21 does not work with WiX 4+): on PATH, or unpacked binaries
# (wix314-binaries.zip from github.com/wixtoolset/wix3) in %USERPROFILE%\tools\wix314.
param([switch]$Portable, [string]$Version)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

if (Get-Process Callsign -ErrorAction SilentlyContinue) {
    throw 'Callsign is running: close it before building.'
}
if (-not $Portable -and -not (Get-Command candle.exe -ErrorAction SilentlyContinue)) {
    $wix = Join-Path $env:USERPROFILE 'tools\wix314'
    if (-not (Test-Path (Join-Path $wix 'candle.exe'))) { throw "WiX 3.14 not found (PATH or $wix)" }
    $env:PATH = "$wix;$env:PATH" # this build only
}

$testRelease = [bool]$Version # PowerShell names ignore case: the next line overwrites $Version
$version = $Version ? $Version : ([xml](Get-Content pom.xml -Encoding utf8)).project.version

mvn -q clean package "-Dapp.version=$version"
if ($LASTEXITCODE -ne 0) { throw "mvn clean package: exit code $LASTEXITCODE" }

New-Item -ItemType Directory -Force target\jpkg | Out-Null
Copy-Item target\callsign.jar target\jpkg\
# Trimmed Java runtime (~50 MB instead of ~150 MB): modules from `jdeps --print-module-deps` plus those
# loaded only at run time, which jdeps cannot see: jdk.crypto.ec (TLS to OpenSky/GitHub), jdk.localedata
# (language names, month names). Locales limited to the UI languages.
$modules = 'java.base,java.desktop,java.net.http,java.sql,jdk.jfr,jdk.unsupported,jdk.crypto.ec,jdk.localedata'
jlink --add-modules $modules --include-locales=en,cs,de,es,fr,it,pl --compress=zip-6 `
    --strip-debug --no-header-files --no-man-pages --output target/runtime
if ($LASTEXITCODE -ne 0) { throw "jlink: exit code $LASTEXITCODE" }

$common = @('--name', 'Callsign', '--app-version', $version, '--icon', 'callsign.ico',
    '--vendor', 'Marek Sliwinski', '--description', 'Callsign: real departures for online flight planning',
    '--runtime-image', 'target/runtime',
    '--input', 'target/jpkg', '--main-jar', 'callsign.jar', '--main-class', 'callsign.Main', '--dest', 'target/dist')

if ($Portable) { # same program, no installer: run Callsign.exe straight from the folder
    jpackage --type app-image @common
    if ($LASTEXITCODE -ne 0) { throw "jpackage: exit code $LASTEXITCODE" }
    New-Item -ItemType File target\dist\Callsign\app\portable | Out-Null # the updater only links here (Updater.canInstall)
    Write-Host "Built Callsign ${version} (portable): target\dist\Callsign\Callsign.exe"
    return
}

# per-user install (no administrator rights); the fixed upgrade UUID makes a new version replace the old one
# vendor without Polish letters: WiX 3 writes the MSI in codepage 1252, which has no 'Ś' (light error 311)
jpackage --type exe @common --license-file LICENSE.txt `
    --win-per-user-install --win-menu --win-menu-group Callsign --win-shortcut `
    --win-upgrade-uuid 0ee4531d-d31d-482d-956d-5d2e9911ce0b
if ($LASTEXITCODE -ne 0) { throw "jpackage: exit code $LASTEXITCODE" }
# jpackage names it Callsign-<version>.exe; "Setup" says it is the installer
Move-Item -Force "target\dist\Callsign-$version.exe" "target\dist\Callsign-Setup-$version.exe"
# flightsim.to accepts only .zip/.rar uploads: the installer goes inside a zip
Compress-Archive -Force "target\dist\Callsign-Setup-$version.exe" "target\dist\Callsign-$version.zip"

Write-Host "Built Callsign ${version}: target\dist\Callsign-Setup-$version.exe, target\dist\Callsign-$version.zip"

if ($testRelease) { # test release: the same answer as GitHub's releases/latest, read from a local folder
    New-Item -ItemType Directory -Force dev-updates | Out-Null
    $exe = Join-Path $PSScriptRoot "dev-updates\Callsign-Setup-$version.exe"
    Copy-Item -Force "target\dist\Callsign-Setup-$version.exe" $exe
    @{ tag_name = "v$version"; html_url = 'https://github.com/Elmarqo/Callsign/releases'
       assets = @(@{ name = "Callsign-Setup-$version.exe"; browser_download_url = ([uri]$exe).AbsoluteUri }) } |
        ConvertTo-Json -Depth 3 | Set-Content -Encoding utf8 dev-updates\latest.json
    Write-Host "Test release ${version}: dev-updates\latest.json"
}
