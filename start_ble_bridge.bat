@echo off
rem SafeZone Moto - ESP32 BLE -> emulator PC koprusu (SADECE GELISTIRME). Bkz. ble_bridge.py
rem Ilk kez: venv\Scripts\python.exe -m pip install -r requirements-bridge.txt
chcp 65001 >nul
set "PYTHONUTF8=1"
cd /d "%~dp0"
if not exist "venv\Scripts\python.exe" (echo [HATA] venv yok. Once: start_backend.bat setup & pause & exit /b 1)
"venv\Scripts\python.exe" -c "import bleak" 2>nul || (echo [Kurulum] bleak kuruluyor... & "venv\Scripts\python.exe" -m pip install --disable-pip-version-check -r requirements-bridge.txt)
"venv\Scripts\python.exe" ble_bridge.py %*
pause
