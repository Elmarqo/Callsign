# Started by Callsign (callsign.update.Updater.install): waits for the app to exit, installs the new version
# with only a progress bar and starts it again.
param([int]$AppPid, [string]$Installer, [string]$App)
Wait-Process -Id $AppPid -Timeout 60 -ErrorAction SilentlyContinue
# the jpackage installer passes its arguments on to msiexec: /passive = progress bar, no questions
Start-Process -FilePath $Installer -ArgumentList '/passive' -Wait
if (Test-Path $App) { Start-Process -FilePath $App }
Remove-Item $Installer -ErrorAction SilentlyContinue
