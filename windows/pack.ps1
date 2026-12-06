# Installs to %LOCALAPPDATA%MeroApp (not Mero, where the library and downloads live, so uninstalling never deletes them).
# Builds the Windows installer into windows/Releases (Setup.exe + update files). Does not publish anything.
# Upload the files in Releases to a GitHub release to ship; the app updates itself from there ("win" channel).
param([string]$Version = "0.1.0")
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
if (-not (Get-Command vpk -ErrorAction SilentlyContinue)) { dotnet tool install -g vpk }
dotnet publish Mero.App -c Release -p:Platform=x64 -p:Version=$Version -r win-x64 --self-contained -o publish
vpk pack --packId MeroApp --packTitle Mero --packVersion $Version --packDir publish --mainExe Mero.exe --runtime win-x64 --channel win --icon Mero.App\Assets\mero.ico --outputDir Releases
