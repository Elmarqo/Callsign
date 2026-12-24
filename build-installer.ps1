# Builds the jar and the Windows installer; the version comes only from <version> in pom.xml.
# Run: pwsh -File build-installer.ps1   (result: target\dist\Callsign-Setup-<version>.exe and a zip of it)
#      pwsh -File build-installer.ps1 -Portable   (for testing: target\dist\Callsign\Callsign.exe, no install)
#      pwsh -File build-installer.ps1 -Version 1.0.2   (release for the updater, pom.xml unchanged: the Windows
#      installer, the jar for the Mac and latest.json in the folder set as update.source in
#      ~\.callsign\config.properties, e.g. in OneDrive; without that setting in dev-updates\)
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

$publish = [bool]$Version # PowerShell names ignore case: the next line overwrites $Version
if ($publish) { # the folder this app reads updates from (same order as Updater.check); checked before the long build
    $updates = "$env:CALLSIGN_UPDATE_SOURCE".Trim()
    $config = Join-Path $HOME '.callsign/config.properties'
    if (-not $updates -and (Test-Path $config)) {
        $line = Get-Content $config -Encoding utf8 | Where-Object { $_ -match '^\s*update\.source\s*[=:]' } | Select-Object -Last 1
        $value = "$line" -replace '^\s*update\.source\s*[=:]\s*', ''
        # Java writes ':' and '\' in this file as '\:' and '\\'
        try { $updates = [regex]::Unescape($value).Trim() }
        catch { throw "update.source in ${config}: write the path with '/' instead of '\': $value" }
    }
    if (-not $updates) {
        $updates = Join-Path $PSScriptRoot 'dev-updates'
        New-Item -ItemType Directory -Force $updates | Out-Null
    } elseif (-not (Test-Path -LiteralPath $updates -PathType Container)) {
        throw "Update folder not found: $updates (update.source in $config or CALLSIGN_UPDATE_SOURCE)"
    }
}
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

if ($publish) { # the same answer as GitHub's releases/latest, read by the app from this folder
    # the same program with the JavaFX of an Apple Silicon Mac; tests have already passed above
    mvn -q package -DskipTests "-Dapp.version=$version" '-Djavafx.platform=mac-aarch64'
    if ($LASTEXITCODE -ne 0) { throw "mvn package for the Mac: exit code $LASTEXITCODE" }
    Move-Item -Force target\callsign.jar "target\dist\Callsign-$version.jar"
    Copy-Item target\jpkg\callsign.jar target\callsign.jar # the Windows jar again

    $files = "Callsign-Setup-$version.exe", "Callsign-$version.jar"
    $assets = foreach ($name in $files) {
        Copy-Item -Force "target\dist\$name" $updates
        @{ name = $name; digest = 'sha256:' + (Get-FileHash "target\dist\$name" -Algorithm SHA256).Hash.ToLower()
           browser_download_url = ([uri](Join-Path $updates $name)).AbsoluteUri } # read only by versions up to 0.9.5
    }
    @{ tag_name = "v$version"; html_url = 'https://github.com/Elmarqo/Callsign/releases'; assets = @($assets) } |
        ConvertTo-Json -Depth 3 | Set-Content -Encoding utf8 (Join-Path $updates 'latest.json')
    # only the newest version stays
    Get-ChildItem $updates -File | Where-Object {
        $_.Name -match '^Callsign-(Setup-)?\d+(\.\d+)*\.(exe|jar)$' -and $_.Name -notin $files } | Remove-Item
    Write-Host "Published ${version} for Windows and Mac: $updates"
}
