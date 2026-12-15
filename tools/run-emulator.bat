@echo off
REM =====================================================================
REM  HeaderRegistry - one click Android emulator on Windows 11
REM  Run this file ONCE as Administrator (right click -> Run as admin).
REM  It installs the AEHD accelerator, boots the AVD, installs the APK
REM  and saves a screenshot next to this file.
REM =====================================================================
setlocal EnableExtensions

net session >nul 2>&1
if errorlevel 1 (
  echo Requesting administrator privileges...
  echo Set UAC = CreateObject^("Shell.Application"^) > "%temp%\hr_getadmin.vbs"
  echo UAC.ShellExecute "cmd.exe", "/c ""%~s0""", "", "runas", 1 >> "%temp%\hr_getadmin.vbs"
  CScript "%temp%\hr_getadmin.vbs"
  del "%temp%\hr_getadmin.vbs" >nul 2>&1
  exit /b
)

set "SDK=E:\Android\Sdk"
set "DRV=%SDK%\extras\google\Android_Emulator_Hypervisor_Driver"
set "EMU=%SDK%\emulator\emulator.exe"
set "ADB=%SDK%\platform-tools\adb.exe"
set "APK=E:\WorkBuddy\projects\header-registry-android\app\build\outputs\apk\debug\app-debug.apk"
set "SHOT=E:\WorkBuddy\projects\header-registry-android\tools\emulator-screen.png"

echo [1/6] Installing Android Emulator hypervisor driver (AEHD) ...
pushd "%DRV%"
sc query aehd >nul 2>&1
if errorlevel 1 (
  RUNDLL32.EXE SETUPAPI.DLL,InstallHinfSection DefaultInstall 132 .\aehd.Inf
)
sc start aehd >nul 2>&1
popd

echo [2/6] Checking hardware acceleration ...
"%EMU%" -accel-check
if errorlevel 1 (
  echo.
  echo Acceleration is still unavailable. Please REBOOT Windows once,
  echo then run this file again. VT-x is already enabled in BIOS/CPU.
  pause
  exit /b 1
)

echo [3/6] Starting AVD HeaderTest (Android 14) ...
start "Android Emulator" "%EMU%" -avd HeaderTest -no-snapshot -no-boot-anim -gpu swiftshader -no-audio

echo [4/6] Waiting for Android to boot ...
"%ADB%" wait-for-device
:waitboot
"%ADB%" shell getprop sys.boot_completed > "%temp%\hr_boot.txt" 2>nul
findstr /r "^1" "%temp%\hr_boot.txt" >nul
if errorlevel 1 (
  timeout /t 3 /nobreak >nul
  goto waitboot
)

echo [5/6] Installing HeaderRegistry APK (V5.2 - guided, scan visible, acceptance media) ...
"%ADB%" install -r "%APK%"
"%ADB%" shell am start -n com.febin.header/.MainActivity
echo.
echo APP V5.2 first run: create the Director account,
echo or tap "Load demo accounts" and login with super / 123456.
echo Roles: SUPER director / ADMIN supervisor / TECH technician / PUBLIC repair.
echo Flow: technician registers a device that is already commissioned and binds
echo      the order inline; supervisor accepts (video + photo are mandatory)
echo      inside the device archive; handover is blocked until acceptance.
echo Scan: the scanned code is displayed on screen before it is used; every
echo      wizard step shows the code and can re-scan / late-scan from last step.
echo Reel diameter has 3 choices: 300MM standard (84 combinations),
echo      400MM / 500MM non-standard custom (also generate models, with notes).
echo Handover: receiver name is auto-filled when the customer signs - no retyping.
echo Excel export has 14 sheets including Supervisor Acceptance (video / photo)
echo      and Assignments. Demo: admin/123456 to accept + assign, tech/123456 to register.
timeout /t 3 /nobreak >nul

echo [6/6] Capturing screenshot ...
"%ADB%" exec-out screencap -p > "%SHOT%"

echo.
echo DONE. Screenshot: %SHOT%
echo The emulator window stays open. Close it when finished.
echo To launch again later, run: "%EMU%" -avd HeaderTest
pause
