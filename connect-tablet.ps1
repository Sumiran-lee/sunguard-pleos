# 에뮬레이터 <-> 태블릿 터널 설정 (둘 다 adb에 연결된 상태에서 실행)
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$devices = & $adb devices | Select-String '\sdevice$' | ForEach-Object { $_.ToString().Split()[0] }
$emulator = $devices | Where-Object { $_ -like 'emulator-*' } | Select-Object -First 1
$tablet = $devices | Where-Object { $_ -notlike 'emulator-*' } | Select-Object -First 1
if (-not $emulator -or -not $tablet) { Write-Error "에뮬레이터 또는 태블릿이 adb에 연결되어 있지 않습니다."; exit 1 }
& $adb -s $emulator forward tcp:9000 tcp:9000
& $adb -s $tablet reverse tcp:9000 tcp:9000
& $adb -s $emulator forward tcp:8088 tcp:8088 # Virtual Console: PC 브라우저에서 http://127.0.0.1:8088/
Write-Host "연결 완료: 태블릿($tablet) localhost:9000 -> PC -> 에뮬레이터($emulator)"
