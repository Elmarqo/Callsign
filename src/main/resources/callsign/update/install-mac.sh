#!/bin/bash
# Started by Callsign (callsign.update.Updater.install): waits for the app to exit, puts the new jar into
# Callsign.app and starts it again. The work is done on a copy, so a failure leaves the old app as it was;
# the file "failed" next to the jar then tells the app to show a message (Updater.takeFailure).
# Arguments: process id, path of Callsign.app, new jar, new version.
pid=$1 app=$2 jar=$3 version=$4
failed=$(dirname "$jar")/failed

for _ in $(seq 120); do
    kill -0 "$pid" 2>/dev/null || break
    sleep 0.5
done
if kill -0 "$pid" 2>/dev/null; then
    echo "Callsign ($pid) is still running: not updated"
    touch "$failed"
    exit 1
fi

# next to the app: the same disk, so the swap below is only a rename
stage=$(mktemp -d "$(dirname "$app")/.callsign-update.XXXXXX") || { touch "$failed"; open "$app"; exit 1; }
new=$stage/new.app
plist=$new/Contents/Info.plist

updated=false
# changed files break the signature and macOS then refuses to start the app: sign again (local signature)
if ditto "$app" "$new" &&
    cp "$jar" "$new/Contents/app/callsign.jar" &&
    /usr/libexec/PlistBuddy -c "Set :CFBundleShortVersionString $version" "$plist" &&
    /usr/libexec/PlistBuddy -c "Set :CFBundleVersion $version" "$plist" &&
    codesign --force --deep --sign - "$new" &&
    codesign --verify --deep --strict "$new" &&
    mv "$app" "$stage/old.app"; then
    if mv "$new" "$app"; then
        updated=true
    else
        mv "$stage/old.app" "$app"
    fi
fi
rm -f "$jar"

if $updated; then
    echo "Updated to $version"
else
    touch "$failed"
fi
if [ -d "$app" ]; then
    # also what an update cut off earlier (power failure) has left here
    rm -rf "$(dirname "$app")"/.callsign-update.*
    open "$app"
else # could not be put back: start the old app where it is
    echo "The old app is in $stage/old.app"
    open "$stage/old.app"
fi
