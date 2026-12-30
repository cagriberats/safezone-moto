# SafeZone Moto - Emulatorde gercek yollar uzerinde surus simulasyonu
#
# Sunucudan (POST /route) rota alir ve emulatore saniyede bir sanal GPS konumu gondererek o yolda ilerler.
#
# Kullanim (PowerShell):
#   .\tools\drive-route.ps1 -ToLat 40.7630 -ToLon 29.8990                  # en guvenli rotayi sur
#   .\tools\drive-route.ps1 -ToLat 40.7630 -ToLon 29.8990 -Kind fastest    # en hizli rotayi sur
#   .\tools\drive-route.ps1 -OnlyStart                                     # sadece baslangic noktasina git
#
# Yeniden hesaplamayi denemek icin: uygulamada "En guvenli" rotayi baslat, burada -Kind fastest sur.

param(
    [double]$FromLat = 40.7654,
    [double]$FromLon = 29.9408,
    [double]$ToLat = 40.7630,
    [double]$ToLon = 29.8990,
    [ValidateSet("safest", "fastest")][string]$Kind = "safest",
    [double]$SpeedKmh = 50,
    [int]$MaxSeconds = 3600,
    [switch]$OnlyStart,
    [string]$Server = "http://127.0.0.1:8000",
    [string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
)

$ErrorActionPreference = "Stop"
$inv = [System.Globalization.CultureInfo]::InvariantCulture

function Send-Fix([double]$lat, [double]$lon, [double]$kmh) {
    # geo fix <boylam> <enlem> <yukseklik> <uydu> <hiz-knot>
    & $Adb emu geo fix $lon.ToString("F6", $inv) $lat.ToString("F6", $inv) 30 8 ($kmh / 1.852).ToString("F2", $inv) | Out-Null
}

if ($OnlyStart) {
    Send-Fix $FromLat $FromLon 0
    Write-Host "Konum baslangica alindi."
    return
}

$body = @{
    origin      = @{ latitude = $FromLat; longitude = $FromLon }
    destination = @{ latitude = $ToLat; longitude = $ToLon }
} | ConvertTo-Json
$route = (Invoke-RestMethod -Method Post -Uri "$Server/route" -ContentType "application/json" -Body $body).$Kind
Write-Host ("{0}: {1:N1} km, {2} cukur" -f $Kind, ($route.distance_m / 1000), $route.hazard_count)

$step = $SpeedKmh / 3.6
$points = $route.geometry
$i = 0
$lat = [double]$points[0][0]; $lon = [double]$points[0][1]
for ($second = 0; $second -lt $MaxSeconds -and $i -lt $points.Count - 1; $second++) {
    $tick = [System.Diagnostics.Stopwatch]::StartNew()
    Send-Fix $lat $lon $SpeedKmh
    # Rota cizgisi uzerinde bir saniyelik yol kadar ilerle.
    $left = $step
    while ($left -gt 0 -and $i -lt $points.Count - 1) {
        $kx = 111320.0 * [Math]::Cos($lat * [Math]::PI / 180)
        $dx = ([double]$points[$i + 1][1] - $lon) * $kx
        $dy = ([double]$points[$i + 1][0] - $lat) * 111320.0
        $d = [Math]::Sqrt($dx * $dx + $dy * $dy)
        if ($d -le $left) {
            $i++; $left -= $d
            $lat = [double]$points[$i][0]; $lon = [double]$points[$i][1]
        } else {
            $lat += ($dy / 111320.0) * $left / $d
            $lon += ($dx / $kx) * $left / $d
            $left = 0
        }
    }
    $wait = 1000 - $tick.ElapsedMilliseconds
    if ($wait -gt 0) { Start-Sleep -Milliseconds $wait }
}
Send-Fix $lat $lon 0
Write-Host "Surus bitti (arac durdu)."
