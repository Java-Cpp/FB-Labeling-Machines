@echo off
chcp 65001 >nul
REM ============================================================
REM  FB Labeling Machines - one-click emulator setup (elevated)
REM  1) install AEHD hypervisor driver   2) start emulator
REM  Double-click this file, click YES on the UAC prompt.
REM ============================================================

REM --- self elevate ---
net session >nul 2>&1
if %errorlevel% neq 0 (
  echo Set UAC = CreateObject^("Shell.Application"^) > "%temp%\getadmin.vbs"
  echo UAC.ShellExecute "cmd.exe", "/c ""%~s0""", "", "runas", 1 >> "%temp%\getadmin.vbs"
  cscript "%temp%\getadmin.vbs" >nul
  del "%temp%\getadmin.vbs"
  exit /b
)

echo ============================================
echo  [1/2] Installing AEHD hypervisor driver...
echo ============================================
cd /d "E:\Android\Sdk\extras\google\Android_Emulator_Hypervisor_Driver"
call silent_install.bat
if %errorlevel% neq 0 (
  echo [X] Driver install failed, errorlevel %errorlevel%.
  echo     Send this window content to the assistant.
  pause
  exit /b 1
)
sc query aehd | find "RUNNING" >nul || sc start aehd
sc query aehd | find "RUNNING" >nul && echo      driver RUNNING || echo      driver NOT running

echo.
echo ============================================
echo  [2/2] Starting emulator (no window)...
echo ============================================
echo  Keep this window OPEN while testing.
echo  Close it when you finish the walkthrough.
echo.
"E:\Android\Sdk\emulator\emulator.exe" -avd HeaderTest -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot-load
echo.
echo Emulator exited.
pause
