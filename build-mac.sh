#!/bin/bash
# Builds the jar and the macOS disk image; the version comes only from <version> in pom.xml.
# Run: ./build-mac.sh              (result: target/dist/Callsign-Setup-<version>.dmg and a zip of it)
#      ./build-mac.sh --portable   (for testing: target/dist/Callsign.app, no disk image)
# Builds for the architecture of this Mac only (arm64 on Apple Silicon). Not signed or notarized.
set -euo pipefail
cd "$(dirname "$0")"

portable=false
case "${1:-}" in
    -p|--portable) portable=true ;;
    '') ;;
    *) echo "Usage: $0 [-p|--portable]" >&2; exit 2 ;;
esac

if pgrep -xq Callsign; then
    echo 'Callsign is running: close it before building.' >&2
    exit 1
fi

version=$(mvn -q help:evaluate -Dexpression=project.version -DforceStdout)

mvn -q clean package

mkdir -p target/jpkg
cp target/callsign.jar target/jpkg/
# Trimmed Java runtime, same modules and locales as build-installer.ps1 (reasons there).
modules='java.base,java.desktop,java.net.http,java.sql,jdk.jfr,jdk.unsupported,jdk.crypto.ec,jdk.localedata'
jlink --add-modules "$modules" --include-locales=en,cs,de,es,fr,it,pl --compress=zip-6 \
    --strip-debug --no-header-files --no-man-pages --output target/runtime

# macOS jpackage refuses versions starting with 0: package as 1.0.0, then write the real number below
package_version=$version
case "$version" in 0.*) package_version=1.0.0 ;; esac

common=(--name Callsign --app-version "$package_version" --icon callsign.icns
    --vendor 'Marek Sliwinski' --description 'Callsign: real departures for online flight planning'
    --runtime-image target/runtime
    --input target/jpkg --main-jar callsign.jar --main-class callsign.Main --dest target/dist
    --mac-package-identifier io.github.elmarqo.callsign --mac-package-name Callsign)

jpackage --type app-image "${common[@]}"
app=target/dist/Callsign.app
if [ "$package_version" != "$version" ]; then # changing Info.plist breaks the signature: sign again
    for key in CFBundleShortVersionString CFBundleVersion; do
        /usr/libexec/PlistBuddy -c "Set :$key $version" "$app/Contents/Info.plist"
    done
    codesign --force --deep --sign - "$app"
fi

if $portable; then # same program, no disk image: open Callsign.app straight from the folder
    echo "Built Callsign ${version} (portable): target/dist/Callsign.app"
    exit 0
fi

jpackage --type dmg --name Callsign --app-version "$package_version" --app-image "$app" \
    --license-file LICENSE.txt --dest target/dist
# jpackage names it Callsign-<version>.dmg; "Setup" matches the Windows installer
mv -f "target/dist/Callsign-$package_version.dmg" "target/dist/Callsign-Setup-$version.dmg"
# flightsim.to accepts only .zip/.rar uploads: the disk image goes inside a zip
rm -f "target/dist/Callsign-Mac-$version.zip"
(cd target/dist && zip -q "Callsign-Mac-$version.zip" "Callsign-Setup-$version.dmg")

echo "Built Callsign ${version}: target/dist/Callsign-Setup-$version.dmg, target/dist/Callsign-Mac-$version.zip"
