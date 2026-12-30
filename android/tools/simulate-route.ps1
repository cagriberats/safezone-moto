# SafeZone Moto - Emülatörde rota simülasyonu
#
# Çalışan emülatöre saniyede bir sanal GPS konumu gönderir: düz bir hatta, verilen hızda ilerler.
# Her konumla birlikte hız da gönderilir, böylece uygulamadaki Location.speed değeri test edilebilir.
#
# Kullanım (PowerShell):
#   .\tools\simulate-route.ps1                      # 40 km/sa, 30 saniye, İstanbul
#   .\tools\simulate-route.ps1 -SpeedKmh 60 -Seconds 60
#   .\tools\simulate-route.ps1 -SpeedKmh 0          # duran araç
#
# Not: Android Studio'daki Extended Controls > Location > Routes ile de rota oynatılabilir;
# uygulama ikisinde de aynı Fused Location Provider güncellemelerini alır.

param(
    [double]$SpeedKmh = 40,
    [int]$Seconds = 30,
    [double]$StartLat = 41.0082,
    [double]$StartLon = 28.9784,
    # Kuzeydoğu yönü (derece, 0 = kuzey)
    [double]$BearingDeg = 45,
    [string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
)

$ErrorActionPreference = "Stop"
$inv = [System.Globalization.CultureInfo]::InvariantCulture  # Türkçe sistemde ondalık virgül sorununu önler

$speedMps = $SpeedKmh / 3.6
$knots = $SpeedKmh / 1.852          # emülatör "geo fix" hızı knot cinsinden alır
$bearing = $BearingDeg * [Math]::PI / 180
$lat = $StartLat
$lon = $StartLon

Write-Host ("Rota başlıyor: {0} km/sa ({1:N2} m/s), {2} sn" -f $SpeedKmh, $speedMps, $Seconds)
for ($i = 0; $i -lt $Seconds; $i++) {
    $latS = $lat.ToString("F6", $inv)
    $lonS = $lon.ToString("F6", $inv)
    $knS = $knots.ToString("F2", $inv)
    # geo fix <boylam> <enlem> <yükseklik> <uydu> <hız-knot>
    & $Adb emu geo fix $lonS $latS 30 8 $knS | Out-Null
    Write-Host ("[{0,3}] lat={1} lon={2}" -f $i, $latS, $lonS)

    # Bir saniyede alınan yol kadar ilerle
    $dLat = ($speedMps * [Math]::Cos($bearing)) / 111320.0
    $dLon = ($speedMps * [Math]::Sin($bearing)) / (111320.0 * [Math]::Cos($lat * [Math]::PI / 180))
    $lat += $dLat
    $lon += $dLon
    Start-Sleep -Seconds 1
}
# Emülatör son gönderilen konumu (hızıyla birlikte) saniyede bir tekrarlamaya devam eder.
# Rota bitince araç "dursun" diye son konumu 0 hızla gönder; yoksa uygulama eski hızı görmeye devam eder.
& $Adb emu geo fix $lon.ToString("F6", $inv) $lat.ToString("F6", $inv) 30 8 0 | Out-Null
Write-Host "Rota bitti: son konum 0 km/sa ile gönderildi (araç durdu)."
