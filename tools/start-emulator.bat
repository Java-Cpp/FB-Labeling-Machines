@echo off
chcp 65001 >nul
title FB Labeling Machines - Emulator
cd /d "%~dp0.."

set ADB=E:\Android\Sdk\platform-tools\adb.exe
set EMU=E:\Android\Sdk\emulator\emulator.exe
set APK=app\build\outputs\apk\debug\app-debug.apk

echo ============================================
echo   FB Labeling Machines - Emulator launcher
echo ============================================
echo.

"%ADB%" devices | find "emulator-" >nul
if %errorlevel% equ 0 (
  echo [i] Emulator already running, skip boot.
  goto INSTALL
)

echo [1/3] Starting emulator, please wait 30-90 seconds...
start "" "%EMU%" -avd HeaderTest -no-audio -no-boot-anim -gpu swiftshader_indirect
echo      Window opened. Waiting for Android to finish booting...

set /a N=0
:WAIT
set /a N+=1
>nul timeout /t 3
"%ADB%" shell getprop sys.boot_completed 2>nul | find "1" >nul
if %errorlevel% equ 0 goto INSTALL
if %N% geq 60 (
  echo [X] Boot timeout. Run this file again, or check the emulator window.
  pause
  exit /b 1
)
goto WAIT

:INSTALL
echo [2/3] Android is ready. Installing app...
"%ADB%" install -r -d "%APK%"
echo.
echo [3/3] Launching FB Labeling Machines...
"%ADB%" shell am start -n com.febin.header/.MainActivity >nul
echo.
echo ============================================
echo   DONE. The emulator window is now on screen.
echo   Keep this black window OPEN while testing.
echo   Close it when you finish.
echo ============================================
pause
