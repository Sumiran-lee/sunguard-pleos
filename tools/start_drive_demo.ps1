param([string]$DeviceSerial)
$ErrorActionPreference = 'Stop'
# 수신 앱을 새로 열 때는 P·정차 상태로 준비한다.
$adbPath = Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
& $adbPath -s emulator-5554 forward tcp:8088 tcp:8088
Invoke-RestMethod 'http://127.0.0.1:8088/browser/session?client=drive-setup' -Method Post | Out-Null
Invoke-RestMethod 'http://127.0.0.1:8088/vehicle/controls?speed=0&accelerator=0&brake=0' -Method Put | Out-Null
Invoke-RestMethod 'http://127.0.0.1:8088/vehicle/gear?gear=Park' -Method Put | Out-Null
& (Join-Path $PSScriptRoot 'connect_vehicle.ps1') -DeviceSerial $DeviceSerial -BridgeMode
$pythonPath = Join-Path $env:USERPROFILE '.cache/codex-runtimes/codex-primary-runtime/dependencies/python/python.exe'
if (-not (Test-Path -LiteralPath $pythonPath)) { $pythonPath = 'python' }
Write-Output 'Speed input: http://127.0.0.1:8766/'
Write-Output 'Keep this terminal running. Press Ctrl+C to stop.'
& $pythonPath (Join-Path $PSScriptRoot 'drive_console.py')
