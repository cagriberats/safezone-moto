# SafeZone: sunucu log dosyasini konsola aktarir (start_backend.bat kullanir).
# Sunucu konsola degil dosyaya yazar; bu pencere "Sec/Select" moduna girerse sadece BU
# goruntu durur, sunucu calismaya ve isteklere cevap vermeye devam eder.
param([string]$Path, [string]$Flag)
[Console]::OutputEncoding = [Text.Encoding]::UTF8
$fs = [IO.File]::Open($Path, 'OpenOrCreate', 'Read', 'ReadWrite, Delete')
$sr = New-Object IO.StreamReader($fs, [Text.Encoding]::UTF8)
while (Test-Path -LiteralPath $Flag) {
    $line = $sr.ReadLine()
    if ($null -ne $line) { [Console]::Out.WriteLine($line) } else { Start-Sleep -Milliseconds 300 }
}
while ($null -ne ($line = $sr.ReadLine())) { [Console]::Out.WriteLine($line) }
$sr.Close()
