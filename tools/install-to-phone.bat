@echo off
chcp 65001 >nul
setlocal
set ADB=E:\Android\Sdk\platform-tools\adb.exe
set APK=%~dp0..\app\build\outputs\apk\debug\app-debug.apk

echo ============================================
echo  FB Labeling Machines - install to phone
echo ============================================
echo.

if not exist "%ADB%" (
  echo [X] adb not found: %ADB%
  pause
  exit /b 1
)
if not exist "%APK%" (
  echo [X] APK not found: %APK%
  echo     Build it first: gradle assembleDebug
  pause
  exit /b 1
)

echo [1/3] Waiting for device (enable USB debugging, allow the prompt on phone)...
"%ADB%" wait-for-device
for /f "tokens=2" %%d in ('"%ADB%" shell getprop ro.product.model 2^>nul') do set MODEL=%%d
echo       connected: %MODEL%

echo [2/3] Installing...
"%ADB%" install -r -d "%APK%"
if errorlevel 1 (
  echo [X] Install failed. Check: same signature, enough storage, USB mode = file transfer.
  pause
  exit /b 1
)

echo [3/3] Launching...
"%ADB%" shell am start -n com.febin.header/.MainActivity >nul 2>&1
echo.
echo Done. Check the phone screen.
echo Tip: keep the phone unlocked while testing camera / signature.
pause
