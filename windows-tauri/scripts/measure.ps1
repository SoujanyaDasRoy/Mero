# Mero's weight, measured: CPU seconds per 10 s and memory, for the app and only the web view processes it started, in the
# states the budget names. Run on a release build (npx tauri build --no-bundle), with the exe path as the first argument.
# Never touches the live share site: it runs on a scratch data folder.
param([string]$Exe = "$env:USERPROFILE\.cargo-target\release\mero.exe", [int]$Seconds = 10)
$scratch = Join-Path $env:TEMP 'mero-measure'
Remove-Item "$scratch*" -Recurse -Force -EA SilentlyContinue
$env:MERO_DATA = "$scratch-data"; $env:WEBVIEW2_USER_DATA_FOLDER = "$scratch-web"; $env:MERO_SITE = "http://127.0.0.1:1"
$env:WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS = '--remote-debugging-port=9333'
Add-Type -Name Win -Namespace M -MemberDefinition '[DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int c);'
$app = Start-Process $Exe -PassThru; Start-Sleep 8
function Mine { @($app.Id) + @((Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'" | Where-Object { $_.CommandLine -like "*$scratch-web*" }).ProcessId) }
function Sample($name) {
  $ids = Mine; $a = (Get-Process -Id $ids -EA SilentlyContinue | Measure-Object CPU -Sum).Sum
  Start-Sleep $Seconds
  $ps = Get-Process -Id $ids -EA SilentlyContinue; $b = ($ps | Measure-Object CPU -Sum).Sum
  [pscustomobject]@{ State = $name; 'CPU % of one core' = [math]::Round(($b - $a) / $Seconds * 100, 1); 'Memory MB' = [math]::Round(($ps | Measure-Object WorkingSet64 -Sum).Sum / 1MB); Processes = $ps.Count; 'Web view priority' = (($ps | Where-Object { $_.Id -ne $app.Id } | ForEach-Object { try { $_.PriorityClass } catch { '?' } } | Sort-Object -Unique) -join '/') }
}
$rows = @()
$rows += Sample 'Idle, nothing playing'
node "$PSScriptRoot\play.mjs"; Start-Sleep 40   # long titles slide twice after a song starts; measure after they have rested
$rows += Sample 'Playing, Home visible'
node "$PSScriptRoot\play.mjs" open; Start-Sleep 25
$rows += Sample 'Playing, Now Playing open'
$h = (Get-Process -Id $app.Id).MainWindowHandle
[M.Win]::ShowWindow($h, 6) | Out-Null; Start-Sleep 26   # minimized, long enough for the web view to be suspended
$rows += Sample 'Playing, window minimized'
[M.Win]::ShowWindow($h, 9) | Out-Null
$rows | Format-Table -AutoSize
Stop-Process -Id (Mine) -Force -EA SilentlyContinue
