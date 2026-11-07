param(
    [string]$DeviceSerial,
    [string]$EmulatorSerial = 'emulator-5554',
    [switch]$BridgeMode
)
$ErrorActionPreference = 'Stop'
$adbPath = Join-Path $env:LOCALAPPDATA 'Android/Sdk/platform-tools/adb.exe'
function Invoke-Adb {
    param([string[]]$Arguments)
    $result = & $adbPath @Arguments
    if ($LASTEXITCODE -ne 0) { throw "ADB command failed: $($Arguments -join ' ')" }
    return $result
}
$devices = Invoke-Adb -Arguments @('devices')
if (-not ($devices | Where-Object { $_ -match "^$([regex]::Escape($EmulatorSerial))\s+device$" })) {
    throw 'Start the Pleos emulator first.'
}
if (-not $DeviceSerial) {
    $physical = @($devices | Where-Object { $_ -match '^([^\s]+)\s+device$' -and $_ -notmatch '^emulator-' } | ForEach-Object { ($_ -split '\s+')[0] })
    if ($physical.Count -ne 1) { throw 'Pass -DeviceSerial with the phone/tablet to connect.' }
    $DeviceSerial = $physical[0]
}
Invoke-Adb -Arguments @('-s', $EmulatorSerial, 'forward', 'tcp:9000', 'tcp:9000')
Invoke-Adb -Arguments @('-s', $DeviceSerial, 'reverse', 'tcp:9000', 'tcp:9000')
Invoke-Adb -Arguments @('-s', $EmulatorSerial, 'forward', 'tcp:8088', 'tcp:8088')
$vehicleUser = (Invoke-Adb -Arguments @('-s', $EmulatorSerial, 'shell', 'am', 'get-current-user') | Out-String).Trim()
if ($BridgeMode) {
    # 디버그 APK의 경량 차량 수신 화면. MainActivity와 서버 포트가 겹치지 않게 먼저 종료한다.
    Invoke-Adb -Arguments @('-s', $EmulatorSerial, 'shell', 'am', 'force-stop', '--user', $vehicleUser, 'com.example.hyundai_sun')
    Invoke-Adb -Arguments @('-s', $EmulatorSerial, 'shell', 'am', 'start', '--user', $vehicleUser, '-n', 'com.example.hyundai_sun/.VehicleBridgeActivity')
} else {
    Invoke-Adb -Arguments @('-s', $EmulatorSerial, 'shell', 'am', 'start', '--user', $vehicleUser, '-f', '0x00020000', '-n', 'com.example.hyundai_sun/.MainActivity')
}
Invoke-Adb -Arguments @('-s', $DeviceSerial, 'shell', 'am', 'start', '-f', '0x00020000', '-n', 'com.example.hyundai_sun/.MainActivity')
Write-Output "Connected $DeviceSerial to $EmulatorSerial."
Write-Output 'Vehicle console: http://127.0.0.1:8088/ (Emulation Controls > Seat Occupancy)'
