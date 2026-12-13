# Builds the jar and the Windows installer; the version comes only from <version> in pom.xml.
# Run: pwsh -File build-installer.ps1   (result: target\dist\Callsign-Setup-<version>.exe and a zip of it)
#      pwsh -File build-installer.ps1 -Portable   (for testing: target\dist\Callsign\Callsign.exe, no install)
# Needs WiX Toolset 3.14 (jpackage in JDK 21 does not work with WiX 4+): on PATH, or unpacked binaries
# (wix314-binaries.zip from github.com/wixtoolset/wix3) in %USERPROFILE%\tools\wix314.
param([switch]$Portable)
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

$version = ([xml](Get-Content pom.xml -Encoding utf8)).project.version

mvn -q clean package
if ($LASTEXITCODE -ne 0) { throw "mvn clean package: exit code $LASTEXITCODE" }

New-Item -ItemType Directory -Force target\jpkg | Out-Null
Copy-Item target\callsign.jar target\jpkg\
$common = @('--name', 'Callsign', '--app-version', $version, '--icon', 'callsign.ico',
    '--vendor', 'Marek Sliwinski', '--description', 'Callsign: real departures for online flight planning',
    '--input', 'target/jpkg', '--main-jar', 'callsign.jar', '--main-class', 'callsign.Main', '--dest', 'target/dist')

if ($Portable) { # same program, no installer: run Callsign.exe straight from the folder
    jpackage --type app-image @common
    if ($LASTEXITCODE -ne 0) { throw "jpackage: exit code $LASTEXITCODE" }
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
