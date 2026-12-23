@echo off
rem ============================================================================
rem  SafeZone Moto - FastAPI backend baslatici (GELISTIRME ORTAMI)
rem
rem  Kullanim (bu dosyaya cift tikla ya da terminalde calistir):
rem    start_backend.bat          Sunucuyu baslatir, beklenmedik kapanirsa yeniden baslatir.
rem    start_backend.bat setup    venv'i olusturur / requirements-lock.txt paketlerini kurar.
rem
rem  - Her zaman bu dosyanin bulundugu klasorde ve proje venv'i ile calisir.
rem  - --reload KULLANILMAZ (Windows'ta yeniden yukleme sureci takiliyor/coker, bkz. rapor).
rem  - 0.0.0.0'a baglanir: emulator (10.0.2.2) ve ayni Wi-Fi'daki telefon erisebilir.
rem  - Durdurmak icin: Ctrl+C (sonra "Terminate batch job" sorusuna Y).
rem ============================================================================
setlocal EnableExtensions EnableDelayedExpansion
chcp 65001 >nul
set "PYTHONUTF8=1"
set "PYTHONIOENCODING=utf-8"
rem Log dosyaya yazildigi icin tamponlama kapali: satirlar aninda gorunsun.
set "PYTHONUNBUFFERED=1"


cd /d "%~dp0"
set "PROJECT_DIR=%~dp0"
set "VENV_PY=%PROJECT_DIR%venv\Scripts\python.exe"
if not defined SAFEZONE_PORT set "SAFEZONE_PORT=8000"
set "MAX_QUICK_CRASHES=5"
set "QUICK_CRASH_SECONDS=30"
set "RESTART_DELAY=5"
set "LOG_DIR=%PROJECT_DIR%logs"
set "LOG_FILE=%LOG_DIR%\server.log"
set "TAIL_FLAG=%LOG_DIR%\tail.running"

if /i "%~1"=="setup" goto :setup

rem ---- 1) venv ve paketler -----------------------------------------------------
if not exist "%VENV_PY%" (
    echo [HATA] Sanal ortam bulunamadi: %PROJECT_DIR%venv
    echo        Once kurulum yap:  start_backend.bat setup
    goto :fail
)
"%VENV_PY%" -c "import fastapi, uvicorn, xgboost, sklearn, pandas, numpy, joblib" 2>nul
if errorlevel 1 (
    echo [HATA] venv icinde gerekli paketler eksik.
    echo        Kurmak icin:  start_backend.bat setup
    goto :fail
)

rem ---- 2) port bos mu? -----------------------------------------------------------
netstat -ano | findstr /r /c:":%SAFEZONE_PORT% .*LISTENING" >nul
if not errorlevel 1 (
    echo [HATA] %SAFEZONE_PORT% portu zaten kullaniliyor. Muhtemelen sunucu baska bir pencerede calisiyor.
    echo        Kontrol: http://127.0.0.1:%SAFEZONE_PORT%/health
    netstat -ano | findstr /r /c:":%SAFEZONE_PORT% .*LISTENING"
    goto :fail
)

rem ---- 3) adres bilgisi ------------------------------------------------------------
set "LAN_IP="
for /f "usebackq delims=" %%i in (`powershell -NoProfile -Command "(Get-NetIPConfiguration | Where-Object { $_.IPv4DefaultGateway -ne $null -and $_.NetAdapter.Status -eq 'Up' } | Select-Object -First 1).IPv4Address.IPAddress" 2^>nul`) do set "LAN_IP=%%i"
if not defined LAN_IP set "LAN_IP=(bulunamadi - ipconfig ile bak)"

echo.
echo ==================================================================
echo   SafeZone Moto API  (gelistirme sunucusu)
echo ------------------------------------------------------------------
echo   Klasor     : %PROJECT_DIR%
echo   Python     : %VENV_PY%
if defined SAFEZONE_DB_PATH (echo   Veritabani : %SAFEZONE_DB_PATH%) else (echo   Veritabani : %PROJECT_DIR%safezone.db)
echo   Bu bilgisayar    : http://127.0.0.1:%SAFEZONE_PORT%/health
echo   Android emulator : http://10.0.2.2:%SAFEZONE_PORT%/
echo   Fiziksel telefon : http://%LAN_IP%:%SAFEZONE_PORT%/   (ayni Wi-Fi)
echo   API dokumani     : http://127.0.0.1:%SAFEZONE_PORT%/docs
echo   Log dosyasi      : %LOG_FILE%
echo   Durdurmak        : Ctrl+C
echo ==================================================================
echo.

