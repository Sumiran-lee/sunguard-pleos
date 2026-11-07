# 에뮬레이터 내비의 현재 위치를 바꾼다.
# 내비 앱은 GPS 원본 문장(NMEA)으로 위치를 읽는데, `adb emu geo fix`가 만드는 문장은 체크섬이 틀려 무시된다.
# 그래서 체크섬을 맞춘 $GPRMC / $GPGGA 문장을 직접 보낸다.
#
# 사용: .\tools\set-navi-location.ps1 -Latitude 37.5155 -Longitude 127.0850
#       (잠실 = 올림픽대로 출발점, 강릉 = 37.7520 128.8760)
param(
    [Parameter(Mandatory)] [double] $Latitude,
    [Parameter(Mandatory)] [double] $Longitude,
    [string] $Serial = "emulator-5554",
    [int] $Repeat = 5
)

function Format-Coordinate([double] $value, [int] $degreeDigits) {
    $abs = [math]::Abs($value)
    $degrees = [math]::Floor($abs)
    $minutes = ($abs - $degrees) * 60
    return ("{0:D$degreeDigits}{1:00.0000}" -f [int]$degrees, $minutes).Replace(',', '.')
}

function Add-Checksum([string] $body) {
    $sum = 0
    foreach ($c in $body.ToCharArray()) { $sum = $sum -bxor [int]$c }
    return ('${0}*{1:X2}' -f $body, $sum)
}

$lat = Format-Coordinate $Latitude 2
$lon = Format-Coordinate $Longitude 3
$ns = if ($Latitude -ge 0) { "N" } else { "S" }
$ew = if ($Longitude -ge 0) { "E" } else { "W" }

for ($i = 0; $i -lt $Repeat; $i++) {
    $now = [DateTime]::UtcNow
    $time = $now.ToString("HHmmss.00")
    $date = $now.ToString("ddMMyy")
    $rmc = Add-Checksum "GPRMC,$time,A,$lat,$ns,$lon,$ew,0.0,0.0,$date,,,A"
    $gga = Add-Checksum "GPGGA,$time,$lat,$ns,$lon,$ew,1,08,1.0,0.0,M,0.0,M,,"
    adb -s $Serial emu geo nmea $rmc | Out-Null
    adb -s $Serial emu geo nmea $gga | Out-Null
    Start-Sleep -Seconds 1
}
Write-Output "sent $Repeat fixes: $rmc"