rem ---- 4) calistir + beklenmedik kapanista yeniden baslat ----------------------
rem Sunucu ciktisi KONSOLA DEGIL DOSYAYA gider. Sebep: Windows konsolunda pencereye tiklaninca
rem "Sec/Select" modu acilir ve konsola yazmaya calisan program Escye basilana kadar DONAR.
rem Eskiden donan sey sunucunun kendisiydi (port acik, cevap yok). Artik sadece asagidaki
rem goruntuleyici durur; sunucu calismaya devam eder.
if not exist "%LOG_DIR%" mkdir "%LOG_DIR%"
if exist "%LOG_FILE%" move /y "%LOG_FILE%" "%LOG_DIR%\server.prev.log" >nul
type nul > "%LOG_FILE%"
type nul > "%TAIL_FLAG%"
start "" /b powershell -NoProfile -ExecutionPolicy Bypass -File "%PROJECT_DIR%scripts\tail_log.ps1" -Path "%LOG_FILE%" -Flag "%TAIL_FLAG%"

set /a QUICK_CRASHES=0
set /a RUN_NO=0

:run
set /a RUN_NO+=1
call :now START_TS
echo [SafeZone] Sunucu baslatiliyor (calisma #!RUN_NO!) ...
rem Arka planda /health'i bekleyip "HAZIR" yazan kucuk kontrol (en fazla 60 sn).
start "" /b powershell -NoProfile -Command "$u='http://127.0.0.1:%SAFEZONE_PORT%/health'; for($i=0;$i -lt 60;$i++){ try { $r=Invoke-RestMethod -Uri $u -TimeoutSec 2; Write-Host ('[SafeZone] HAZIR: /health -> status=' + $r.status + ', model_loaded=' + $r.model_loaded + ', database=' + $r.database + ', bolge=' + $r.region) -ForegroundColor Green; exit } catch { Start-Sleep -Seconds 1 } }; Write-Host '[SafeZone] UYARI: 60 sn icinde /health yanit vermedi.' -ForegroundColor Yellow"

"%VENV_PY%" -m uvicorn api:app --app-dir "%PROJECT_DIR%." --host 0.0.0.0 --port %SAFEZONE_PORT% --timeout-keep-alive 30 --log-level info --no-use-colors >> "%LOG_FILE%" 2>&1
set "EXIT_CODE=!errorlevel!"
call :now END_TS
set /a UPTIME=END_TS-START_TS

if "!EXIT_CODE!"=="0" (
    echo [SafeZone] Sunucu normal sekilde durduruldu.
    goto :end
)

echo.
echo [SafeZone] Sunucu beklenmedik sekilde kapandi ^(cikis kodu !EXIT_CODE!, !UPTIME! sn calisti^).
if !UPTIME! LSS %QUICK_CRASH_SECONDS% (set /a QUICK_CRASHES+=1) else (set /a QUICK_CRASHES=1)
if !QUICK_CRASHES! GEQ %MAX_QUICK_CRASHES% (
    echo [HATA] Art arda !QUICK_CRASHES! kez hemen kapandi. Hata mesaji yukarida ve %LOG_FILE% icinde; yeniden baslatma durduruldu.
    goto :fail
)
echo [SafeZone] %RESTART_DELAY% sn sonra yeniden baslatilacak ^(Ctrl+C ile iptal^) ...
timeout /t %RESTART_DELAY% /nobreak >nul
goto :run

rem ---- kurulum ------------------------------------------------------------------
:setup
if not exist "%VENV_PY%" (
    echo [Kurulum] venv olusturuluyor ...
    py -3.11 -m venv "%PROJECT_DIR%venv" 2>nul || python -m venv "%PROJECT_DIR%venv"
    if errorlevel 1 goto :fail
)
echo [Kurulum] requirements-lock.txt paketleri venv'e kuruluyor ...
"%VENV_PY%" -m pip install --disable-pip-version-check -r "%PROJECT_DIR%requirements-lock.txt"
if errorlevel 1 goto :fail
echo [Kurulum] Tamam. Simdi:  start_backend.bat
goto :end

:now
for /f %%t in ('powershell -NoProfile -Command "[DateTimeOffset]::UtcNow.ToUnixTimeSeconds()"') do set /a %1=%%t
exit /b 0

:fail
echo.
pause
endlocal
exit /b 1

:end
endlocal
exit /b 0
